package dev.pcoffline.meadow.update

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.data.LocalStore
import dev.pcoffline.meadow.notifications.Notifier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** The background check for updates: at the chosen interval, on Wi-Fi or on any network (#253). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class UpdateCheckWorkerTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        AppGraph.init(app)
        AppGraph.store.clearAll()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun scheduled(): WorkInfo = WorkManager.getInstance(app).getWorkInfosForUniqueWork(UpdateCheckWorker.NAME).get().single()

    @Test
    fun `at first it checks every 12 hours, on Wi-Fi only`() {
        UpdateCheckWorker.schedule(app)
        val work = scheduled()
        assertEquals(TimeUnit.HOURS.toMillis(12), work.periodicityInfo?.repeatIntervalMillis)
        assertEquals(NetworkType.UNMETERED, work.constraints.requiredNetworkType)
    }

    private fun titles() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        .map { it.extras.getCharSequence("android.title").toString() }

    @Test
    fun `with automatic updates off, a scheduled check asks GitHub for nothing`() {
        AppGraph.store.setAutoUpdate(false)
        try {
            val result = runBlocking { TestListenableWorkerBuilder<UpdateCheckWorker>(app as Context).build().doWork() }
            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(0L, AppGraph.store.updateCheckedAt)
        } finally {
            AppGraph.store.clearAll()
        }
    }

    @Test
    fun `each version is offered in one notification, and a dismissed one in none`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val store = LocalStore(app)
        val notifier = Notifier(app, store).apply { createChannels() }
        val manager = app.getSystemService(NotificationManager::class.java)

        UpdateCheckWorker.offer("0.7.0", store, notifier)
        assertEquals(listOf("Meadow 0.7.0 is ready 🌱"), titles())
        manager.cancelAll()
        UpdateCheckWorker.offer("0.7.0", store, notifier)
        assertEquals(emptyList<String>(), titles())

        UpdatePrompt(store).dismiss("0.8.0")
        UpdateCheckWorker.offer("0.8.0", store, notifier)
        assertEquals(emptyList<String>(), titles())
        UpdateCheckWorker.offer("0.9.0", store, notifier)
        assertEquals(listOf("Meadow 0.9.0 is ready 🌱"), titles())
    }

    @Test
    fun `each interval and network choice makes its own work`() {
        for (minutes in UpdateCheckWorker.EVERY_MINUTES) {
            for (mobile in listOf(false, true)) {
                val work = UpdateCheckWorker.request(minutes, mobile).workSpec
                assertEquals("$minutes", TimeUnit.MINUTES.toMillis(minutes.toLong()), work.intervalDuration)
                assertEquals("$minutes $mobile", if (mobile) NetworkType.CONNECTED else NetworkType.UNMETERED, work.constraints.requiredNetworkType)
            }
        }
        assertEquals(listOf(4, 12, 24, 7 * 24).map { it * 60 }, UpdateCheckWorker.EVERY_MINUTES)
    }

    @Test
    fun `a change to a setting updates the one scheduled check`() {
        UpdateCheckWorker.schedule(app)
        AppGraph.store.setUpdateEvery(4 * 60)
        AppGraph.store.setUpdateOnMobile(true)
        UpdateCheckWorker.schedule(app)

        val works = WorkManager.getInstance(app).getWorkInfosForUniqueWork(UpdateCheckWorker.NAME).get()
        assertEquals(1, works.size)
        assertEquals(WorkInfo.State.ENQUEUED, works.single().state)
        assertEquals(TimeUnit.HOURS.toMillis(4), works.single().periodicityInfo?.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, works.single().constraints.requiredNetworkType)
    }

    @Test
    fun `the settings are kept, and a fresh install has them as at first`() {
        // One context for each store: AppGraph.store can hold an earlier test's.
        val store = LocalStore(app)
        store.setUpdateEvery(7 * 24 * 60)
        store.setUpdateOnMobile(true)
        assertEquals(7 * 24 * 60, store.updateEveryMinutes.value)
        assertEquals(true, store.updateOnMobile.value)
        // Read again, as after a restart.
        val again = LocalStore(app)
        assertEquals(7 * 24 * 60, again.updateEveryMinutes.value)
        assertEquals(true, again.updateOnMobile.value)
        again.clearAll()
        assertEquals(12 * 60, again.updateEveryMinutes.value)
        assertEquals(false, again.updateOnMobile.value)
        val fresh = LocalStore(app)
        assertEquals(12 * 60, fresh.updateEveryMinutes.value)
        assertEquals(false, fresh.updateOnMobile.value)
    }
}
