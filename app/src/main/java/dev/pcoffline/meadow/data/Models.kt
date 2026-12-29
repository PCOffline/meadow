package dev.pcoffline.meadow.data

import kotlinx.serialization.Serializable

/**
 * A committed limit for one app. A value of 0 means "no limit" for that period; a null
 * [schedule] means the app may be used at any hour. A day in [dayMinutes] has its own daily limit
 * instead of [dailyMinutes], and every one of [caps] applies on top: the app rests once any of
 * them is used up. [breaks] asks for a break after some use in a row (#215). [plant] is the plant
 * that the person chose: its place in each theme's five plants. A null [plant] is the plant
 * nearest in colour to the app's icon.
 */
@Serializable
data class AppLimit(
    val packageName: String,
    val appName: String,
    val dailyMinutes: Int,
    val weeklyMinutes: Int,
    val schedule: Schedule? = null,
    val dayMinutes: Map<Int, Int> = emptyMap(),
    val caps: List<TimeCap> = emptyList(),
    val plant: Int? = null,
    val breaks: Breaks? = null,
)

/** How many plants each theme grows. A limit's [AppLimit.plant] is a place in them. */
const val PLANTS_PER_THEME = 5

/**
 * Why an app rests (#254): today's time is used, this week's time is used, it is outside its
 * hours, a cap is used, or it is on a break. A request for more time and its grant name them.
 */
enum class RestReason(val wire: String) {
    DAY("day"),
    WEEK("week"),
    HOURS("hours"),
    CAP("cap"),
    BREAK("break");

    companion object {
        fun fromWire(value: Any?): RestReason? = entries.firstOrNull { it.wire == value }

        /** Stored reasons, in their order, without the ones this version doesn't know. */
        fun listFromWire(value: Any?): List<RestReason> = (value as? List<*>).orEmpty().mapNotNull(::fromWire).distinct()
    }
}

/**
 * Extra minutes a Bumblebee granted on [dayKey], at [atMillis] (0 when not known yet). They raise
 * only the limits in [reasons] (#254): today's, this week's, the time outside the hours, the
 * cap from [capFrom] to [capTo] (minutes of the day), or a break. A grant from before reasons has
 * none, and raises each limit. A grant for a time to come ([open]) raises none: it opens the app then.
 */
@Serializable
data class Grant(
    val id: String,
    val packageName: String,
    val minutes: Int,
    val dayKey: String,
    val atMillis: Long = 0L,
    val reasons: List<RestReason> = emptyList(),
    val capFrom: Int? = null,
    val capTo: Int? = null,
    val open: OpenTime? = null,
) {
    /** Whether this grant raises the limit that [reason] names. */
    fun covers(reason: RestReason): Boolean = open == null && (reasons.isEmpty() || reason in reasons)
}

/** How someone looks: an emoji on a soft coloured circle, or their photo. */
data class Avatar(val emoji: String, val color: String, val photoUrl: String?) {
    /**
     * [name] as it shows next to this picture: with a photo, the emoji follows it, so it still
     * shows. Without one, the emoji is the picture itself. A no-break space keeps the emoji on
     * the line of the name's last word.
     */
    fun nameWithEmoji(name: String): String = if (photoUrl != null) "$name\u00A0$emoji" else name

    companion object {
        val Default = Avatar("🌼", "leaf", null)
    }
}

/**
 * What someone shares with their Bumblebees, each part on its own. Nothing is shared until it's
 * chosen. Protections, strict mode, extra time and earlier days' screen time are never shared.
 */
