package dev.pcoffline.meadow.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.data.LocalStore
import java.util.concurrent.TimeUnit

/**
 * When the update pop-up shows.
 *
 * - When Meadow opens and a new version is ready, at most once in [GAP_MS]. Meadow checks as it
 *   opens only when the last check is older than the chosen interval ([shouldCheck]).
 * - When a person taps the update notification, at once.
 * - Never again for a version that the person dismissed. A newer version shows again.
 */
class UpdatePrompt(private val store: LocalStore, private val now: () -> Long = System::currentTimeMillis) {
    /** Whether the pop-up may show for [version]: from the notification, or when Meadow opens. */
    fun mayShow(version: String, fromNotification: Boolean): Boolean =
        store.dismissedUpdate != version && (fromNotification || now() - store.updatePromptShownAt >= GAP_MS)

    fun shown() {
        store.updatePromptShownAt = now()
    }

    /** No pop-up and no notification for [version] again. */
    fun dismiss(version: String) {
        store.dismissedUpdate = version
    }

    fun isDismissed(version: String): Boolean = store.dismissedUpdate == version

    /**
     * Whether Meadow asks GitHub for a release as it opens: when the last check on its own, as it
     * opened or in the background, is older than the interval that the person chose.
     */
    fun shouldCheck(): Boolean = now() - store.updateCheckedAt >= store.updateEveryMinutes.value * 60_000L

    fun checked() {
        store.updateCheckedAt = now()
    }

    companion object {
        const val GAP_MS = 30 * 60 * 1000L
        const val REMIND_AFTER_MINUTES = 60L
    }
}

/** An hour after Remind me later: the update notification again, unless the version was dismissed. */
class UpdateReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val version = inputData.getString(KEY_VERSION) ?: return Result.success()
        if (!UpdatePrompt(AppGraph.store).isDismissed(version)) AppGraph.notifier.updateAvailable(version)
        return Result.success()
    }

    companion object {
        private const val NAME = "meadow-update-reminder"
        internal const val KEY_VERSION = "version"

        /** Replaces an earlier reminder, so one notification comes. */
        fun schedule(context: Context, version: String) {
            val request = OneTimeWorkRequestBuilder<UpdateReminderWorker>()
                .setInitialDelay(UpdatePrompt.REMIND_AFTER_MINUTES, TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY_VERSION to version))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
