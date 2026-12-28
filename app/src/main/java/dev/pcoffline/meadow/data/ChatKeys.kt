package dev.pcoffline.meadow.data

import android.content.Context
import com.google.android.gms.auth.blockstore.Blockstore
import com.google.android.gms.auth.blockstore.DeleteBytesRequest
import com.google.android.gms.auth.blockstore.RetrieveBytesRequest
import com.google.android.gms.auth.blockstore.StoreBytesData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/** Where a copy of the private key waits for a new phone. */
interface KeyBackup {
    suspend fun load(uid: String): ByteArray?
    suspend fun save(uid: String, key: ByteArray)
    suspend fun delete(uid: String)
}

/**
 * Google's Block Store. A new phone that is set up from this phone, or from its Google backup,
 * gets the key before Meadow first opens. The key goes to the cloud only when Google encrypts
 * the backup with the phone's screen lock, so Google can't read it.
 */
class BlockStoreBackup(context: Context) : KeyBackup {
    private val client by lazy { Blockstore.getClient(context) }

    override suspend fun load(uid: String): ByteArray? =
        client.retrieveBytes(RetrieveBytesRequest.Builder().setKeys(listOf(name(uid))).build()).await()
            .blockstoreDataMap[name(uid)]?.bytes

    override suspend fun save(uid: String, key: ByteArray) {
        val toCloud = client.isEndToEndEncryptionAvailable().await()
        client.storeBytes(StoreBytesData.Builder().setKey(name(uid)).setBytes(key).setShouldBackupToCloud(toCloud).build()).await()
    }

    override suspend fun delete(uid: String) {
        client.deleteBytes(DeleteBytesRequest.Builder().setKeys(listOf(name(uid))).build()).await()
    }

    private fun name(uid: String) = "meadow_identity_$uid"
}

/**
 * This phone's identity key for chats (#256). It is kept on the phone, in a file that backups
 * leave out (`data_extraction_rules.xml`), and copied to [backup]. Nobody is asked about it.
 */
class ChatKeys(context: Context, private val backup: KeyBackup = BlockStoreBackup(context)) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _identity = MutableStateFlow<Identity?>(null)

    /** The signed-in person's key on this phone, or null until [ensure] has it. */
    val identity: StateFlow<Identity?> = _identity.asStateFlow()

    /** [uid]'s key, if this phone has it. Pushes read it, as they can't wait for [ensure]. */
    fun saved(uid: String): Identity? =
        prefs.getString(KEY_PREFIX + uid, null)?.let(ChatSeal::decode)?.takeIf { it.size == 32 }?.let(::Identity)

    /**
     * [uid]'s key: this phone's, else the backup's, else a new one. Each is copied to the backup
     * again, so a key made before the phone had a screen lock reaches the cloud once it has one.
     */
    suspend fun ensure(uid: String): Identity {
        _identity.value = saved(uid)
        val identity = saved(uid)
            ?: runCatchingCancellable { backup.load(uid) }.getOrNull()?.takeIf { it.size == 32 }?.let(::Identity)?.also { keep(uid, it) }
            ?: ChatSeal.newIdentity().also { keep(uid, it) }
        _identity.value = identity
        runCatchingCancellable { backup.save(uid, identity.private) }
        return identity
    }

    /**
     * True until this phone has put its key on [uid]'s chats once. Only then does it replace a
     * key that another phone put there: two phones signed in to one account don't take turns.
     */
    fun firstPublish(uid: String, identity: Identity): Boolean = prefs.getString(PUBLISHED_PREFIX + uid, null) != identity.publicText

    fun published(uid: String, identity: Identity) {
        prefs.edit().putString(PUBLISHED_PREFIX + uid, identity.publicText).apply()
    }

    fun signedOut() {
        _identity.value = null
    }

    /** The account is deleted: its key goes from this phone and from the backup. */
    suspend fun forget(uid: String) {
        _identity.value = null
        prefs.edit().remove(KEY_PREFIX + uid).remove(PUBLISHED_PREFIX + uid).apply()
        runCatchingCancellable { backup.delete(uid) }
    }

    private fun keep(uid: String, identity: Identity) {
        prefs.edit().putString(KEY_PREFIX + uid, ChatSeal.encode(identity.private)).remove(PUBLISHED_PREFIX + uid).apply()
    }

    companion object {
        const val FILE = "meadow_keys"
        private const val KEY_PREFIX = "identity_"
        private const val PUBLISHED_PREFIX = "published_"
    }
}
