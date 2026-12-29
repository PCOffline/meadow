package dev.pcoffline.meadow.data

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import dev.pcoffline.meadow.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/** Chats and their messages. [identity] is this phone's chat key (#256), once [ChatKeys] has it. */
class ChatRepository(
    private val backend: Backend,
    private val identity: StateFlow<Identity?> = MutableStateFlow(null),
    /** How long a message waits for this phone's chat key. */
    private val keyWaitMs: Long = 15_000L,
) {
    private val chats get() = backend.db.collection("chats")

    fun chats(uid: String): Flow<List<Chat>> =
        chats.whereArrayContains("participants", uid)
            .orderBy("lastMessageAt", Query.Direction.DESCENDING)
            .observe()
            .map { snapshot -> listed(snapshot.documents.map { it.toChat() }) }

    /** Null when the chat is gone or closed. Its old messages stay readable. */
    fun chat(chatId: String): Flow<Chat?> =
        chats.document(chatId).observe().map { if (it.exists()) openOrNull(it.toChat()) else null }

    /** The latest messages, with encrypted words opened on this phone, off the main thread. */
    fun messages(chatId: String): Flow<List<ChatMessage>> = flow {
        val words = OpenedWords(chatId)
        emitAll(
            combine(
                chats.document(chatId).collection("messages")
                    .orderBy("createdAt", Query.Direction.ASCENDING)
                    .limitToLast(300)
                    .observe(),
                identity,
            ) { snapshot, mine -> snapshot.documents.map { words.open(it.toMessage(), mine) } },
        )
    }.flowOn(Dispatchers.Default)

    /** Words that failed to send after their person left the chat, by person and chat. */
    private val unsent = MutableStateFlow<Map<Pair<String, String>, String>>(emptyMap())

    /** Keeps [text], which failed to send, until [uid] opens the chat again. */
    fun keepUnsent(uid: String, chatId: String, text: String) =
        unsent.update { kept -> kept + (uid to chatId to listOfNotNull(kept[uid to chatId], text).joinToString("\n")) }

    /** What [keepUnsent] keeps for the chat, null when nothing. */
    fun unsent(uid: String, chatId: String): Flow<String?> = unsent.map { it[uid to chatId] }.distinctUntilChanged()

    /** The kept words are back in the chat's box. */
    fun takeUnsent(uid: String, chatId: String) = unsent.update { it - (uid to chatId) }

    /**
     * Sends [text]; throws if the server refuses it. Offline, it's queued and counts as sent
     * ([awaitWrite]). When the other person in [chat] has a key, the words go end-to-end encrypted.
     */
    suspend fun send(chatId: String, text: String, chat: Chat? = null) {
        val uid = backend.requireUid()
        val body = text.trim()
        if (body.isEmpty()) return
        val chatRef = chats.document(chatId)
        val messageRef = chatRef.collection("messages").document()
        val theirs = theirKey(chat, uid)
        val mine = if (theirs != null) myKey() else identity.value
        val words = if (mine != null && theirs != null) {
            val sealed = ChatSeal.seal(mine, theirs, chatId, uid, body)
            mapOf("sealed" to sealed.sealed, "from" to sealed.from, "to" to sealed.to)
        } else {
            mapOf("text" to body)
        }
        val batch = backend.db.batch()
        batch.set(messageRef, mapOf("senderId" to uid, "kind" to "text", "createdAt" to FieldValue.serverTimestamp()) + words)
        batch.update(chatRef, summaryOf(uid) + missingKey(chat, uid, mine))
        batch.commit().awaitWrite()
    }

    /** Puts my key on [chat] when it has none of mine, so the other person can encrypt to me. */
    suspend fun publishKey(chat: Chat) {
        val uid = backend.uid ?: return
        val update = missingKey(chat, uid, identity.value).takeIf { it.isNotEmpty() && !chat.closed } ?: return
        runCatchingCancellable { chats.document(chat.id).update(update).awaitWrite() }
    }

    /**
     * Puts [mine] on each of [uid]'s open chats that has none of [uid]'s keys. With [replace], also
     * where another phone's key is. Throws when the chats can't be read or a write is refused.
     */
    suspend fun publishKey(uid: String, mine: Identity, replace: Boolean) {
        val open = listed(chats.whereArrayContains("participants", uid).get().await().documents.map { it.toChat() })
        open.filter { it.keys[uid] == null || (replace && it.keys[uid] != mine.publicText) }
            .forEach { chats.document(it.id).update("publicKeys.$uid", mine.publicText).awaitWrite() }
    }

    private fun missingKey(chat: Chat?, uid: String, mine: Identity?): Map<String, Any> =
        if (chat != null && mine != null && chat.keys[uid] == null) mapOf("publicKeys.$uid" to mine.publicText) else emptyMap()

    /** Whether a picture sent in [chat] now goes end-to-end encrypted: the other person has a key. */
    suspend fun encrypts(chat: Chat?): Boolean {
        val uid = backend.uid ?: return false
        if (theirKey(chat, uid) == null) return false
        myKey()
        return true
    }

    /** The other person's key on [chat], when they have one. */
    private fun theirKey(chat: Chat?, uid: String): ByteArray? = chat?.let { ChatSeal.publicKey(it.keys[it.otherId(uid)]) }

    /**
     * This phone's key. A new phone first gets it from the backup, which takes a moment: a message
     * waits for it, as it must not go in plain text in a chat that says it is encrypted.
     */
    private suspend fun myKey(): Identity =
        withTimeoutOrNull(keyWaitMs) { identity.filterNotNull().first() } ?: throw FriendlyException(R.string.error_generic)

    /**
     * Sends a picture already uploaded to [picture]'s path. Its key, when it has one, goes sealed
     * to the other person in [chat], as words do. Throws if the server refuses it.
     */
    suspend fun sendPicture(chatId: String, picture: ChatPicture, chat: Chat? = null) {
        val uid = backend.requireUid()
        val chatRef = chats.document(chatId)
        val mine = identity.value
        val sealedKey = picture.key?.let { key ->
            val theirs = requireNotNull(theirKey(chat, uid)) { "No key to seal the picture to" }
            val sealed = ChatSeal.seal(requireNotNull(mine), theirs, chatId, uid, key)
            mapOf("sealed" to sealed.sealed, "from" to sealed.from, "to" to sealed.to)
        }.orEmpty()
        val batch = backend.db.batch()
        batch.set(
            chatRef.collection("messages").document(),
            mapOf(
                "senderId" to uid,
                "kind" to "image",
                "path" to picture.path,
                "width" to picture.width,
                "height" to picture.height,
                "gif" to picture.gif,
                "createdAt" to FieldValue.serverTimestamp(),
            ) + sealedKey,
        )
        batch.update(chatRef, summaryOf(uid) + missingKey(chat, uid, mine))
        batch.commit().awaitWrite()
    }

    /**
     * Sends [limit] as a limit card: shared as it is, or suggested to the other person. [words]
     * ("Shared a limit for Instagram") show in app versions that can't show a card. Throws if the
     * server refuses it.
     */
    suspend fun sendLimit(chatId: String, limit: AppLimit, mode: LimitCardMode, words: String) {
        sendCard(chatId, mapOf("mode" to mode.wire, "limit" to LimitsRepository.limitFields(limit)), words)
    }

    /**
     * Sends [preset] as a preset card (#255), which the other person can save as a preset of
     * their own. [words] ("Shared a limit preset: No nights") show in app versions that can't show
     * it. Throws if the server refuses it.
     */
    suspend fun sendPreset(chatId: String, preset: LimitPreset, words: String) {
        sendCard(
            chatId,
            mapOf("mode" to LimitCardMode.PRESET.wire, "name" to preset.name, "limit" to Presets.fields(preset.limit)),
            words,
        )
    }

    private suspend fun sendCard(chatId: String, card: Map<String, Any>, words: String) {
        val uid = backend.requireUid()
        val chatRef = chats.document(chatId)
        val batch = backend.db.batch()
        batch.set(
            chatRef.collection("messages").document(),
            mapOf(
                "senderId" to uid,
                "kind" to "limit",
                "text" to words.take(200),
                "createdAt" to FieldValue.serverTimestamp(),
            ) + card,
        )
        batch.update(chatRef, summaryOf(uid))
        batch.commit().awaitWrite()
    }

    /** Who sent the latest message and when, for the unread mark. Never its words. */
    private fun summaryOf(uid: String) = mapOf(
        "lastMessageAt" to FieldValue.serverTimestamp(),
        "lastSenderId" to uid,
        "lastRead.$uid" to FieldValue.serverTimestamp(),
    )

    suspend fun markRead(chatId: String) {
        val uid = backend.uid ?: return
        runCatchingCancellable { chats.document(chatId).update("lastRead.$uid", FieldValue.serverTimestamp()).await() }
    }

    companion object {
        fun chatIdFor(a: String, b: String): String = listOf(a, b).sorted().joinToString("_")

        /** Closed chats (the two parted ways) aren't listed. */
        fun listed(chats: List<Chat>): List<Chat> = chats.filterNot { it.closed }

        fun openOrNull(chat: Chat): Chat? = chat.takeUnless { it.closed }
    }
}

/**
 * Opens the encrypted messages of [chatId], each one once: every new message arrives with up to
 * 299 that came before it.
 */
internal class OpenedWords(
    private val chatId: String,
    private val unseal: (Identity, SealedText, String, String) -> String? = ChatSeal::open,
) {
    private var key: Identity? = null

    /** What each sealed text says, by its message. */
    private val words = HashMap<Pair<String, SealedText>, String>()

    /** [message] with its encrypted words opened by [mine], or marked [ChatMessage.unreadable]. */
    fun open(message: ChatMessage, mine: Identity?): ChatMessage {
        val sealed = message.sealed ?: return message
        if (key?.publicText != mine?.publicText) {
            words.clear()
            key = mine
        }
        val at = message.id to sealed
        val text = words[at]
            ?: mine?.let { unseal(it, sealed, chatId, message.senderId) }?.also { words[at] = it }
            ?: return message.copy(unreadable = true)
        // A picture's message holds its key, not words.
        return if (message.picture != null) message.copy(picture = message.picture.copy(key = text)) else message.copy(text = text)
    }
}
