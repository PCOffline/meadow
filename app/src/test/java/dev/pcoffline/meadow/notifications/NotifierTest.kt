package dev.pcoffline.meadow.notifications

import dev.pcoffline.meadow.enforcement.OpenNow
import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.ui.opensAtText
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.LocalStore
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.MainActivity
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.navigation.DeepLinks
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.BlockActivity
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Reminders are gentle: at 15, 10, 5, 2 and 1 minutes left, then 30 seconds, once each per day. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class NotifierTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private lateinit var notifier: Notifier
    private lateinit var store: LocalStore

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.getSharedPreferences("meadow_store", Context.MODE_PRIVATE).edit().clear().commit()
        store = LocalStore(app)
        notifier = Notifier(app, store).apply { createChannels() }
    }

    private fun budget(usedMinutes: Double, daily: Int = 30, emergencyUntil: Long = 0L) = AppBudget(
        AppLimit("demo.app", "Demo", daily, 0), (usedMinutes * 60_000).toLong(), 0L, 0, 0, emergencyUntil,
    )

    private fun posted() = shadowOf(manager).allNotifications.size

    @Test
    fun `channels exist for every kind of message, including updates`() {
        val ids = manager.notificationChannels.map { it.id }.toSet()
        assertEquals(
            setOf(Notifier.CH_GUARDIAN, Notifier.CH_WARNINGS, Notifier.CH_REQUESTS, Notifier.CH_DECISIONS, Notifier.CH_CHAT,
                Notifier.CH_SOCIAL, Notifier.CH_ALERTS, Notifier.CH_UPDATES),
            ids,
        )
    }

    @Test
    fun `nothing is said while there's plenty of time`() {
        notifier.maybeWarn(budget(usedMinutes = 10.0))
        assertEquals(0, posted())
    }

    @Test
    fun `reminders come at 15, 10, 5, 2 and 1 minutes left, then 30 seconds, once each`() {
        // Every reminder for an app shares one notification, so each is cleared before the next check.
        val titles = mutableListOf<String>()
        for (used in listOf(15.2, 15.5, 20.0, 25.0, 28.0, 28.5, 29.0, 29.2, 29.5, 29.7)) {
            notifier.maybeWarn(budget(usedMinutes = used))
            shadowOf(manager).allNotifications.forEach { titles += it.extras.getCharSequence("android.title").toString() }
            manager.cancelAll()
        }
        assertEquals(
            listOf("15m left on Demo\u00A0🌷", "10m left on Demo\u00A0🌷", "5m left on Demo\u00A0🌷", "2m left on Demo\u00A0🌷", "1m left on Demo\u00A0🌷", "30s left on Demo\u00A0🌷"),
            titles,
        )
    }

    @Test
    fun `the reminder due is the nearest point at or above the time left`() {
        assertEquals(null, Notifier.warningPoint(16 * 60_000L))
        assertEquals(15 * 60_000L, Notifier.warningPoint(15 * 60_000L))
        assertEquals(5 * 60_000L, Notifier.warningPoint(4 * 60_000L + 30_000L))
        assertEquals(60_000L, Notifier.warningPoint(45_000L))
        assertEquals(30_000L, Notifier.warningPoint(30_000L))
        assertEquals(30_000L, Notifier.warningPoint(5_000L))
    }

    @Test
    fun `extra time from a Bumblebee gets its own reminders`() {
        notifier.maybeWarn(budget(usedMinutes = 25.5))
        manager.cancelAll()
        // 15 more minutes were granted and are nearly used up too.
        val extended = AppBudget(AppLimit("demo.app", "Demo", 30, 0), (40.5 * 60_000).toLong(), 0L, 15, 0)
        notifier.maybeWarn(extended)
        assertEquals(1, posted())
    }

    @Test
    fun `no reminders during an emergency unlock or once time is up`() {
        notifier.maybeWarn(budget(usedMinutes = 27.0, emergencyUntil = System.currentTimeMillis() + 60_000))
        notifier.maybeWarn(budget(usedMinutes = 30.0))
        assertEquals(0, posted())
    }

    private fun chatPush(to: String?): Map<String, String> = buildMap {
        put("type", "chat")
        put("chatId", "chat-1")
        put("title", "Bee")
        put("body", "Hello")
        if (to != null) put("to", to)
    }

    private fun chatPushIn(chatId: String) = chatPush(to = "sam") + ("chatId" to chatId)

    @Test
    fun `a message in the chat on the screen posts nothing, and one in another chat posts (#211)`() {
        notifier.chatShown("chat-1")
        notifier.fromPush(chatPushIn("chat-1"), signedInUid = "sam")
        assertEquals(0, posted())
        notifier.fromPush(chatPushIn("chat-2"), signedInUid = "sam")
        assertEquals(1, posted())
        assertEquals(true, shadowOf(manager).getNotification("chat-2".hashCode()) != null)
    }

    @Test
    fun `after the chat leaves the screen, its messages notify again (#211)`() {
        notifier.chatShown("chat-1")
        notifier.chatHidden("chat-1")
        notifier.fromPush(chatPushIn("chat-1"), signedInUid = "sam")
        assertEquals(1, posted())
    }

    @Test
    fun `a chat that leaves after the next one opened doesn't make the open one notify (#211)`() {
        notifier.chatShown("chat-2")
        notifier.chatHidden("chat-1")
        notifier.fromPush(chatPushIn("chat-2"), signedInUid = "sam")
        assertEquals(0, posted())
    }

    @Test
    fun `opening a chat removes its notifications, and keeps the others (#211)`() {
        notifier.fromPush(chatPushIn("chat-1"), signedInUid = "sam")
        notifier.fromPush(chatPushIn("chat-2"), signedInUid = "sam")
        assertEquals(2, posted())
        notifier.chatShown("chat-1")
        assertEquals(null, shadowOf(manager).getNotification("chat-1".hashCode()))
        assertEquals(1, posted())
    }

    @Test
    fun `only chat messages are held back for the chat on the screen (#211)`() {
        notifier.chatShown("chat-1")
        notifier.fromPush(mapOf("to" to "sam", "type" to "test", "channel" to "chat", "chatId" to "chat-1", "title" to "Test"), signedInUid = "sam")
        assertEquals(1, posted())
    }

    @Test
    fun `a push for the signed-in account is shown`() {
        notifier.fromPush(chatPush(to = "sam"), signedInUid = "sam")
        assertEquals(1, posted())
        assertEquals("Bee", shadowOf(manager).allNotifications.single().extras.getCharSequence("android.title").toString())
    }

    @Test
    fun `a push for an account that used to be signed in here is dropped`() {
        notifier.fromPush(chatPush(to = "sam"), signedInUid = "alex")
        assertEquals(0, posted())
    }

    @Test
    fun `a push arriving while signed out is dropped`() {
        notifier.fromPush(chatPush(to = "sam"), signedInUid = null)
        assertEquals(0, posted())
    }

    @Test
    fun `a push that doesn't say who it is for is dropped`() {
        notifier.fromPush(chatPush(to = null), signedInUid = "sam")
        assertEquals(0, posted())
    }

    @Test
    fun `a test notification shows on the channel it tests, and only a known one`() {
        for ((asked, shown) in listOf("chat" to Notifier.CH_CHAT, "requests" to Notifier.CH_REQUESTS, "alerts" to Notifier.CH_CHAT)) {
            manager.cancelAll()
            notifier.fromPush(mapOf("to" to "sam", "type" to "test", "channel" to asked, "title" to "Test $asked"), signedInUid = "sam")
            assertEquals(shown, shadowOf(manager).allNotifications.single().channelId)
        }
    }

    @Test
    fun `chat and request channels turned off are named, and all are when notifications are off`() {
        assertEquals(emptyList<String>(), notifier.silentMessageChannels())
        val chat = manager.getNotificationChannel(Notifier.CH_CHAT)
        chat.importance = NotificationManager.IMPORTANCE_NONE
        manager.createNotificationChannel(chat)
        assertEquals(listOf(chat.name.toString()), notifier.silentMessageChannels())
        shadowOf(manager).setNotificationsEnabled(false)
        assertEquals(null, notifier.silentMessageChannels())
    }

    @Test
    fun `an update is offered once with a way to open settings`() {
        notifier.updateAvailable("1.2.0")
        val notification = shadowOf(manager).getNotification(Notifier.UPDATE_ID)
        assertEquals(true, notification.extras.getCharSequence("android.title")!!.contains("1.2.0"))
        assertEquals(true, notification.contentIntent != null)
    }

    private fun only() = shadowOf(manager).allNotifications.single()

    @Test
    fun `with Bumblebees, a reminder offers to ask for more time`() {
        notifier.maybeWarn(budget(usedMinutes = 15.5))
        assertEquals(0, only().actions?.size ?: 0)
        manager.cancelAll()

        store.setApproverCount(1)
        notifier.maybeWarn(budget(usedMinutes = 20.5))
        val ask = only().actions.single()
        assertEquals(app.getString(R.string.notify_warning_ask), ask.title.toString())
        assertEquals(DeepLinks.ask("demo.app"), shadowOf(ask.actionIntent).savedIntent.getStringExtra(MainActivity.EXTRA_ROUTE))
    }

    @Test
    fun `time up opens the rest screen for the app`() {
        notifier.timeUp(budget(usedMinutes = 30.0))
        val shown = only()
        assertEquals(Notifier.CH_WARNINGS, shown.channelId)
        assertEquals(app.getString(R.string.notify_time_up_title, "Demo"), shown.extras.getCharSequence("android.title").toString())
        assertEquals("Tap to see when Demo opens again.", shown.extras.getCharSequence("android.text").toString())
        val opens = shadowOf(shown.contentIntent).savedIntent
        assertEquals(BlockActivity::class.java.name, opens.component?.className)
        assertEquals("demo.app", opens.getStringExtra(BlockActivity.EXTRA_PACKAGE))
    }

    @Test
    fun `each kind of push goes on its own channel`() {
        val kinds = mapOf(
            "request_new" to Notifier.CH_REQUESTS,
            "request_decided" to Notifier.CH_DECISIONS,
            "invite" to Notifier.CH_SOCIAL,
            "approver_left" to Notifier.CH_SOCIAL,
            "alert" to Notifier.CH_ALERTS,
            "emergency" to Notifier.CH_ALERTS,
            "something_new" to Notifier.CH_SOCIAL,
        )
        for ((type, channel) in kinds) {
            manager.cancelAll()
            notifier.fromPush(mapOf("to" to "sam", "type" to type, "title" to "A $type"), signedInUid = "sam")
            assertEquals(type, channel, only().channelId)
        }
    }

    @Test
    fun `a new request can be answered from the notification`() {
        notifier.fromPush(mapOf("to" to "sam", "type" to "request_new", "requestId" to "r1", "title" to "Bee asks"), signedInUid = "sam")
        assertEquals(
            listOf(app.getString(R.string.request_say_yes), app.getString(R.string.request_not_today)),
            only().actions.map { it.title.toString() },
        )
    }

    private fun body() = only().extras.getCharSequence("android.text").toString()

    @Test
    fun `a reminder says why time is short, from hours ending, a cap or the week`() {
        val limit = AppLimit("demo.app", "Demo", 0, 0)
        notifier.maybeWarn(AppBudget(limit, 0, 0, 0, 0, untilScheduleChangeMs = 14 * 60_000L))
        assertEquals(app.getString(R.string.notify_warning_body_hours, "Demo"), body())
        manager.cancelAll()

        notifier.maybeWarn(AppBudget(limit.copy(dailyMinutes = 60), 0, 0, 0, 0, capRemainingMs = 9 * 60_000L, untilCapEndsMs = 60 * 60_000L,
            cap = TimeCap(listOf(1, 2, 3, 4, 5, 6, 7), 0, 1440, 30)))
        assertEquals("Your Demo time for these hours is almost used. Demo opens again when they end.", body())
        manager.cancelAll()

        // The hours are closed when the cap ends, so it says when they open.
        val now = ZonedDateTime.of(2026, 1, 5, 9, 41, 0, 0, ZoneOffset.UTC)
        notifier.maybeWarn(AppBudget(limit.copy(packageName = "demo.closed", dailyMinutes = 60), 0, 0, 0, 0, capRemainingMs = 9 * 60_000L,
            untilCapEndsMs = 60 * 60_000L, closedAfterRestMs = 3 * 60 * 60_000L), now)
        val words = app.getString(R.string.notify_warning_body_cap_until, "Demo", opensAtText(4 * 60 * 60_000L, now))
        assertEquals(words, body())
        // Opened out, it shows all of its words.
        assertEquals(words, only().extras.getCharSequence("android.bigText").toString())
        manager.cancelAll()

        notifier.maybeWarn(AppBudget(limit.copy(weeklyMinutes = 120), 0, 116 * 60_000L, 0, 0))
        assertEquals(app.getString(R.string.notify_warning_body_week, "Demo"), body())
    }

    @Test
    fun `a reminder counts a time approved ahead`() {
        val minute = 60_000L
        val now = ZonedDateTime.of(2026, 1, 5, 9, 41, 0, 0, ZoneOffset.UTC)
        val limit = AppLimit("demo.app", "Demo", 60, 0, breaks = Breaks(30, 60))
        val capped = AppBudget(limit, 0, 0, 0, 0, capRemainingMs = 9 * minute, untilCapEndsMs = 120 * minute, opensLaterInMs = 60 * minute)
        notifier.maybeWarn(capped, now)
        assertEquals(app.getString(R.string.notify_warning_body_cap_until, "Demo", opensAtText(60 * minute, now)), body())
        manager.cancelAll()

        // It starts during the break, so the break ends then.
        val using = AppBudget(limit, 10 * minute, 0, 0, 0, breakLeftMs = 5 * minute, useStartedAt = 1_000L, opensLaterInMs = 30 * minute)
        notifier.maybeWarn(using, now)
        assertEquals(app.getString(R.string.notify_warning_body_break_until, "Demo", opensAtText(30 * minute, now)), body())
        manager.cancelAll()

        // It starts before the time runs out: the app doesn't rest.
        notifier.maybeWarn(capped.copy(capRemainingMs = 4 * minute, opensLaterInMs = 3 * minute), now)
        assertEquals(0, posted())
    }

    @Test
    fun `a push missing its kind is dropped, and one missing its title is Meadow's`() {
        notifier.fromPush(mapOf("to" to "sam", "title" to "No kind"), signedInUid = "sam")
        assertEquals(0, posted())
        notifier.fromPush(mapOf("to" to "sam", "type" to "invite", "inviteId" to "i1"), signedInUid = "sam")
        assertEquals(app.getString(R.string.app_name), only().extras.getCharSequence("android.title").toString())
    }

    @Test
    fun `an alert about a garden opens that garden, and one without opens the circle`() {
        notifier.fromPush(mapOf("to" to "sam", "type" to "alert", "uid" to "robin", "title" to "Robin"), signedInUid = "sam")
        assertEquals(DeepLinks.friend("robin"), shadowOf(only().contentIntent).savedIntent.getStringExtra(MainActivity.EXTRA_ROUTE))
        manager.cancelAll()
        notifier.fromPush(mapOf("to" to "sam", "type" to "chat", "title" to "Bee"), signedInUid = "sam")
        assertEquals(null, shadowOf(only().contentIntent).savedIntent.getStringExtra(MainActivity.EXTRA_ROUTE))
    }

    @Test
    fun `with notifications off, nothing is posted`() {
        shadowOf(manager).setNotificationsEnabled(false)
        notifier.fromPush(chatPush(to = "sam"), signedInUid = "sam")
        assertEquals(0, posted())
    }

    @Test
    fun `a break coming first is named, and each use earns its own reminders (#215)`() {
        val limit = AppLimit("demo.app", "Demo", 60, 0, breaks = Breaks(30, 60))
        fun using(started: Long) = AppBudget(limit, 10 * 60_000L, 0L, 0, 0, breakLeftMs = 5 * 60_000L, useStartedAt = started)
        notifier.maybeWarn(using(1_000L))
        val shown = only()
        assertEquals("A break in 5m on Demo\u00A0🌷", shown.extras.getCharSequence("android.title").toString())
        assertEquals("Demo rests for 1h after that.", shown.extras.getCharSequence("android.text").toString())
        manager.cancelAll()
        // The same use: said once.
        notifier.maybeWarn(using(1_000L))
        assertEquals(0, posted())
        // The next use, after a break: said again.
        notifier.maybeWarn(using(9_000_000L))
        assertEquals(1, posted())
    }

    @Test
    fun `a time approved ahead warns before its end, unless the app's own limit keeps it open`() {
        val open = OpenNow(endsInMs = 5 * 60_000L)
        notifier.maybeWarn(budget(usedMinutes = 10.0).copy(open = open.copy(staysOpen = true)))
        assertEquals(0, posted())
        notifier.maybeWarn(budget(usedMinutes = 40.0).copy(open = open))
        val said = shadowOf(manager).allNotifications.single().extras
        assertEquals("5m left on Demo\u00A0🌷", said.getCharSequence("android.title").toString())
        assertEquals("The time you asked for on Demo ends soon. After that, your limit applies again.", said.getCharSequence("android.text").toString())
    }
}
