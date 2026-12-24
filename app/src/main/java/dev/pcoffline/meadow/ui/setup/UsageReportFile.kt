package dev.pcoffline.meadow.ui.setup

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.BuildConfig
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.Sites
import dev.pcoffline.meadow.usage.ReportedApp
import dev.pcoffline.meadow.usage.UsageReport
import java.time.ZoneId

/** Where saving a usage report stands. */
sealed interface ReportSave {
    data object Idle : ReportSave

    data object Saving : ReportSave

    /** Saved as the file named [name]. */
    data class Saved(val name: String) : ReportSave

    data object Failed : ReportSave
}

/** Usage reports (#243): today's limited apps, saved to a file that the person chooses. */
object UsageReportFile {
    /** The file name that the picker suggests. */
    fun suggestedName(): String = "meadow-usage-${Days.todayKey()}.txt"

    /** Whether any app has a limit, so that the report has something in it. */
    fun hasLimitedApps(): Boolean = limitedApps().isNotEmpty()

    private fun limitedApps() = AppGraph.store.limits.value.filter { !Sites.isSite(it.packageName) && AppGraph.engine.limitFor(it.packageName) != null }

    /** The report of today, as of now. Reads the usage log, so call it off the main thread. */
    fun text(): String {
        val now = System.currentTimeMillis()
        val start = Days.startMillis(Days.today())
        val tracker = AppGraph.tracker
        val log = tracker.usageBetween(start, now).orEmpty()
        val visible = tracker.visibleBetween(start, now)
        val android = tracker.androidToday(start, now)
        val used = AppGraph.engine.todayUsage(forceRefresh = true)
        val apps = limitedApps().map {
            val pkg = it.packageName
            ReportedApp(it.appName, pkg, log[pkg] ?: 0L, visible[pkg] ?: 0L, android?.let { a -> a[pkg] ?: 0L }, used[pkg] ?: 0L)
        }
        return UsageReport.text(
            apps = apps,
            events = tracker.logEvents(start, now),
            androidFrom = tracker.androidFrom,
            launchable = AppGraph.catalog.launchablePackages(),
            now = now,
            zone = ZoneId.systemDefault(),
            phone = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
            meadow = BuildConfig.VERSION_NAME,
            stopsLogged = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
        )
    }

    /** Writes [text] to [uri], and gives the file's name. Throws when the file can't be written. */
    fun write(context: Context, uri: Uri, text: String): String {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("No file at $uri")
        out.use { it.write(text.toByteArray()) }
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()
    }
}
