package dev.pcoffline.meadow.enforcement

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.durationText
import dev.pcoffline.meadow.notifications.Notifier
import dev.pcoffline.meadow.usage.Front
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps Meadow alive with a quiet ongoing notification, refreshes the "time left" summary, keeps
 * an eye on protections, and polls the foreground app itself whenever the accessibility
 * keeper is not running.
 */
class GuardianService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastBlocked: Pair<String, Long>? = null
    private var front = Front.NONE
    private var probedUntil = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val notification = AppGraph.notifier.guardianNotification(getString(R.string.guardian_starting))
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, Notifier.GUARDIAN_ID, notification, type)
        } catch (e: IllegalStateException) {
            // Android 12 and later can refuse this when it restarts the service in the background.
            // The next sync or the next look at Meadow starts it again.
            Log.w(TAG, "Could not go to the foreground", e)
            stopSelf()
            return
        }
        scope.launch { loop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private suspend fun loop() {
        val power = getSystemService(PowerManager::class.java)
        var tick = 0
        while (scope.isActive) {
            // Nothing can be used with the screen off, so there's nothing to check.
            if (!power.isInteractive) {
                delay(SCREEN_OFF_DELAY_MS)
                tick = 0
                continue
            }
            runCatching {
                if (GuardianAccessibilityService.running) {
                    probedUntil = 0L
                    front = Front.NONE
                } else {
                    pollForeground()
                }
                if (tick % 12 == 0) {
                    updateSummary()
                    AppGraph.protection.check()
                    // Apps that started resting since (their hours ended) go quiet too.
                    MeadowNotificationListener.sweepAll()
                }
            }.onFailure { Log.w(TAG, "Guardian tick failed", it) }
            tick++
            delay(5_000L)
        }
    }

    /** Fallback enforcement through the usage log when accessibility is off. */
    private fun pollForeground() {
        val now = System.currentTimeMillis()
        // The first probe looks back an hour; later ones read events since the previous probe,
        // overlapping a little because the system can log an event a moment after it happened.
        val from = if (probedUntil == 0L) now - 60 * 60_000L else probedUntil - PROBE_OVERLAP_MS
        front = AppGraph.tracker.frontAfter(front, from, now)
        probedUntil = now
        val pkg = front.app ?: return
        AppGraph.engine.setForeground(pkg)
        val budget = AppGraph.engine.budget(pkg) ?: return
        if (!budget.exhausted) {
            if (!budget.emergency) AppGraph.notifier.maybeWarn(budget)
            return
        }
        // Starting an activity from the background requires the overlay permission; without it,
        // a notification asks to rest the app instead, repeated at most once a minute.
        val canShow = Settings.canDrawOverlays(this)
        val last = lastBlocked
        if (last != null && last.first == pkg && now - last.second < if (canShow) 4_000L else 60_000L) return
        lastBlocked = pkg to now
        if (canShow) BlockActivity.launch(this, pkg) else AppGraph.notifier.timeUp(budget)
        MeadowNotificationListener.rest(this, pkg)
    }

    private fun updateSummary() {
        val budgets = AppGraph.engine.budgets()
        val emergency = AppGraph.store.emergency.value
        val text = when {
            emergency?.isActive() == true ->
                getString(R.string.guardian_emergency, resources.durationText(emergency.untilMillis - System.currentTimeMillis()))
            budgets.isEmpty() -> getString(R.string.guardian_no_limits)
            else -> {
                val open = budgets.filter { !it.exhausted && it.remainingMs != Long.MAX_VALUE }.minByOrNull { it.remainingMs }
                val resting = budgets.count { it.exhausted }
                val left = open?.let { getString(R.string.guardian_left, it.limit.appName, resources.durationText(it.remainingMs)) }
                val sleeping = resting.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.guardian_resting, it, it) }
                when {
                    left != null && sleeping != null -> getString(R.string.guardian_joined, left, sleeping)
                    else -> left ?: sleeping ?: getString(R.string.guardian_starting)
                }
            }
        }
        AppGraph.notifier.updateGuardian(text)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MeadowGuardian"
        private const val SCREEN_OFF_DELAY_MS = 15_000L
        private const val PROBE_OVERLAP_MS = 2_000L

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, GuardianService::class.java))
            }.onFailure { Log.w(TAG, "Could not start guardian", it) }
        }
    }
}
