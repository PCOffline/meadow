package dev.pcoffline.meadow.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** This phone's chat key (#256): kept on the phone, backed up, and found again on a new phone. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChatKeysTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    /** A backup in memory, as Block Store would keep it. */
    private class Backup(var failing: Boolean = false, var failedReads: Int = 0) : KeyBackup {
        val keys = mutableMapOf<String, ByteArray>()
        override suspend fun load(uid: String): ByteArray? = if (failing || failedReads-- > 0) error("No Play services") else keys[uid]
        override suspend fun save(uid: String, key: ByteArray) {
            if (failing) error("No Play services")
            keys[uid] = key
        }
        override suspend fun delete(uid: String) {
            keys.remove(uid)
        }
    }

    @Before
    fun clear() {
        app.getSharedPreferences(ChatKeys.FILE, 0).edit().clear().commit()
    }

    @Test
    fun `a new account gets a key, kept on the phone and backed up`() = runBlocking {
        val backup = Backup()
        val keys = ChatKeys(app, backup)
        assertNull(keys.identity.value)
        val mine = keys.ensure("robin")
        assertEquals(mine.publicText, keys.identity.value?.publicText)
        assertArrayEquals(mine.private, backup.keys["robin"])
        assertEquals(mine.publicText, keys.saved("robin")?.publicText)
        // Next start, the same key.
        assertEquals(mine.publicText, ChatKeys(app, backup).ensure("robin").publicText)
    }

    @Test
    fun `a new phone gets the key from the backup`() = runBlocking {
        val old = ChatSeal.newIdentity()
        val backup = Backup().apply { keys["robin"] = old.private }
        val mine = ChatKeys(app, backup).ensure("robin")
        assertEquals(old.publicText, mine.publicText)
        assertEquals(old.publicText, ChatKeys(app, Backup()).saved("robin")?.publicText)
    }

    @Test
    fun `without a backup, the phone makes its own key`() = runBlocking {
        val keys = ChatKeys(app, Backup(failing = true), retryMs = 0)
        val mine = keys.ensure("robin")
        assertNotNull(keys.saved("robin"))
        assertEquals(mine.publicText, keys.saved("robin")?.publicText)
    }

    @Test
    fun `a backup that fails once is read again`() = runBlocking {
        val old = ChatSeal.newIdentity()
        val backup = Backup(failedReads = 1).apply { keys["robin"] = old.private }
        assertEquals(old.publicText, ChatKeys(app, backup, retryMs = 0).ensure("robin").publicText)
    }

    @Test
    fun `a key made while the backup can't be read never replaces the backup, and gives way to it`() = runBlocking {
        val old = ChatSeal.newIdentity()
        // Each read of the first start fails, but a save would work.
        val backup = Backup(failedReads = 3).apply { keys["robin"] = old.private }
        val first = ChatKeys(app, backup, retryMs = 0)
        val made = first.ensure("robin")
        assertTrue(made.publicText != old.publicText)
        assertArrayEquals(old.private, backup.keys["robin"])
        first.published("robin", made)

        val next = ChatKeys(app, backup, retryMs = 0)
        assertEquals(old.publicText, next.ensure("robin").publicText)
        assertEquals(old.publicText, next.saved("robin")?.publicText)
        // The chats get the old key back.
        assertTrue(next.firstPublish("robin", old))
        assertArrayEquals(old.private, backup.keys["robin"])
    }

    @Test
    fun `a key made while the backup can't be read is backed up once the backup reads as empty`() = runBlocking {
        val backup = Backup(failedReads = 3)
        val made = ChatKeys(app, backup, retryMs = 0).ensure("robin")
        assertNull(backup.keys["robin"])
        assertEquals(made.publicText, ChatKeys(app, backup, retryMs = 0).ensure("robin").publicText)
        assertArrayEquals(made.private, backup.keys["robin"])
    }

    @Test
    fun `each account on the phone has its own key`() = runBlocking {
        val keys = ChatKeys(app, Backup())
        val robin = keys.ensure("robin")
        val sam = keys.ensure("sam")
        assertTrue(robin.publicText != sam.publicText)
        assertEquals(robin.publicText, keys.saved("robin")?.publicText)
    }

    @Test
    fun `the phone replaces another phone's key on the chats only the first time`() = runBlocking {
        val keys = ChatKeys(app, Backup())
        val mine = keys.ensure("robin")
        assertTrue(keys.firstPublish("robin", mine))
        keys.published("robin", mine)
        assertFalse(keys.firstPublish("robin", mine))
        assertFalse(ChatKeys(app, Backup()).firstPublish("robin", mine))
    }

    @Test
    fun `a deleted account's key goes from the phone and the backup`() = runBlocking {
        val backup = Backup()
        val keys = ChatKeys(app, backup)
        keys.ensure("robin")
        keys.forget("robin")
        assertNull(keys.identity.value)
        assertNull(keys.saved("robin"))
        assertNull(backup.keys["robin"])
    }

    @Test
    fun `signing out leaves the key on the phone`() = runBlocking {
        val keys = ChatKeys(app, Backup())
        val mine = keys.ensure("robin")
        keys.signedOut()
        assertNull(keys.identity.value)
        assertEquals(mine.publicText, keys.saved("robin")?.publicText)
    }
}
