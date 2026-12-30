package dev.pcoffline.meadow.notifications

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.pcoffline.meadow.MainActivity
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.LocalStore
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.BlockActivity
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.navigation.DeepLinks
import dev.pcoffline.meadow.ui.opensAtText
import java.time.ZonedDateTime

class Notifier(private val context: Context, private val store: LocalStore) {
    private val manager = NotificationManagerCompat.from(context)
    private val res get() = context.resources

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: Int, importance: Int, description: Int? = null) =
            NotificationChannel(id, context.getString(name), importance).apply {
                description?.let { this.description = context.getString(it) }
            }
        listOf(
            channel(CH_GUARDIAN, R.string.channel_guardian, NotificationManager.IMPORTANCE_MIN, R.string.channel_guardian_description)
                .apply { setShowBadge(false) },
            channel(CH_WARNINGS, R.string.channel_warnings, NotificationManager.IMPORTANCE_DEFAULT, R.string.channel_warnings_description),
            channel(CH_REQUESTS, R.string.channel_requests, NotificationManager.IMPORTANCE_HIGH, R.string.channel_requests_description),
            channel(CH_DECISIONS, R.string.channel_decisions, NotificationManager.IMPORTANCE_HIGH, R.string.channel_decisions_description),
            channel(CH_CHAT, R.string.channel_chat, NotificationManager.IMPORTANCE_HIGH),
            channel(CH_SOCIAL, R.string.channel_social, NotificationManager.IMPORTANCE_DEFAULT, R.string.channel_social_description),
            channel(CH_ALERTS, R.string.channel_alerts, NotificationManager.IMPORTANCE_HIGH, R.string.channel_alerts_description),
            channel(CH_UPDATES, R.string.channel_updates, NotificationManager.IMPORTANCE_LOW, R.string.channel_updates_description),
        ).forEach(nm::createNotificationChannel)
    }

    /**
     * The names of the channels for chats and requests that are turned off, or all of them when
     * Meadow's notifications are off altogether (null then).
     */
    fun silentMessageChannels(): List<String>? {
        if (!manager.areNotificationsEnabled()) return null
        return listOf(CH_CHAT, CH_REQUESTS, CH_DECISIONS).mapNotNull { id ->
            manager.getNotificationChannel(id)?.takeIf { it.importance == NotificationManager.IMPORTANCE_NONE }?.name?.toString()
        }
    }

    fun guardianNotification(text: String): Notification =
        NotificationCompat.Builder(context, CH_GUARDIAN)
            .setSmallIcon(R.drawable.ic_flower)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openApp(null, 0))
            .build()

    private var guardianText: String? = null

    /** Updates the ongoing notification, only when its text actually changes. */
    fun updateGuardian(text: String) {
        if (text == guardianText) return
        guardianText = text
        post(GUARDIAN_ID, guardianNotification(text))
    }

    /**
     * A reminder as an app's time runs out, at each of [WARNING_POINTS_MS], once each per day.
     * Only a notification: the app on screen is never covered before its time is up.
     */
    fun maybeWarn(budget: AppBudget, now: ZonedDateTime = ZonedDateTime.now()) {
        val remaining = budget.remainingMs
        if (remaining <= 0 || remaining == Long.MAX_VALUE || budget.emergency) return
        val threshold = warningPoint(remaining) ?: return
        val breakFirst = budget.breakComesFirst && (budget.breakLeftMs ?: Long.MAX_VALUE) <= remaining
        // The end of a time approved ahead is no news when the app's own limit keeps it open.
        if (budget.open?.staysOpen == true && !breakFirst) return
        // A time approved ahead starts before this time runs out: the app doesn't rest then.
        if (budget.opensLaterInMs != null && budget.opensLaterInMs <= remaining) return
        val today = Days.todayKey()
        // Extra time from a Bumblebee changes the allowance, and earns its own reminders.
        // Each cap's hours earn their own reminders, and so does each use before a break.
        // A time approved ahead has reminders of its own too.
        val key = "${budget.limit.packageName}|$today|$threshold|${budget.dailyAllowedMs}/${budget.weeklyAllowedMs}|${budget.cap?.from}" +
            (if (budget.open != null) "|open" else "") + if (breakFirst) "|break${budget.useStartedAt}" else ""
        val warned = store.warnedKeys
        if (key in warned) return
        store.warnedKeys = warned.filter { it.contains("|$today|") }.toSet() + key
        val app = budget.limit.appName
        val title = if (breakFirst) R.string.notify_warning_title_break else R.string.notify_warning_title
        val body = when {
            breakFirst -> {
                val rest = budget.breaksNow?.restMinutes ?: 0
                // A time approved ahead that starts during the break ends it.
                val opens = budget.opensLaterInMs?.takeIf { budget.open == null && it < remaining + rest * AppBudget.MINUTE }
                if (opens == null) context.getString(R.string.notify_warning_body_break, app, res.minutesText(rest))
                else context.getString(R.string.notify_warning_body_break_until, app, opensAtText(opens, now))
            }
            budget.open != null -> context.getString(R.string.notify_warning_body_open, app)
            budget.untilScheduleChangeMs != null && budget.untilScheduleChangeMs <= remaining -> context.getString(R.string.notify_warning_body_hours, app)
            budget.capRemainingMs != null && budget.capRemainingMs <= remaining -> {
                // With hours closed after the cap, or a time approved ahead before its end, it doesn't open when the cap ends.
                val opens = budget.wakesInMs?.takeIf { budget.closedAfterRestMs > 0L || budget.approvedFirst }
                if (opens == null) context.getString(R.string.notify_warning_body_cap, app)
                else context.getString(R.string.notify_warning_body_cap_until, app, opensAtText(opens, now))
            }
            budget.weeklyIsTighter -> context.getString(R.string.notify_warning_body_week, app)
            else -> context.getString(R.string.notify_warning_body_today, app)
        }
        val pkg = budget.limit.packageName
        val builder = NotificationCompat.Builder(context, CH_WARNINGS)
            .setSmallIcon(R.drawable.ic_flower)
            .setContentTitle(context.getString(title, timeLeftText(remaining), app))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setTimeoutAfter(remaining + 60_000L)
        // Asking early, before the time runs out.
        if (store.approverCount.value > 0) {
            builder.addAction(0, context.getString(R.string.notify_warning_ask), openApp(DeepLinks.ask(pkg), ("ask$pkg").hashCode()))
        }
        post(pkg.hashCode(), builder.build())
    }

    /** Time left, rounded up, so a reminder at 15 minutes reads "15m", and seconds in the last minute. */
    internal fun timeLeftText(remainingMs: Long): String =
        if (remainingMs < 60_000L) {
            context.getString(R.string.duration_seconds, ((remainingMs + 999) / 1000).toInt())
        } else {
            res.minutesText(((remainingMs + 59_999) / 60_000).toInt())
        }

    /** Shown when an app can't be closed on screen (no overlay permission): tap to see the rest screen. */
    fun timeUp(budget: AppBudget) {
        val intent = Intent(context, BlockActivity::class.java)
            .putExtra(BlockActivity.EXTRA_PACKAGE, budget.limit.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        post(
            budget.limit.packageName.hashCode(),
            NotificationCompat.Builder(context, CH_WARNINGS)
                .setSmallIcon(R.drawable.ic_flower)
                .setContentTitle(context.getString(R.string.notify_time_up_title, budget.limit.appName))
                .setContentText(context.getString(R.string.notify_time_up_body, budget.limit.appName))
                .setOnlyAlertOnce(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, budget.limit.packageName.hashCode(), intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .setAutoCancel(true)
                .build(),
        )
    }

    /**
     * Builds a notification from a data-only push. Titles and bodies come from the backend's copy.ts.
     * Only a push addressed (in `to`) to [signedInUid] is shown: one for an account that used to be
     * signed in on this phone, or arriving while nobody is, is dropped. A message in the chat on
     * the screen is dropped too: the chat shows it.
     */
    fun fromPush(data: Map<String, String>, signedInUid: String?) {
        if (signedInUid == null || data["to"] != signedInUid) return
        val type = data["type"] ?: return
        if (type == "chat" && data["chatId"] != null && data["chatId"] == chatOnScreen) return
        val title = data["title"] ?: context.getString(R.string.app_name)
        val body = data["body"].orEmpty()
        val id = (data["requestId"] ?: data["chatId"] ?: data["inviteId"] ?: (type + title)).hashCode()
        val friend = data["uid"]?.let(DeepLinks::friend)
        val (channel, link) = when (type) {
            "request_new" -> CH_REQUESTS to DeepLinks.requests()
            "request_decided" -> CH_DECISIONS to DeepLinks.requests()
            "chat" -> CH_CHAT to data["chatId"]?.let(DeepLinks::chat)
            "invite", "invite_accepted", "approver_left", "approver_leaving", "approver_kept" -> CH_SOCIAL to DeepLinks.circle()
            "alert", "emergency" -> CH_ALERTS to (friend ?: DeepLinks.circle())
            // Shows on the channel it tests, so that channel's own setting decides whether it's seen.
            "test" -> (if (data["channel"] == CH_REQUESTS) CH_REQUESTS else CH_CHAT) to DeepLinks.troubleshoot()
            else -> CH_SOCIAL to null
        }
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_flower)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(openApp(link, id))
        if (type == "chat") builder.setCategory(NotificationCompat.CATEGORY_MESSAGE)
        val requestId = data["requestId"]
        if (type == "request_new" && requestId != null) {
            builder.addAction(0, context.getString(R.string.request_say_yes), RequestActionReceiver.intent(context, requestId, id, approve = true))
            builder.addAction(0, context.getString(R.string.request_not_today), RequestActionReceiver.intent(context, requestId, id, approve = false))
        }
        post(id, builder.build())
    }

    /**
     * The chat on the screen while Meadow is in front, or null. Pushes come on another thread.
     */
    @Volatile
    private var chatOnScreen: String? = null

    /** [chatId] is on the screen: its messages don't notify, and the notifications it has go. */
    fun chatShown(chatId: String) {
        chatOnScreen = chatId
        cancel(chatId.hashCode())
    }

    /** [chatId] left the screen, or Meadow went to the background: its messages notify again. */
    fun chatHidden(chatId: String) {
        if (chatOnScreen == chatId) chatOnScreen = null
    }

    /** A new release is out; tapping opens Meadow with the update pop-up. */
    fun updateAvailable(version: String) {
        post(
            UPDATE_ID,
            NotificationCompat.Builder(context, CH_UPDATES)
                .setSmallIcon(R.drawable.ic_flower)
                .setContentTitle(context.getString(R.string.notify_update_title, version))
                .setContentText(context.getString(R.string.notify_update_body))
                .setAutoCancel(true)
                .setContentIntent(openApp(DeepLinks.update(), UPDATE_ID))
                .build(),
        )
    }

    /**
     * Android needs a yes before installing an update, and Meadow isn't on screen to ask for it.
     * Tapping opens Android's [confirm]ation.
     */
    fun confirmUpdate(confirm: Intent) {
        post(
            UPDATE_ID,
            NotificationCompat.Builder(context, CH_UPDATES)
                .setSmallIcon(R.drawable.ic_flower)
                .setContentTitle(context.getString(R.string.notify_update_confirm_title))
                .setContentText(context.getString(R.string.notify_update_confirm_body))
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, UPDATE_ID, confirm,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .build(),
        )
    }

    fun cancel(id: Int) = manager.cancel(id)

    private fun openApp(link: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (link != null) intent.putExtra(MainActivity.EXTRA_ROUTE, link)
        return PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    @SuppressLint("MissingPermission") // Checked via areNotificationsEnabled().
    private fun post(id: Int, notification: Notification) {
        if (manager.areNotificationsEnabled()) manager.notify(id, notification)
    }

    companion object {
        /** When to remind someone that an app's time is running out: 15, 10, 5, 2 and 1 minutes, then 30 seconds left. */
        val WARNING_POINTS_MS = listOf(15, 10, 5, 2, 1).map { it * 60_000L } + 30_000L

        /** The reminder [remainingMs] has reached: the smallest of [WARNING_POINTS_MS] at or above it. */
        internal fun warningPoint(remainingMs: Long): Long? = WARNING_POINTS_MS.lastOrNull { remainingMs <= it }


        const val GUARDIAN_ID = 1
        const val UPDATE_ID = 2
        const val CH_GUARDIAN = "guardian"
        const val CH_WARNINGS = "warnings"
        const val CH_REQUESTS = "requests"
        const val CH_DECISIONS = "decisions"
        const val CH_CHAT = "chat"
        const val CH_SOCIAL = "social"
        const val CH_ALERTS = "alerts"
        const val CH_UPDATES = "updates"
    }
}
