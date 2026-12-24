package dev.pcoffline.meadow.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import dev.pcoffline.meadow.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Photos and GIFs in chats. They live in the chat's own folder in Storage, which only its two
 * people can read, and are fetched with their sign-in rather than a shareable link. In a chat that
 * encrypts, each goes end-to-end encrypted with its own key (#256). This phone keeps an opened
 * copy of each it has shown, in its cache, until signing out.
 */
class ChatMedia(private val context: Context) {
    private val storage by lazy { FirebaseStorage.getInstance() }
    private val db by lazy { FirebaseFirestore.getInstance() }
    /** One lock per picture: each is fetched once, and a slow one doesn't hold up the rest. */
    private val downloads = HashMap<String, Mutex>()

    /** A picture ready to send. */
    class Prepared(val bytes: ByteArray, val width: Int, val height: Int, val gif: Boolean)

    /**
     * Readies [uri] to send. A GIF goes as it is, so it still moves; anything else becomes a JPEG
     * at most [MAX_SIDE] pixels across. Re-encoding also drops its metadata, such as where a
     * photo was taken.
     */
    suspend fun prepare(uri: Uri): Prepared = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val head = resolver.openInputStream(uri)?.use { it.readUpTo(6) } ?: throw FriendlyException(R.string.error_photo)
        if (isGif(resolver.getType(uri), head)) {
            val bytes = resolver.openInputStream(uri)?.use { it.readUpTo(MAX_BYTES + 1) } ?: throw FriendlyException(R.string.error_photo)
            if (bytes.size > MAX_BYTES) throw FriendlyException(R.string.chat_gif_too_big)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw FriendlyException(R.string.error_photo)
            return@withContext Prepared(bytes, bounds.outWidth, bounds.outHeight, gif = true)
        }
        val bitmap = Pictures.decode(context, uri, MAX_SIDE * 2)
        val (width, height) = scaledSize(bitmap.width, bitmap.height, MAX_SIDE)
        val scaled = if (width == bitmap.width) bitmap else bitmap.scale(width, height)
        val bytes = ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
        Prepared(bytes, width, height, gif = false)
    }

    /**
     * Uploads [picture] to my folder in [chatId], returning where it went. It's noted first, as
     * storage.rules requires, so the backend deletes it if no message ever sends it. With [key],
     * it goes end-to-end encrypted (#256).
     */
    suspend fun upload(uid: String, chatId: String, picture: Prepared, key: ByteArray? = null): String {
        val path = pathFor(chatId, uid, UUID.randomUUID().toString().replace("-", ""), picture.gif)
        db.collection("chatUploads").document(noteIdFor(path))
            .set(mapOf("path" to path, "at" to FieldValue.serverTimestamp())).await()
        val ref = storage.reference.child(path)
        val bytes = key?.let { ChatSeal.sealPicture(it, picture.bytes, path) } ?: picture.bytes
        val type = when {
            key != null -> SEALED_TYPE
            picture.gif -> "image/gif"
            else -> "image/jpeg"
        }
        ref.putBytes(bytes, StorageMetadata.Builder().setContentType(type).build()).await()
        cacheFile(path).apply { parentFile?.mkdirs() }.writeBytes(picture.bytes)
        return path
    }

    /**
     * This phone's copy of [path], fetched the first time and opened with [key] when it is
     * encrypted. Null once it's gone (its chat closed), or when [key] doesn't open it.
     */
    suspend fun file(path: String, key: String? = null): File? = synchronized(downloads) { downloads.getOrPut(path) { Mutex() } }.withLock {
        val file = cacheFile(path)
        if (file.exists()) return@withLock file
        val fetched = try {
            download(path)
        } catch (e: StorageException) {
            if (e.errorCode == StorageException.ERROR_OBJECT_NOT_FOUND) return@withLock null
            throw e
        }
        val bytes = opened(fetched, path, key) ?: return@withLock null
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
        file
    }

    /** The picture at [path], straight from Storage. */
    suspend fun download(path: String): ByteArray = storage.reference.child(path).getBytes(MAX_BYTES.toLong()).await()

    private fun cacheFile(path: String) = File(cacheDir(context), sha256(path))

    companion object {
        /** Longest side of a photo as sent: plenty for a phone screen. */
        const val MAX_SIDE = 1600
        private const val JPEG_QUALITY = 82

        /** Must stay under the limit in storage.rules (5 MB). */
        const val MAX_BYTES = 4 * 1024 * 1024
        private const val DIR = "chat-media"

        /** The type an encrypted picture is stored as (storage.rules). */
        const val SEALED_TYPE = "application/octet-stream"

        /** [bytes] as fetched from [path], opened with [key] (Base64) when it has one. */
        fun opened(bytes: ByteArray, path: String, key: String?): ByteArray? {
            if (key == null) return bytes
            return ChatSeal.decode(key)?.let { ChatSeal.openPicture(it, bytes, path) }
        }

        /** Where a picture goes: the chat's folder, then the sender's, as storage.rules requires. */
        fun pathFor(chatId: String, uid: String, id: String, gif: Boolean) = "chats/$chatId/$uid/$id.${if (gif) "gif" else "jpg"}"

        /** The id of the note of a picture at [path]: its path, with "~" for "/" (see firestore.rules). */
        fun noteIdFor(path: String) = path.replace('/', '~')

        /** Whether a picture is a GIF, by its type or else by its first bytes ("GIF8"). */
        fun isGif(mimeType: String?, head: ByteArray): Boolean =
            mimeType == "image/gif" || (head.size >= 4 && String(head, 0, 4, Charsets.US_ASCII) == "GIF8")

        /** [width] by [height] shrunk to fit [max] on its longest side, never enlarged. */
        fun scaledSize(width: Int, height: Int, max: Int): Pair<Int, Int> {
            val longest = maxOf(width, height)
            if (longest <= max) return width to height
            val scale = max.toDouble() / longest
            return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
        }

        private fun cacheDir(context: Context) = File(context.cacheDir, DIR)

        /** At most [limit] bytes from the start of the stream (readNBytes needs Android 13). */
        internal fun InputStream.readUpTo(limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(minOf(limit, 64 * 1024).coerceAtLeast(1))
            while (out.size() < limit) {
                val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }

        /** Forgets every chat picture this phone kept, e.g. on signing out. */
        fun clearCache(context: Context) {
            cacheDir(context).deleteRecursively()
        }

        private fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
