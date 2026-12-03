package dev.pcoffline.meadow.data

import dev.pcoffline.meadow.usage.IconColour
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDate

/** An offline emergency unlock that still has to be reported to the backend. */
@Serializable
data class PendingEmergency(
    val minutes: Int,
    val reason: String,
    val packageName: String?,
    val appName: String?,
    val startedAt: Long,
    val endedAt: Long? = null,
    /** The account that took it; null if taken signed out, then it's reported by whoever signs in. */
    val ownerUid: String? = null,
) {
    /** Lets the backend recognise a retried report of the same unlock. */
    val reportId: String get() = "offline-$startedAt"
}

/**
 * On-device copy of everything enforcement needs. Enforcement only ever reads from here,
 * so limits keep working offline, signed out, or while the backend is unreachable.
 * The copy is refreshed from Firestore by [SyncManager].
 *
 * SharedPreferences (rather than DataStore) on purpose: enforcement must have the limits
 * synchronously the moment the process starts, before any coroutine has run.
 */
class LocalStore(context: Context) {
    private val prefs = context.getSharedPreferences("meadow_store", Context.MODE_PRIVATE)

    private val _limits = MutableStateFlow(read<List<AppLimit>>(KEY_LIMITS) ?: emptyList())
    val limits: StateFlow<List<AppLimit>> = _limits.asStateFlow()

    private val _grants = MutableStateFlow(read<List<Grant>>(KEY_GRANTS) ?: emptyList())
    val grants: StateFlow<List<Grant>> = _grants.asStateFlow()

    private val _strictMode = MutableStateFlow(prefs.getBoolean(KEY_STRICT, false))
    val strictMode: StateFlow<Boolean> = _strictMode.asStateFlow()

    private val _approverCount = MutableStateFlow(prefs.getInt(KEY_APPROVERS, 0))
    val approverCount: StateFlow<Int> = _approverCount.asStateFlow()

    private val _emergency = MutableStateFlow(read<Emergency>(KEY_EMERGENCY))
    val emergency: StateFlow<Emergency?> = _emergency.asStateFlow()

    private val _iconColours = MutableStateFlow(read<Map<String, IconColour>>(KEY_ICON_COLOURS) ?: emptyMap())

    /**
     * The colour of each app's icon, as last read: a plant chosen by it shows at once, before the
     * icon is read again.
     */
    val iconColours: StateFlow<Map<String, IconColour>> = _iconColours.asStateFlow()

    fun setIconColour(packageName: String, colour: IconColour) {
        val next = _iconColours.value + (packageName to colour)
        write(KEY_ICON_COLOURS, next)
        _iconColours.value = next
    }

    private val _theme = MutableStateFlow(prefs.getString(KEY_THEME, null))
    val theme: StateFlow<String?> = _theme.asStateFlow()

    private val _darkMode = MutableStateFlow(prefs.getString(KEY_DARK_MODE, null))
    val darkMode: StateFlow<String?> = _darkMode.asStateFlow()

    fun setAppearance(theme: String?, darkMode: String?) {
        prefs.edit {
            putString(KEY_THEME, theme)
            putString(KEY_DARK_MODE, darkMode)
        }
        _theme.value = theme
        _darkMode.value = darkMode
    }

    private val _autoUpdate = MutableStateFlow(prefs.getBoolean(KEY_AUTO_UPDATE, true))

    /** Whether Meadow checks GitHub for new versions on its own. */
    val autoUpdate: StateFlow<Boolean> = _autoUpdate.asStateFlow()

