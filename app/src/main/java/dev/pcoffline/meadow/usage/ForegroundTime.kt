package dev.pcoffline.meadow.usage

/**
 * The parts of the system usage log that matter for screen time. [className] is the activity, so
 * one of an app's screens closing behind another of its screens doesn't end the visit.
 */
data class ScreenEvent(val time: Long, val kind: Kind, val packageName: String, val className: String? = null) {
    enum class Kind {
        /** An app's activity came to the front. */
        RESUMED,

        /** An app's activity went to the background. It can still be visible, under another window. */
        PAUSED,

        /** An app's activity is no longer visible (logged from Android 10). */
        STOPPED,

        /** The screen turned off, locked, or the phone shut down. */
        SCREEN_OFF,

        /** The phone booted. Whatever was open before it lost power ended at the last event before this. */
        STARTUP,
    }
}

/** One stretch of an app on screen, from [start] to [end] (epoch millis). */
data class Visit(val start: Long, val end: Long) {
    val length: Long get() = end - start
}

/**
 * The activities that are resumed, the latest last: what a reader of the log keeps between reads.
 * The app on screen ([app]) is the latest one's. An activity with no class stands for each
 * activity of its app.
 */
class Front internal constructor(internal val activities: List<Activity>) {
    internal data class Activity(val packageName: String, val className: String?)

    /** The app on screen, or null. */
    val app: String? get() = activities.lastOrNull()?.packageName

    override fun equals(other: Any?) = other is Front && other.activities == activities

    override fun hashCode() = activities.hashCode()

    override fun toString() = "Front$activities"

    companion object {
        val NONE = Front(emptyList())

        /** [app] on screen, with nothing known under it. */
        fun of(app: String?) = app?.let { Front(listOf(Activity(it, null))) } ?: NONE
    }
}

/**
 * Pure screen-time arithmetic over usage events (#243). It keeps each activity that is resumed,
 * not only the last one:
 * - A resume puts the activity on top.
 * - A pause or a stop takes it out. A pause with no class takes out each activity of its app.
 * - The screen going off, the keyguard, a shutdown and a startup take out all of them.
 *
 * The app on screen is the top one's. When it pauses, the one under it counts again from then.
 * This counts a game under another app's overlay (Game Booster, Game Turbo) that never pauses.
 * Only one app counts at a time.
 *
 * [visibleTotals] and [visibleVisits] count each app while it is visible instead: from an
 * activity's resume until it stops, as Android counts its own visible time, and always while it is
 * the app on screen. Several apps can count at once.
 */
object ForegroundTime {

    /**
     * Milliseconds each app was visible within [start, end) (#243): from one of its activities'
     * resume until that activity stops. This counts an app under another app's overlay, in split
     * screen and in picture-in-picture. Before Android 10 the log has no stops ([stopsLogged] false):
     * then an activity is visible until it pauses. Events may begin before [start].
     */
    fun visibleTotals(events: Iterable<ScreenEvent>, start: Long, end: Long, stopsLogged: Boolean = true): Map<String, Long> {
        val totals = HashMap<String, Long>()
        replayVisible(events, start, end, stopsLogged) { pkg, from, to -> totals[pkg] = (totals[pkg] ?: 0L) + (to - from) }
        return totals
    }

    /** Each app's visible stretches within [start, end), in order of time, as [visibleTotals] counts them. */
    fun visibleVisits(events: Iterable<ScreenEvent>, start: Long, end: Long, stopsLogged: Boolean = true): Map<String, List<Visit>> {
        val visits = HashMap<String, MutableList<Visit>>()
        replayVisible(events, start, end, stopsLogged) { pkg, from, to -> visits.getOrPut(pkg) { ArrayList() } += Visit(from, to) }
        return visits
    }

    private fun replayVisible(events: Iterable<ScreenEvent>, start: Long, end: Long, stopsLogged: Boolean, onVisit: (String, Long, Long) -> Unit) {
        val started = Started(stopsLogged)
        var resumed = Resumed()
        val since = LinkedHashMap<String, Long>()
        var lastTime = Long.MIN_VALUE

        fun settle(at: Long) {
            // The app on screen is always visible, so this never counts less than [totals].
            val visible = started.packages() + listOfNotNull(resumed.app)
            since.keys.filter { it !in visible }.forEach { pkg ->
                val from = maxOf(since.remove(pkg)!!, start)
                val to = minOf(at, end)
                if (to > from) onVisit(pkg, from, to)
            }
            visible.forEach { if (it !in since) since[it] = at }
        }

        // The events of one millisecond count as one change.
        for (group in byTime(events)) {
            val time = group.first().time
            val ranked = if (group.size > 1) group.sortedBy(::rank) else group
            val startup = ranked.indexOfFirst { it.kind == ScreenEvent.Kind.STARTUP }
            if (startup >= 0) {
                // Whatever was open before the phone lost power ended at the last event before this.
                started.clear()
                resumed = Resumed()
                settle(if (startup > 0 || lastTime == Long.MIN_VALUE) time else lastTime)
            }
            // A resume and a stop of one screen in one millisecond hold in the order that Android
            // wrote them, as in Android's own visible time. The screen going off holds over both.
            group.sortedBy { if (it.kind == ScreenEvent.Kind.SCREEN_OFF || it.kind == ScreenEvent.Kind.STARTUP) 1 else 0 }
                .forEach(started::apply)
            ranked.forEach(resumed::apply)
            settle(time)
            lastTime = time
        }
        started.clear()
        resumed = Resumed()
        settle(end)
    }

