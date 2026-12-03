package dev.pcoffline.meadow.update

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import dev.pcoffline.meadow.AppGraph
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class UpdatePromptTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private var now = 1_000_000_000L
    private lateinit var prompt: UpdatePrompt

    @Before
    fun setUp() {
        AppGraph.init(app)
        AppGraph.store.clearAll()
        prompt = UpdatePrompt(AppGraph.store) { now }
    }

    @Test
    fun `it shows at most once in 30 minutes as Meadow opens, and at once from the notification`() {
        assertTrue(prompt.mayShow("0.7.0", fromNotification = false))
        prompt.shown()
        now += UpdatePrompt.GAP_MS - 1
        assertFalse(prompt.mayShow("0.7.0", fromNotification = false))
        assertTrue(prompt.mayShow("0.7.0", fromNotification = true))
        now += 1
        assertTrue(prompt.mayShow("0.7.0", fromNotification = false))
    }

    @Test
    fun `a dismissed version never shows again, and a newer one does`() {
        prompt.dismiss("0.7.0")
        now += 10 * UpdatePrompt.GAP_MS
        assertFalse(prompt.mayShow("0.7.0", fromNotification = false))
        assertFalse(prompt.mayShow("0.7.0", fromNotification = true))
        assertTrue(prompt.mayShow("0.7.1", fromNotification = false))
    }

    @Test
    fun `Meadow asks GitHub as it opens only when the last check is older than the chosen interval (#253)`() {
        // Every 12 hours at first.
        assertTrue(prompt.shouldCheck())
        prompt.checked()
        now += 12 * HOUR - 1
        assertFalse(prompt.shouldCheck())
        now += 1
        assertTrue(prompt.shouldCheck())

        AppGraph.store.setUpdateEvery(4 * 60)
        prompt.checked()
        now += 4 * HOUR - 1
        assertFalse(prompt.shouldCheck())
        now += 1
        assertTrue(prompt.shouldCheck())

        AppGraph.store.setUpdateEvery(7 * 24 * 60)
        prompt.checked()
        now += 6 * 24 * HOUR
        assertFalse(prompt.shouldCheck())
        now += 24 * HOUR
        assertTrue(prompt.shouldCheck())
    }

    private companion object {
        const val HOUR = 60 * 60_000L
    }

    @Test
    fun `the reminder brings the update notification back, unless the version was dismissed`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppGraph.notifier.createChannels()
        val manager = app.getSystemService(NotificationManager::class.java)
        fun remind() = runBlocking {
            TestListenableWorkerBuilder<UpdateReminderWorker>(app as Context)
                .setInputData(workDataOf(UpdateReminderWorker.KEY_VERSION to "0.7.0"))
                .build().doWork()
        }

        remind()
        assertEquals("Meadow 0.7.0 is ready 🌱", shadowOf(manager).allNotifications.single().extras.getCharSequence("android.title").toString())

        manager.cancelAll()
        prompt.dismiss("0.7.0")
        remind()
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }
}
