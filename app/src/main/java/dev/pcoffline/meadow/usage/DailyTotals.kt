package dev.pcoffline.meadow.usage

/** One app's line in one of Android's daily totals: when the total starts and ends, and the app's time on screen in it. */
internal data class DailyLine(val packageName: String, val start: Long, val end: Long, val ms: Long)

/**
 * Android's own daily totals, as a second measure of today's time (#243). The usage log can miss
 * an app that stays on screen under another window. Android's totals count the time that each
 * app is visible, so they catch that time.
 */
internal object DailyTotals {
    /**
     * Each app's time today, from the totals in [lines] that start inside today ([dayStart] to
     * [now]). Android starts a daily total near midnight, not on it. A total that starts before
     * [dayStart] also holds time from yesterday, so it isn't used. The part of today before the
     * first total is counted from the log: [before] gives each app's time from [dayStart] to the
     * time it is given. Null when no total starts today.
     */
    fun today(lines: List<DailyLine>, dayStart: Long, now: Long, before: (until: Long) -> Map<String, Long>): Map<String, Long>? {
        val totals = lines.filter { it.start in dayStart..now }.groupBy { it.start }.toSortedMap()
        if (totals.isEmpty()) return null
        val result = HashMap<String, Long>()
        var coveredUntil = Long.MIN_VALUE
        for ((start, total) in totals) {
            // Two totals that overlap would count the same time twice: the later one is left out.
            if (start < coveredUntil) continue
            total.forEach { if (it.ms > 0) result[it.packageName] = result[it.packageName].orZero() + it.ms }
            coveredUntil = total.maxOf { it.end }
        }
        val first = totals.firstKey()
        if (first > dayStart) before(first).forEach { (pkg, ms) -> if (ms > 0) result[pkg] = result[pkg].orZero() + ms }
        return result
    }

    /** The time in [android] of each app in [limited] that is more than its time in [log]. */
    fun raised(log: Map<String, Long>, android: Map<String, Long>?, limited: Set<String>): Map<String, Long> =
        android.orEmpty().filter { (pkg, ms) -> pkg in limited && ms > log[pkg].orZero() }

    /** Each app's larger time of [a] and [b]. */
    fun largest(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> =
        if (b.isEmpty()) a else a + b.filter { (pkg, ms) -> ms > a[pkg].orZero() }

    private fun Long?.orZero() = this ?: 0L
}
