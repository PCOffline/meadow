package dev.pcoffline.meadow.usage

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One event of the usage log, as Android gave it. */
internal data class LogEvent(val time: Long, val type: Int, val packageName: String, val className: String?)

/** A limited app in a usage report, with its time today by each measure. */
internal data class ReportedApp(val name: String, val packageName: String, val logMs: Long, val visibleMs: Long, val androidMs: Long?, val limitMs: Long)

/**
 * A usage report (#243): today's time of each limited app by each measure, with the usage log's
 * events, so that a person can send it to whoever helps them when a time looks wrong. Meadow only
 * saves it. Other apps show as "another app"; the phone's own system packages keep their names, as
 * they can be what covered an app.
 */
internal object UsageReport {
    /** The phone's own packages that keep their names, by the start of their names. */
    private val SYSTEM_PREFIXES = listOf(
        "com.android.", "com.samsung.", "com.sec.", "com.miui.", "com.xiaomi.", "com.huawei.",
        "com.hihonor.", "com.oplus.", "com.coloros.", "com.oppo.", "com.vivo.", "com.bbk.", "com.asus.", "com.motorola.",
        "com.sonymobile.", "com.lge.", "com.oneplus.", "com.nothing.",
    )

    /** The events that tell when an app is on screen, and when the screen is. */
    val READ = setOf(RESUMED, PAUSED, STOPPED, SCREEN_ON, SCREEN_OFF, KEYGUARD_SHOWN, KEYGUARD_HIDDEN, SHUTDOWN, STARTUP)

    /** Whether [pkg] keeps its name: the system's, or the phone maker's, and not an app with an icon ([launchable]). */
    fun keepsName(pkg: String, launchable: Set<String>): Boolean =
        pkg == "android" || (pkg !in launchable && SYSTEM_PREFIXES.any { pkg.startsWith(it) })

    /**
     * The report's text, saved at [now] in [zone]. [events] are today's, in order of time. On a phone
     * that logs no "stopped" events ([stopsLogged] false, before Android 10), an app's visit ends
     * when it pauses.
     */
    fun text(
        apps: List<ReportedApp>,
        events: List<LogEvent>,
        androidFrom: Long?,
        launchable: Set<String>,
        now: Long,
        zone: ZoneId,
        phone: String,
        meadow: String,
        stopsLogged: Boolean = true,
    ): String = buildString {
        val saved = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm 'UTC'xxx", Locale.ENGLISH).withZone(zone)
        val clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH).withZone(zone)
        appendLine("Meadow usage report")
        appendLine("Saved: ${saved.format(Instant.ofEpochMilli(now))}")
        appendLine("Phone: $phone")
        appendLine("Meadow $meadow")
        appendLine("Covers: today from 00:00, limited apps only.")
        appendLine("Other apps show as \"another app\".")
        val limited = apps.map { it.packageName }.toSet()
        for (app in apps) {
            appendLine()
            appendLine("${app.name} (${app.packageName})")
            appendLine("  Usage log:              ${duration(app.logMs)}")
            appendLine("  Visible on screen:      ${duration(app.visibleMs)}")
            val android = app.androidMs?.let { "${duration(it)} (from ${clock.format(Instant.ofEpochMilli(androidFrom ?: 0L)).take(5)})" }
            appendLine("  Android's daily total:  ${android ?: "none that starts today"}")
            appendLine("  The limit uses:         ${duration(app.limitMs)}")
            appendLine("  Events:")
            val shown = eventsAround(app.packageName, events, stopsLogged)
            if (shown.isEmpty()) appendLine("    none today")
            shown.forEach { e ->
                val who = when {
                    e.packageName in limited || keepsName(e.packageName, launchable) -> e.packageName
                    else -> "another app"
                }
                val what = name(e.type)
                val cls = e.className?.takeIf { who != "another app" }?.let { it.removePrefix(e.packageName) }.orEmpty()
                appendLine("    ${clock.format(Instant.ofEpochMilli(e.time))}  $who  $what${if (cls.isEmpty()) "" else "  $cls"}".trimEnd())
            }
        }
    }

    /**
     * [pkg]'s own events, and each other event while one of its activities was started: from its
     * resume to its stop (or pause, where stops aren't logged). Those show what covered it.
     */
    fun eventsAround(pkg: String, events: List<LogEvent>, stopsLogged: Boolean = true): List<LogEvent> {
        val started = HashSet<String?>()
        val ends = if (stopsLogged) STOPPED else PAUSED
        return events.filter { e ->
            val shown = e.packageName == pkg || started.isNotEmpty()
            when {
                e.type == SHUTDOWN || e.type == STARTUP -> started.clear()
                e.packageName != pkg -> Unit
                e.type == RESUMED -> started += e.className
                e.type == ends -> if (e.className == null) started.clear() else started.remove(e.className)
            }
            shown
        }
    }

    private fun name(type: Int): String = when (type) {
        RESUMED -> "resumed"
        PAUSED -> "paused"
        STOPPED -> "stopped"
        SCREEN_ON -> "screen on"
        SCREEN_OFF -> "screen off"
        KEYGUARD_SHOWN -> "lock screen shown"
        KEYGUARD_HIDDEN -> "lock screen hidden"
        SHUTDOWN -> "phone shut down"
        STARTUP -> "phone started"
        else -> "event $type"
    }

    fun duration(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / 1000
        return "%dh %02dm %02ds".format(Locale.ENGLISH, s / 3600, s % 3600 / 60, s % 60)
    }

    // The usage log's event types; the values are stable.
    const val RESUMED = 1
    const val PAUSED = 2
    const val SCREEN_ON = 15
    const val SCREEN_OFF = 16
    const val KEYGUARD_SHOWN = 17
    const val KEYGUARD_HIDDEN = 18
    const val STOPPED = 23
    const val SHUTDOWN = 26
    const val STARTUP = 27
}
