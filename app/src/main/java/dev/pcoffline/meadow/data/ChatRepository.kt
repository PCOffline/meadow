package dev.pcoffline.meadow.data

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/** Chats and their messages. [identity] is this phone's chat key (#256), once [ChatKeys] has it. */
class ChatRepository(private val backend: Backend, private val identity: StateFlow<Identity?> = MutableStateFlow(null)) {
    private val chats get() = backend.db.collection("chats")

    fun chats(uid: String): Flow<List<Chat>> =
        chats.whereArrayContains("participants", uid)
            .orderBy("lastMessageAt", Query.Direction.DESCENDING)
            .observe()
            .map { snapshot -> listed(snapshot.documents.map { it.toChat() }) }

    /** Null when the chat is gone or closed. Its old messages stay readable. */
    fun chat(chatId: String): Flow<Chat?> =
        chats.document(chatId).observe().map { if (it.exists()) openOrNull(it.toChat()) else null }

    /** The latest messages, with encrypted words opened on this phone. */
    fun messages(chatId: String): Flow<List<ChatMessage>> =
        combine(
            chats.document(chatId).collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .limitToLast(300)
                .observe(),
            identity,
        ) { snapshot, mine -> snapshot.documents.map { opened(it.toMessage(), mine, chatId) } }

    /**
     * Sends [text]; throws if the server refuses it. Offline, it's queued and counts as sent
     * ([awaitWrite]). When both people in [chat] have a key, the words go end-to-end encrypted.
     */
    suspend fun send(chatId: String, text: String, chat: Chat? = null) {
        val uid = backend.requireUid()
        val body = text.trim()
        if (body.isEmpty()) return
        val chatRef = chats.document(chatId)
        val messageRef = chatRef.collection("messages").document()
        val mine = identity.value
        val theirs = chat?.let { ChatSeal.publicKey(it.keys[it.otherId(uid)]) }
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

    /** Whether a picture sent in [chat] now goes end-to-end encrypted: both people have a key. */
    fun encrypts(chat: Chat?): Boolean {
        val uid = backend.uid ?: return false
        return identity.value != null && chat != null && ChatSeal.publicKey(chat.keys[chat.otherId(uid)]) != null
    }

    /**
     * Sends a picture already uploaded to [picture]'s path. Its key, when it has one, goes sealed
     * to the other person in [chat], as words do. Throws if the server refuses it.
     */
    suspend fun sendPicture(chatId: String, picture: ChatPicture, chat: Chat? = null) {
        val uid = backend.requireUid()
        val chatRef = chats.document(chatId)
        val mine = identity.value
        val sealedKey = picture.key?.let { key ->
            val theirs = requireNotNull(chat?.let { ChatSeal.publicKey(it.keys[it.otherId(uid)]) }) { "No key to seal the picture to" }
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

        /** [message] with its encrypted words opened by [mine], or marked [ChatMessage.unreadable]. */
        fun opened(message: ChatMessage, mine: Identity?, chatId: String): ChatMessage {
            val sealed = message.sealed ?: return message
            val text = mine?.let { ChatSeal.open(it, sealed, chatId, message.senderId) } ?: return message.copy(unreadable = true)
            // A picture's message holds its key, not words.
            return if (message.picture != null) message.copy(picture = message.picture.copy(key = text)) else message.copy(text = text)
        }
    }
}
