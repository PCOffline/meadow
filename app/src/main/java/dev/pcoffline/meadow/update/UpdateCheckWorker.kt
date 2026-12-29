package dev.pcoffline.meadow.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.data.LocalStore
import dev.pcoffline.meadow.notifications.Notifier
import java.util.concurrent.TimeUnit

/**
 * At the interval that the person chose, if automatic updates are on, looks for a new release and
 * offers it in a notification. WorkManager runs a missed check as soon as the network allows, and
 * counts the next one from then.
 */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!AppGraph.store.autoUpdate.value) return Result.success()
        UpdatePrompt(AppGraph.store).checked()
        val update = AppGraph.updater.check() ?: return Result.success()
        offer(update.version.toString(), AppGraph.store, AppGraph.notifier)
        return Result.success()
    }

    companion object {
        /** Notifies about [version] once, unless the person dismissed it in the pop-up. */
        internal fun offer(version: String, store: LocalStore, notifier: Notifier) {
            if (store.notifiedUpdate == version || UpdatePrompt(store).isDismissed(version)) return
            notifier.updateAvailable(version)
            store.notifiedUpdate = version
        }

        internal const val NAME = "meadow-update-check"

        /** The intervals that a person can choose, in minutes: 4 hours, 12 hours, a day and a week. */
        val EVERY_MINUTES = listOf(4 * 60, 12 * 60, 24 * 60, 7 * 24 * 60)

        /** A check every [everyMinutes], on Wi-Fi, or on any network with [mobileData]. */
        internal fun request(everyMinutes: Int, mobileData: Boolean): PeriodicWorkRequest =
            PeriodicWorkRequestBuilder<UpdateCheckWorker>(everyMinutes.toLong(), TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED)
                        .build(),
                )
                .build()

        /**
         * Schedules the check with the settings in [store]. Call it again after each change: the
         * work that is there takes the new settings, and keeps when it last ran.
         */
        fun schedule(context: Context, store: LocalStore = AppGraph.store) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request(store.updateEveryMinutes.value, store.updateOnMobile.value),
            )
        }
    }
}
