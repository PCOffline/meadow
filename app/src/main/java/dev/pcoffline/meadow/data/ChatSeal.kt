package dev.pcoffline.meadow.data

import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.subtle.Hkdf
import com.google.crypto.tink.subtle.X25519
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64

/** This phone's identity key pair for chats (#256). Only [public] leaves the phone, except in the key backup. */
class Identity(val private: ByteArray) {
    val public: ByteArray = X25519.publicFromPrivate(private)

    /** [public] as it is stored on each chat and message. */
    val publicText: String = ChatSeal.encode(public)
}

/** The encrypted words of a message, as stored: the ciphertext and the two public keys it was sealed with. */
data class SealedText(val sealed: String, val from: String, val to: String)

/**
 * End-to-end encryption of chat text (#256). Two people's chat key comes from their identity
 * keys (X25519, then HKDF-SHA256). Each message is sealed with AES-256-GCM and a new nonce, and
 * bound to its chat and its sender, so it can't be moved to another chat or passed off as the
 * other person's.
 */
object ChatSeal {
    /** The length of a public key, as [encode] writes it. */
    const val KEY_TEXT_LENGTH = 44

    private const val INFO = "meadow chat v1"

    fun newIdentity(): Identity = Identity(X25519.generatePrivateKey())

    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    /** Null for text that isn't Base64. */
    fun decode(text: String): ByteArray? = try {
        Base64.getDecoder().decode(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** A public key from a chat or a message, or null when it isn't one. */
    fun publicKey(text: String?): ByteArray? = text?.let(::decode)?.takeIf { it.size == 32 }

    fun chatKey(mine: Identity, theirPublic: ByteArray, chatId: String): ByteArray =
        Hkdf.computeHkdf("HMACSHA256", X25519.computeSharedSecret(mine.private, theirPublic), chatId.toByteArray(), INFO.toByteArray(), 32)

    /** Seals [text] from [mine] to [theirPublic] in [chatId]. */
    fun seal(mine: Identity, theirPublic: ByteArray, chatId: String, senderId: String, text: String): SealedText {
        val sealed = AesGcmJce(chatKey(mine, theirPublic, chatId)).encrypt(text.toByteArray(), boundTo(chatId, senderId))
        return SealedText(encode(sealed), mine.publicText, encode(theirPublic))
    }

    /**
     * The words of [message], or null when [mine] can't open it: it was sealed to a key that this
     * phone doesn't have, or it was changed.
     */
    fun open(mine: Identity, message: SealedText, chatId: String, senderId: String): String? {
        val other = when (mine.publicText) {
            message.to -> message.from
            message.from -> message.to
            else -> return null
        }
        val theirPublic = publicKey(other) ?: return null
        val sealed = decode(message.sealed) ?: return null
        return try {
            AesGcmJce(chatKey(mine, theirPublic, chatId)).decrypt(sealed, boundTo(chatId, senderId)).decodeToString()
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    /** A new key for one picture. It travels inside the picture's message, sealed like words. */
    fun newPictureKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    /** [bytes] of a picture sealed with [key], bound to the [path] it is stored at. */
    fun sealPicture(key: ByteArray, bytes: ByteArray, path: String): ByteArray = AesGcmJce(key).encrypt(bytes, path.toByteArray())

    /** The picture in [sealed], or null when [key] doesn't open it, or it was moved or changed. */
    fun openPicture(key: ByteArray, sealed: ByteArray, path: String): ByteArray? = try {
        AesGcmJce(key).decrypt(sealed, path.toByteArray())
    } catch (_: GeneralSecurityException) {
        null
    }

    /**
     * A chat push with its encrypted words opened by [mine] into its body. Without them, or when
     * [mine] can't open them, it keeps the body that the server wrote ("New message").
     */
    fun openPush(data: Map<String, String>, mine: Identity?): Map<String, String> {
        val sealed = data["sealed"] ?: return data
        val message = SealedText(sealed, data["keyFrom"].orEmpty(), data["keyTo"].orEmpty())
        val text = mine?.let { open(it, message, data["chatId"].orEmpty(), data["senderId"].orEmpty()) } ?: return data
        return data + ("body" to text.take(PUSH_TEXT_MAX))
    }

    /** As much of a message as a push shows, as the server cuts other pushes. */
    private const val PUSH_TEXT_MAX = 300

    private fun boundTo(chatId: String, senderId: String) = "$chatId/$senderId".toByteArray()
}
