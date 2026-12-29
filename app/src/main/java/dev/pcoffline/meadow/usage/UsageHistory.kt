package dev.pcoffline.meadow.usage

import android.content.Context
import dev.pcoffline.meadow.data.Days
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

/**
 * Daily usage per app. Finished days are cached on disk because the system event log only
 * reaches back a limited time, and monthly statistics need every day of the month. A day the
 * phone kept no record of reads as null, never as a guess.
 */
class UsageHistory(
    context: Context,
    private val tracker: UsageTracker,
    private val catalog: AppCatalog,
) {
    // Version 1 counted whole weeks and months of old usage as single days; it's dropped, not trusted.
    private val file = File(context.filesDir, FILE).also { File(context.filesDir, LEGACY_FILE).delete() }
    private val cache: MutableMap<String, Map<String, Long>> = load(file)

    // The time that limits counted for limited apps, where it was more than the log's (#243).
    private val countedFile = File(context.filesDir, COUNTED_FILE)
    private val countedDays: MutableMap<String, Map<String, Long>> = load(countedFile)

    /** Past days that Android has no record of, and when it last said so. A shared progress asks for weeks of them. */
    private val noRecord = HashMap<String, Long>()

    @Synchronized
    fun day(date: LocalDate): Map<String, Long>? {
        val today = Days.today()
        val key = Days.key(date)
        if (date.isBefore(today)) cache[key]?.let { return withCounted(key, it) }
        if (date.isAfter(today)) return emptyMap()
        if (noRecord[key]?.let { System.currentTimeMillis() - it in 0 until ASK_AGAIN_MS } == true) return null
        // A finished day is stored for good, so judge it against the apps installed now.
        if (date.isBefore(today)) refreshCatalog()
        // Without usage access every day reads as empty; a quiet day is only real with it.
        val readable = tracker.hasPermission()
        val usage = tracker.usageBetween(Days.startMillis(date), Days.endMillis(date))?.let(catalog::userFacing)
        if (usage == null) noRecord[key] = System.currentTimeMillis()
        if (date.isBefore(today) && usage != null && (readable || usage.isNotEmpty())) {
            cache[key] = usage
            prune(today)
            save()
        }
        return usage?.let { withCounted(key, it) }
    }

    /**
     * Notes [usage], the time that limits counted for limited apps on [date] where Android's own
     * totals had more than the log ([DailyTotals]). The day then shows the larger time of each app.
     */
    @Synchronized
    fun counted(date: LocalDate, usage: Map<String, Long>) {
        val key = Days.key(date)
        val before = countedDays[key].orEmpty()
        val after = DailyTotals.largest(before, usage)
        if (after == before) return
        countedDays[key] = after
        val oldest = Days.key(Days.today().minusDays(KEEP_DAYS))
        countedDays.keys.filter { it < oldest }.forEach { countedDays.remove(it) }
        runCatching { countedFile.writeText(Json.encodeToString<Map<String, Map<String, Long>>>(countedDays)) }
    }

    private fun withCounted(key: String, usage: Map<String, Long>): Map<String, Long> =
        DailyTotals.largest(usage, countedDays[key].orEmpty())

    /** Usage on [date] during its first [elapsedMs], to compare with the same stretch of today. */
    @Synchronized
    fun partialDay(date: LocalDate, elapsedMs: Long): Map<String, Long> {
        val start = Days.startMillis(date)
        return catalog.userFacing(tracker.usageBetween(start, minOf(start + elapsedMs, Days.endMillis(date))).orEmpty())
    }

    fun range(from: LocalDate, to: LocalDate): List<Pair<LocalDate, Map<String, Long>?>> {
        val days = mutableListOf<Pair<LocalDate, Map<String, Long>?>>()
        var d = from
        while (!d.isAfter(to)) {
            days += d to day(d)
            d = d.plusDays(1)
        }
        return days
    }

    // Looking up installed apps is slow, so a month of uncached days checks once, not thirty times.
    private var catalogCheckedAt = 0L

    private fun refreshCatalog() {
        val now = System.currentTimeMillis()
        if (now - catalogCheckedAt < CATALOG_FRESH_MS) return
        catalog.invalidate()
        catalogCheckedAt = now
    }

    private fun prune(today: LocalDate) {
        val oldest = Days.key(today.minusDays(KEEP_DAYS))
        cache.keys.filter { it < oldest }.forEach { cache.remove(it) }
    }

    private fun load(from: File): MutableMap<String, Map<String, Long>> =
        runCatching { Json.decodeFromString<Map<String, Map<String, Long>>>(from.readText()).toMutableMap() }
            .getOrDefault(mutableMapOf())

    private fun save() {
        runCatching { file.writeText(Json.encodeToString<Map<String, Map<String, Long>>>(cache)) }
    }

    companion object {
        /** How long a day without a record is taken for one. */
        private const val ASK_AGAIN_MS = 6 * 60 * 60_000L

        /** How far back history is kept; Growth doesn't page past it. */
        const val KEEP_DAYS = 120L
        const val FILE = "usage_history_v2.json"
        const val LEGACY_FILE = "usage_history.json"
        const val COUNTED_FILE = "usage_counted.json"
        private const val CATALOG_FRESH_MS = 60_000L
    }
}