data class Privacy(
    /** Which apps have limits, and what they are. */
    val shareLimits: Boolean = false,
    /** Today's total screen time. */
    val shareTime: Boolean = false,
    /** The apps used most today, and for how long. */
    val shareApps: Boolean = false,
    /** How the weeks compare, and how often limits were kept: see [Progress]. */
    val shareProgress: Boolean = false,
) {
    /** As stored on the account, under "privacy". */
    fun toFirestore(): Map<String, Boolean> =
        mapOf("shareLimits" to shareLimits, "shareTime" to shareTime, "shareApps" to shareApps, "shareProgress" to shareProgress)

    companion object {
        /** Reads the choices through [field] ("shareTime" and so on); one never made is the default. */
        fun read(field: (String) -> Boolean?): Privacy = Privacy(
            shareLimits = field("shareLimits") ?: false,
            shareTime = field("shareTime") ?: false,
            shareApps = field("shareApps") ?: false,
            shareProgress = field("shareProgress") ?: false,
        )
    }
}

/**
 * Owner-only: who looks after whom, settings and status that follow the person between phones.
 * Nobody else can read it.
 */
data class Account(
    val approverIds: List<String> = emptyList(),
    val approveeIds: List<String> = emptyList(),
    /** Bumblebees being removed, with when it takes effect. */
    val pendingRemovals: Map<String, Long> = emptyMap(),
    val friendCode: String = "",
    val strictMode: Boolean = false,
    val privacy: Privacy = Privacy(),
    val emergencyUntilMillis: Long = 0L,
    val emergencyPackage: String? = null,
    val emergencyUsesMillis: List<Long> = emptyList(),
    val theme: String? = null,
    val darkMode: String? = null,
    val acceptedTermsVersion: Int = 0,
)

/**
 * A person. Everyone in a circle sees only the name card ([displayName], [avatar], [bio]); the
 * rest is only known for your own profile, and empty or default for anyone else's.
 */
data class UserProfile(
    val uid: String,
    val displayName: String,
    val avatar: Avatar,
    val bio: String,
    val friendCode: String = "",
    val approverIds: List<String> = emptyList(),
    val approveeIds: List<String> = emptyList(),
    val pendingRemovals: Map<String, Long> = emptyMap(),
    val privacy: Privacy = Privacy(),
    val strictMode: Boolean = false,
    val emergencyUntilMillis: Long = 0L,
    val emergencyPackage: String? = null,
    val emergencyUsesMillis: List<Long> = emptyList(),
) {
    /** Emergency unlocks still available in the rolling 30-day window. */
    val emergenciesLeft: Int
        get() {
            val since = System.currentTimeMillis() - Emergency.WINDOW_MS
            return (Emergency.ALLOWANCE - emergencyUsesMillis.count { it > since }).coerceAtLeast(0)
        }
}

/** Limits lifted without approval until [untilMillis], for one app or (when null) all of them. */
@Serializable
data class Emergency(val untilMillis: Long, val packageName: String?) {
    fun isActive(now: Long = System.currentTimeMillis()) = untilMillis > now

    fun covers(pkg: String, now: Long = System.currentTimeMillis()) =
        isActive(now) && (packageName == null || packageName == pkg)

    companion object {
        /** Must match EMERGENCY_ALLOWANCE / EMERGENCY_WINDOW_MS in the backend. */
        const val ALLOWANCE = 3
        const val WINDOW_MS = 30L * 24 * 60 * 60_000
        val MINUTE_OPTIONS = listOf(15, 30, 60)
    }
}

enum class RequestType(val wire: String) {
    EXTRA_TIME("extra_time"),

    /** An app open in a time to come ([LimitRequest.open]). */
    OPEN_LATER("open_later"),
    CHANGE_LIMIT("change_limit"),
    REMOVE_LIMIT("remove_limit"),

    /** Only on old requests: strict mode now turns off without asking. */
    DISABLE_STRICT_MODE("disable_strict_mode");

    companion object {
        fun fromWire(value: String?) = entries.firstOrNull { it.wire == value } ?: EXTRA_TIME
    }
}

enum class RequestStatus(val wire: String) {
    PENDING("pending"), APPROVED("approved"), DENIED("denied"), CANCELLED("cancelled"), EXPIRED("expired");