    fun setAutoUpdate(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_UPDATE, enabled) }
        _autoUpdate.value = enabled
    }

    private val _updateEvery = MutableStateFlow(prefs.getInt(KEY_UPDATE_EVERY, UPDATE_EVERY_DEFAULT_MINUTES))

    /** How often Meadow checks for new versions on its own, in minutes. */
    val updateEveryMinutes: StateFlow<Int> = _updateEvery.asStateFlow()

    fun setUpdateEvery(minutes: Int) {
        prefs.edit { putInt(KEY_UPDATE_EVERY, minutes) }
        _updateEvery.value = minutes
    }

    private val _updateOnMobile = MutableStateFlow(prefs.getBoolean(KEY_UPDATE_ON_MOBILE, false))

    /** Whether Meadow's own checks for new versions may use mobile data. Wi-Fi only unless turned on. */
    val updateOnMobile: StateFlow<Boolean> = _updateOnMobile.asStateFlow()

    fun setUpdateOnMobile(on: Boolean) {
        prefs.edit { putBoolean(KEY_UPDATE_ON_MOBILE, on) }
        _updateOnMobile.value = on
    }

    private val _weatherOn = MutableStateFlow(prefs.getBoolean(KEY_WEATHER_ON, false))

    /** Whether the sky shows the weather, from the phone's rough location. Off unless turned on. */
    val weatherOn: StateFlow<Boolean> = _weatherOn.asStateFlow()

    private val _weather = MutableStateFlow(read<WeatherReading>(KEY_WEATHER))

    /** The last weather read. Where it was read for is never kept. */
    val weather: StateFlow<WeatherReading?> = _weather.asStateFlow()

    fun setWeatherOn(on: Boolean) {
        prefs.edit { putBoolean(KEY_WEATHER_ON, on) }
        _weatherOn.value = on
        if (!on) setWeather(null)
    }

    fun setWeather(reading: WeatherReading?) {
        write(KEY_WEATHER, reading)
        _weather.value = reading
    }

    private val _weekRule = MutableStateFlow(
        WeekRule(
            first = DayOfWeek.of(prefs.getInt(KEY_WEEK_FIRST, DayOfWeek.MONDAY.value)),
            previous = DayOfWeek.of(prefs.getInt(KEY_WEEK_PREVIOUS, prefs.getInt(KEY_WEEK_FIRST, DayOfWeek.MONDAY.value))),
            limitsFrom = prefs.getString(KEY_WEEK_LIMITS_FROM, null)?.let(Days::parse),
        ),
    )

    /** The day weeks start on, for Growth and weekly limits. */
    val weekRule: StateFlow<WeekRule> = _weekRule.asStateFlow()

    /** Whether the first day of the week was ever set here; until it is, weeks start on Monday. */
    val weekStartSet: Boolean get() = prefs.contains(KEY_WEEK_FIRST)

    /** Weeks start on [day], unless a first day was already set here. For first runs. */
    fun adoptWeekStart(day: DayOfWeek) {
        if (!weekStartSet) setWeekStart(day)
    }

    /**
     * Weeks start on [day] from [today] on. With no weekly limit there's nothing to keep, so at
     * once; otherwise this week's limits keep the start they began with ([WeekRule.changedTo]).
     */
    fun setWeekStart(day: DayOfWeek, today: LocalDate = Days.today()) {
        val weekly = _limits.value.any { it.weeklyMinutes > 0 }
        val rule = if (weekly) _weekRule.value.changedTo(day, today) else WeekRule(day)
        prefs.edit {
            putInt(KEY_WEEK_FIRST, rule.first.value)
            putInt(KEY_WEEK_PREVIOUS, rule.previous.value)
            putString(KEY_WEEK_LIMITS_FROM, rule.limitsFrom?.let(Days::key))
        }
        _weekRule.value = rule
    }

    private val _privacy = MutableStateFlow(
        Privacy.read { name -> if (prefs.contains(name)) prefs.getBoolean(name, true) else null },
    )

    /** Mirrors the profile's privacy choices so background work can respect them offline. */
    val privacy: StateFlow<Privacy> = _privacy.asStateFlow()

    fun setPrivacy(privacy: Privacy) {
        prefs.edit { privacy.toFirestore().forEach { (name, on) -> putBoolean(name, on) } }
        _privacy.value = privacy
    }

    private val _sharingChosen = MutableStateFlow(prefs.getBoolean(KEY_SHARING_CHOSEN, false))

    /** Whether what to share was looked at and settled during setup, so the step can fold away. */
    val sharingChosen: StateFlow<Boolean> = _sharingChosen.asStateFlow()

    fun setSharingChosen() {
        prefs.edit { putBoolean(KEY_SHARING_CHOSEN, true) }
        _sharingChosen.value = true
    }

    private val _weekGuideSeen = MutableStateFlow(prefs.getBoolean(KEY_WEEK_GUIDE_SEEN, false))

    /** Whether the guide to the week card was shown on this phone, so it shows by itself only once. */
    val weekGuideSeen: StateFlow<Boolean> = _weekGuideSeen.asStateFlow()

    fun setWeekGuideSeen() {
        prefs.edit { putBoolean(KEY_WEEK_GUIDE_SEEN, true) }
        _weekGuideSeen.value = true
    }

    /** How far a drag on [packageName]'s week moves, in minutes, as last chosen on this phone; null until chosen. */
    fun dragStep(packageName: String): Int? = prefs.getInt(KEY_DRAG_STEP + packageName, 0).takeIf { it > 0 }

    fun setDragStep(packageName: String, minutes: Int) {
        prefs.edit { putInt(KEY_DRAG_STEP + packageName, minutes) }
    }

    /** The address a sign-in link was last sent to from this phone, to finish signing in with it. */
    var pendingLinkEmail: String?
        get() = prefs.getString(KEY_LINK_EMAIL, null)
        set(value) = prefs.edit { putString(KEY_LINK_EMAIL, value) }

    /** The last release version a notification was shown for, so each one is offered once. */
    var notifiedUpdate: String?
        get() = prefs.getString(KEY_NOTIFIED_UPDATE, null)
        set(value) = prefs.edit { putString(KEY_NOTIFIED_UPDATE, value) }

    /** The version whose update pop-up was dismissed: it doesn't show for that version again. */
    var dismissedUpdate: String?
        get() = prefs.getString(KEY_DISMISSED_UPDATE, null)
        set(value) = prefs.edit { putString(KEY_DISMISSED_UPDATE, value) }

    /** When the update pop-up last showed, in epoch milliseconds (0 = never). */
    var updatePromptShownAt: Long
        get() = prefs.getLong(KEY_UPDATE_PROMPT_SHOWN, 0)
        set(value) = prefs.edit { putLong(KEY_UPDATE_PROMPT_SHOWN, value) }

    /** When Meadow last asked GitHub for a release on its own, in epoch milliseconds (0 = never). */
    var updateCheckedAt: Long
        get() = prefs.getLong(KEY_UPDATE_CHECKED, 0)
        set(value) = prefs.edit { putLong(KEY_UPDATE_CHECKED, value) }

    private val _acceptedTerms = MutableStateFlow(prefs.getInt(KEY_TERMS, 0))

    /** The version of the terms and privacy notice accepted on this account (0 = none yet). */
    val acceptedTerms: StateFlow<Int> = _acceptedTerms.asStateFlow()

    var acceptedTermsVersion: Int
        get() = _acceptedTerms.value
        set(value) {
            prefs.edit { putInt(KEY_TERMS, value) }
            _acceptedTerms.value = value
        }

    /**
     * Forgets what belonged to the previous account when a different one signs in. Limits stay
     * until the new account's arrive, so signing in elsewhere is never a way around them.
     */
    fun switchAccount(uid: String) {
        val previous = ownerUid
        ownerUid = uid
        if (previous == null || previous == uid) return
        setGrants(emptyList())
        acceptedTermsVersion = 0
        lastReportedProtection = null
        warnedKeys = emptySet()
        lastAskedBees = emptySet()
        prefs.edit { remove(KEY_SHARING_CHOSEN) }
        _sharingChosen.value = false
        pendingEmergency?.let { if (it.ownerUid != null && it.ownerUid != uid) pendingEmergency = null }
    }

    /** Wipes everything this phone holds, after the account is deleted. */
    fun clearAll() {
        prefs.edit { clear() }
        _limits.value = emptyList()
        _grants.value = emptyList()
        _strictMode.value = false
        _approverCount.value = 0
        _emergency.value = null
        _pendingInvite.value = null
        _privacy.value = Privacy()
        _sharingChosen.value = false
        _weekGuideSeen.value = false
        _theme.value = null
        _darkMode.value = null
        _iconColours.value = emptyMap()
        _autoUpdate.value = true
        _updateEvery.value = UPDATE_EVERY_DEFAULT_MINUTES
        _updateOnMobile.value = false
        _weatherOn.value = false
        _weather.value = null
        _weekRule.value = WeekRule()
        _acceptedTerms.value = 0
    }

    private val _pendingInvite = MutableStateFlow(prefs.getString(KEY_PENDING_INVITE, null))

    /** An invite link opened before (or while) setting up; offered once a profile exists. */
    val pendingInvite: StateFlow<String?> = _pendingInvite.asStateFlow()

    fun setPendingInvite(token: String?) {
        prefs.edit { putString(KEY_PENDING_INVITE, token) }
        _pendingInvite.value = token
    }

    var ownerUid: String?
        get() = prefs.getString(KEY_OWNER, null)
        set(value) = prefs.edit { putString(KEY_OWNER, value) }

    /** The protections last seen switched on, to notice one being switched off. */
    var lastReportedProtection: String?
        get() = prefs.getString(KEY_PROTECTION, null)
        set(value) = prefs.edit { putString(KEY_PROTECTION, value) }

    /** When this phone last told the backend it's alive. */
    var lastHeartbeatMillis: Long
        get() = prefs.getLong(KEY_HEARTBEAT, 0L)
        set(value) = prefs.edit { putLong(KEY_HEARTBEAT, value) }

    /** The Bumblebees last asked for something, picked first next time. */
    var lastAskedBees: Set<String>
        get() = prefs.getStringSet(KEY_LAST_ASKED, emptySet()) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_LAST_ASKED, value) }

    var warnedKeys: Set<String>
        get() = prefs.getStringSet(KEY_WARNED, emptySet()) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_WARNED, value) }

    /** When the last offline emergency unlock was taken; offline ones are limited to one per 30 days. */
    var lastOfflineEmergencyMillis: Long
        get() = prefs.getLong(KEY_OFFLINE_EMERGENCY, 0L)
        set(value) = prefs.edit { putLong(KEY_OFFLINE_EMERGENCY, value) }

    var pendingEmergency: PendingEmergency?
        get() = read(KEY_PENDING_EMERGENCY)
        set(value) = write(KEY_PENDING_EMERGENCY, value)

    fun setLimits(limits: List<AppLimit>) {
        write(KEY_LIMITS, limits)
        _limits.value = limits
    }

    fun setGrants(grants: List<Grant>) {
        write(KEY_GRANTS, grants)
        _grants.value = grants
    }

    fun setStrictMode(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_STRICT, enabled) }
        _strictMode.value = enabled
    }

    fun setApproverCount(count: Int) {
        prefs.edit { putInt(KEY_APPROVERS, count) }
        _approverCount.value = count
    }

    fun setEmergency(emergency: Emergency?) {
        write(KEY_EMERGENCY, emergency)
        _emergency.value = emergency
    }

    private inline fun <reified T> read(key: String): T? =
        prefs.getString(key, null)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private inline fun <reified T> write(key: String, value: T?) {
        prefs.edit {
            if (value == null) remove(key) else putString(key, json.encodeToString(value))
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }

        const val KEY_LIMITS = "limits_v2"
        const val KEY_GRANTS = "grants_v2"
        const val KEY_STRICT = "strict_mode"
        const val KEY_APPROVERS = "approver_count"
        const val KEY_OWNER = "owner_uid"
        const val KEY_PROTECTION = "last_protection"
        const val KEY_WARNED = "warned_keys"
        const val KEY_LAST_ASKED = "last_asked_bees"
        const val KEY_HEARTBEAT = "last_heartbeat"
        const val KEY_EMERGENCY = "emergency"
        const val KEY_OFFLINE_EMERGENCY = "offline_emergency_at"
        const val KEY_PENDING_EMERGENCY = "pending_emergency_v2"
        const val KEY_PENDING_INVITE = "pending_invite"
        const val KEY_THEME = "theme"
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_AUTO_UPDATE = "auto_update"
        const val KEY_UPDATE_EVERY = "update_every_minutes"
        const val KEY_UPDATE_ON_MOBILE = "update_on_mobile"

        /** The checks for new versions come every 12 hours unless the person chooses otherwise. */
        const val UPDATE_EVERY_DEFAULT_MINUTES = 12 * 60
        const val KEY_WEATHER_ON = "weather_on"
        const val KEY_WEATHER = "weather"
        const val KEY_ICON_COLOURS = "icon_colours"
        const val KEY_WEEK_FIRST = "week_first"
        const val KEY_WEEK_PREVIOUS = "week_previous"
        const val KEY_WEEK_LIMITS_FROM = "week_limits_from"
        /** Before privacy was split into parts; the parts are kept under their own names. */
        const val KEY_TERMS = "accepted_terms_version"
        const val KEY_NOTIFIED_UPDATE = "notified_update"
        const val KEY_DISMISSED_UPDATE = "dismissed_update"
        const val KEY_UPDATE_PROMPT_SHOWN = "update_prompt_shown_at"
        const val KEY_UPDATE_CHECKED = "update_checked_at"
        const val KEY_LINK_EMAIL = "link_email"
        const val KEY_SHARING_CHOSEN = "sharing_chosen"
        const val KEY_WEEK_GUIDE_SEEN = "week_guide_seen"
        const val KEY_DRAG_STEP = "drag_step_"
    }
}