    /** Milliseconds each app spent on screen within [start, end). Events may begin before [start]. */
    fun totals(events: Iterable<ScreenEvent>, start: Long, end: Long): Map<String, Long> {
        val totals = HashMap<String, Long>()
        replay(events, start, end) { pkg, from, to -> totals[pkg] = (totals[pkg] ?: 0L) + (to - from) }
        return totals
    }

    /** Each app's visits within [start, end), in order of time. Events may begin before [start]. */
    fun visits(events: Iterable<ScreenEvent>, start: Long, end: Long): Map<String, List<Visit>> {
        val visits = HashMap<String, MutableList<Visit>>()
        replay(events, start, end) { pkg, from, to -> visits.getOrPut(pkg) { ArrayList() } += Visit(from, to) }
        return visits
    }

    /** Replays [events], and hands each visit within [start, end) to [onVisit]. */
    private fun replay(events: Iterable<ScreenEvent>, start: Long, end: Long, onVisit: (String, Long, Long) -> Unit) {
        val resumed = Resumed()
        var front: String? = null
        var since = 0L
        var lastTime = Long.MIN_VALUE

        fun moveTo(next: String?, at: Long) {
            if (next == front) return
            front?.let { pkg ->
                val from = maxOf(since, start)
                val to = minOf(at, end)
                if (to > from) onVisit(pkg, from, to)
            }
            front = next
            since = at
        }

        val ordered = inOrder(events)
        ordered.forEachIndexed { i, event ->
            // Whatever was open before the phone lost power ended at the last event before this.
            if (event.kind == ScreenEvent.Kind.STARTUP) moveTo(null, if (lastTime == Long.MIN_VALUE) event.time else lastTime)
            resumed.apply(event)
            // The events of one millisecond count as one change, so a pause and a resume of the
            // same app don't split its visit.
            if (i == ordered.lastIndex || ordered[i + 1].time != event.time) moveTo(resumed.app, event.time)
            lastTime = event.time
        }
        moveTo(null, end)
    }

    /** What is on screen after replaying [events] on top of [before]. */
    fun frontAfter(before: Front, events: Iterable<ScreenEvent>): Front {
        val resumed = Resumed(before.activities)
        inOrder(events).forEach(resumed::apply)
        return resumed.front()
    }

    /** The app on screen after replaying [events] on top of [current], with nothing known under it. */
    fun foregroundAfter(current: String?, events: Iterable<ScreenEvent>): String? = frontAfter(Front.of(current), events).app

    /**
     * [events] with each pause before each resume of the same time. Android can write a pause and
     * a resume in the same millisecond in either order, and the resume is the one that holds.
     */
    private fun inOrder(events: Iterable<ScreenEvent>): List<ScreenEvent> =
        byTime(events).flatMap { if (it.size > 1) it.sortedBy(::rank) else it }

    /** [events] in runs of one millisecond each, in the order that Android wrote them. */
    private fun byTime(events: Iterable<ScreenEvent>): List<List<ScreenEvent>> {
        val runs = ArrayList<MutableList<ScreenEvent>>()
        for (event in events) {
            val last = runs.lastOrNull()
            if (last != null && last.first().time == event.time) last += event else runs += mutableListOf(event)
        }
        return runs
    }

    /** Pauses and stops first, then resumes, then the screen going off, within one millisecond. */
    private fun rank(event: ScreenEvent) = when (event.kind) {
        ScreenEvent.Kind.PAUSED, ScreenEvent.Kind.STOPPED -> 0
        ScreenEvent.Kind.RESUMED -> 1
        ScreenEvent.Kind.SCREEN_OFF, ScreenEvent.Kind.STARTUP -> 2
    }

    /** The resumed activities while a log replays, the latest last. */
    private class Resumed(start: List<Front.Activity> = emptyList()) {
        private val activities = ArrayList(start)

        val app: String? get() = activities.lastOrNull()?.packageName

        fun front() = Front(activities.toList())

        fun apply(event: ScreenEvent) {
            when (event.kind) {
                ScreenEvent.Kind.RESUMED -> {
                    val activity = Front.Activity(event.packageName, event.className)
                    activities.remove(activity)
                    activities += activity
                }
                // Moving between an app's own screens reports the old one's pause or stop after
                // the new one has resumed: that takes out only the old one.
                ScreenEvent.Kind.PAUSED, ScreenEvent.Kind.STOPPED -> activities.removeAll { it.endsWith(event) }
                ScreenEvent.Kind.SCREEN_OFF, ScreenEvent.Kind.STARTUP -> activities.clear()
            }
        }
    }

    /** The started (visible) activities while a log replays: from each resume until its stop. */
    private class Started(private val stopsLogged: Boolean) {
        private val activities = ArrayList<Front.Activity>()

        fun packages(): Set<String> = activities.mapTo(LinkedHashSet()) { it.packageName }

        fun clear() = activities.clear()

        fun apply(event: ScreenEvent) {
            when (event.kind) {
                ScreenEvent.Kind.RESUMED -> Front.Activity(event.packageName, event.className).let { if (it !in activities) activities += it }
                // A paused activity can still be visible, under another window or in picture-in-picture.
                ScreenEvent.Kind.PAUSED -> if (!stopsLogged) activities.removeAll { it.endsWith(event) }
                ScreenEvent.Kind.STOPPED -> activities.removeAll { it.endsWith(event) }
                ScreenEvent.Kind.SCREEN_OFF, ScreenEvent.Kind.STARTUP -> activities.clear()
            }
        }
    }

    /**
     * Whether a pause or a stop in [event] ends this activity. Moving between an app's own screens
     * reports the old one's pause or stop after the new one has resumed: that ends only the old one.
     * An event or an activity with no class stands for each activity of the app.
     */
    private fun Front.Activity.endsWith(event: ScreenEvent): Boolean =
        packageName == event.packageName && (className == null || event.className == null || className == event.className)
}