    companion object {
        fun fromWire(value: String?) = entries.firstOrNull { it.wire == value } ?: PENDING

        /** Unanswered requests expire after this long; must match REQUEST_TTL_MS in requests.ts. */
        const val TTL_MS = 30 * 60_000L

        /**
         * A pending request past its time counts as expired, even before the backend settles it. One
         * for a time to come waits until that time starts, at [startsAtMillis].
         */
        fun effective(status: RequestStatus, createdAtMillis: Long, now: Long = System.currentTimeMillis(), startsAtMillis: Long? = null): RequestStatus {
            val expired = if (startsAtMillis != null) now >= startsAtMillis else createdAtMillis > 0L && now - createdAtMillis >= TTL_MS
            return if (status == PENDING && expired) EXPIRED else status
        }
    }
}

/**
 * A request, as its asker sees it ([approverIds] lists everyone asked) or as one Bumblebee sees
 * their own copy (no [approverIds]; [myDecision] is their own answer, and an answer from someone
 * else only shows as answered).
 */
data class LimitRequest(
    val id: String,
    val requesterId: String,
    val requesterName: String,
    val type: RequestType,
    val packageName: String?,
    val appName: String?,
    val minutes: Int,
    val dailyMinutes: Int,
    val weeklyMinutes: Int,
    val message: String,
    val status: RequestStatus,
    val approverIds: List<String>,
    val decidedByName: String?,
    val decisionNote: String?,
    val dayKey: String,
    val createdAtMillis: Long,
    val schedule: Schedule? = null,
    val dayMinutes: Map<Int, Int> = emptyMap(),
    val caps: List<TimeCap> = emptyList(),
    val requesterFlower: String = "🌼",
    /** "yes" or "no" when this Bumblebee answered it themselves. */
    val myDecision: String? = null,
    val grantedMinutes: Int = 0,
    val decidedAtMillis: Long = 0L,
    /** Minutes spent on the app that day when asking, and minutes the day allowed in all. */
    val usedMinutes: Int? = null,
    val allowedMinutes: Int? = null,
    /** For a change: the limit as it was when asked. Null for other requests and older changes. */
    val previous: AppLimit? = null,
    /** For a change: the breaks asked for. A time to come has its own, in [open]. */
    val breaks: Breaks? = null,
    /** For extra time (#254): why the app rests, the reason that ends last first. Empty on older requests. */
    val reasons: List<RestReason> = emptyList(),
    /** For extra time in a cap: the cap's hours, in minutes of the day. */
    val capFrom: Int? = null,
    val capTo: Int? = null,
    /** For a time to come: when the app opens, and when that is for the backend (epoch millis). */
    val open: OpenTime? = null,
    val startsAtMillis: Long? = null,
) {
    /** For a change: the limit asked for. */
    val proposed: AppLimit
        get() = AppLimit(packageName.orEmpty(), appName.orEmpty(), dailyMinutes, weeklyMinutes, schedule, dayMinutes, caps, breaks = breaks)
}

enum class InviteStatus { PENDING, ACCEPTED, DECLINED, CANCELLED }

/** An invitation from [fromUid] asking [toUid] to become their Bumblebee. */
data class Invite(
    val id: String,
    val fromUid: String,
    val fromName: String,
    val fromFlower: String,
    val toUid: String,
    val toName: String,
    val status: InviteStatus,
    val createdAtMillis: Long,
    /** The sender offers to be the Bumblebee, rather than asking the receiver to be theirs. */
    val offer: Boolean = false,
)

/** A one-time link that makes whoever accepts it the creator's Bumblebee. */
data class InviteLink(val token: String, val url: String, val expiresAtMillis: Long)

enum class InviteLinkStatus { OK, EXPIRED, USED, OWN, ALREADY }

data class InviteLinkPreview(val ownerName: String, val ownerFlower: String, val status: InviteLinkStatus)

data class Chat(
    val id: String,
    val participants: List<String>,
    val names: Map<String, String>,
    val avatars: Map<String, Avatar>,
    val lastMessageAtMillis: Long,
    val lastSenderId: String?,
    val lastReadMillis: Map<String, Long>,
    /** The two parted ways: the chat is read-only and no longer carries their names or pictures. */
    val closed: Boolean = false,
    /** Each person's public chat key (#256), once their app has one. */
    val keys: Map<String, String> = emptyMap(),
) {
    /** Both people have a key, so new words are end-to-end encrypted. */
    val encrypted: Boolean get() = participants.size == 2 && participants.all { ChatSeal.publicKey(keys[it]) != null }

    fun otherId(me: String) = participants.firstOrNull { it != me } ?: me
    fun otherName(me: String) = names[otherId(me)] ?: "Friend"
    fun otherAvatar(me: String) = avatars[otherId(me)] ?: Avatar.Default
    fun isUnread(me: String) = lastSenderId != null && lastSenderId != me &&
        lastMessageAtMillis > (lastReadMillis[me] ?: 0L)
}

enum class MessageKind { TEXT, IMAGE, REQUEST, SYSTEM, LIMIT }

/**
 * What a limit card in a chat is: the sender's own limit, one they wrote for the other person, or
 * one of their limit presets (#255).
 */
enum class LimitCardMode(val wire: String) {
    SHARED("shared"),
    SUGGESTED("suggested"),
    PRESET("preset");

    companion object {
        fun fromWire(wire: String?): LimitCardMode? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * A photo or GIF sent in a chat: where it is in Storage, and its size to lay it out before it
 * loads. [key] (Base64) opens an end-to-end encrypted one (#256); null for one sent in plain.
 */
data class ChatPicture(val path: String, val width: Int, val height: Int, val gif: Boolean, val key: String? = null)

data class ChatMessage(
    val id: String,
    val senderId: String,
    val text: String,
    val kind: MessageKind,
    val requestId: String?,
    val createdAtMillis: Long,
    val pending: Boolean,
    /** Set for [MessageKind.IMAGE]. */
    val picture: ChatPicture? = null,
    /** Set for [MessageKind.LIMIT]: the limit on the card, and its kind. */
    val limit: AppLimit? = null,
    val limitMode: LimitCardMode? = null,
    /** Set for a [LimitCardMode.PRESET] card: the preset's name. Its [limit] names no app. */
    val presetName: String? = null,
    /**
     * Set for end-to-end encrypted words, or a picture's key (#256), as stored. [text], or the
     * picture's key, is empty until opened.
     */
    val sealed: SealedText? = null,
    /** True for encrypted words that this phone can't open: they were sealed to a key it doesn't have. */
    val unreadable: Boolean = false,
)

/**
 * A limit with a name, to start a new limit from (#255). Its [limit] names no app and has no
 * plant: a copy takes those from the limit that it goes into. Stored on the account.
 */
data class LimitPreset(val id: String, val name: String, val limit: AppLimit) {
    companion object {
        /** The most presets an account keeps: the security rules allow places p0 to p19. */
        const val MAX = 20

        /** The longest name, as the security rules allow. */
        const val NAME_MAX = 30
    }
}

/** Today's usage of a person, as uploaded for their Bumblebees. */
data class SharedUsage(
    val dayKey: String,
    val totalMinutes: Int,
    val apps: List<SharedAppUsage>,
)

data class SharedAppUsage(
    val packageName: String,
    val appName: String,
    val minutes: Int,
)

/** Emoji people can pick as their avatar. Must match FLOWERS in the backend's schemas.ts. */
val FlowerAvatars = listOf(
    "🌼", "🌸", "🌻", "🌷", "🌹", "🪻", "🌺", "🪷", "🍀", "🌿", "🍄", "🌵",
    "🐝", "🐞", "🦋", "🐌", "🐛", "🐸", "🐰", "🦔", "🐿️", "🦊", "🐱", "🐻", "🐼", "🐢", "🐥", "🦉",
)
