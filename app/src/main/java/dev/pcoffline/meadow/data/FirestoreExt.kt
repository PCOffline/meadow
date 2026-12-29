package dev.pcoffline.meadow.data

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "MeadowFirestore"

/**
 * Live query results, in order ([liveSnapshots]). A failed listener is logged and listens again
 * ([relisten]). With [metadataChanges] INCLUDE it also hears the server confirm what the cache
 * already showed.
 */
fun Query.observe(metadataChanges: MetadataChanges = MetadataChanges.EXCLUDE): Flow<QuerySnapshot> =
    liveSnapshots(metadataChanges).relisten("Query listener")

fun DocumentReference.observe(): Flow<DocumentSnapshot> = liveSnapshots().relisten("Document listener")

/**
 * Each snapshot of this document, in the order that Firestore makes them. Use it in place of the
 * SDK's `snapshots()`: that hands each snapshot to a pool of threads, so two that come close
 * together can arrive the wrong way round. A listener then keeps the older one, for example a
 * profile that is missing after it was made.
 *
 * Code that waits for `isFromCache` to turn false needs [metadataChanges] INCLUDE. Without it,
 * Firestore sends nothing when the server only confirms what the cache already showed.
 */
fun DocumentReference.liveSnapshots(metadataChanges: MetadataChanges = MetadataChanges.EXCLUDE): Flow<DocumentSnapshot> =
    callbackFlow {
        val registration = addSnapshotListener(IN_ORDER, metadataChanges) { snapshot, error ->
            if (error != null) cancel("Document listener failed", error) else if (snapshot != null) trySend(snapshot)
        }
        awaitClose { registration.remove() }
    }.buffer(Channel.UNLIMITED)

/** Each snapshot of this query, in the order that Firestore makes them (see [DocumentReference.liveSnapshots]). */
fun Query.liveSnapshots(metadataChanges: MetadataChanges = MetadataChanges.EXCLUDE): Flow<QuerySnapshot> =
    callbackFlow {
        val registration = addSnapshotListener(IN_ORDER, metadataChanges) { snapshot, error ->
            if (error != null) cancel("Query listener failed", error) else if (snapshot != null) trySend(snapshot)
        }
        awaitClose { registration.remove() }
    }.buffer(Channel.UNLIMITED)

/**
 * Runs each listener call on Firestore's own thread, one after the other. The calls only put the
 * snapshot in the flow's channel, which has no limit, so they never wait.
 */
private val IN_ORDER = java.util.concurrent.Executor { it.run() }

/**
 * Listens again whenever this listener fails, so one dropped by the server (offline for too long,
 * refused by the rules for a moment, signed out mid-way) doesn't stay dead for as long as the
 * process lives. Each failure is logged under [label], then [onFailure] runs before the pause.
 */
fun <T> Flow<T>.relisten(label: String, onFailure: suspend (Throwable) -> Unit = {}): Flow<T> =
    retryWithBackoff { e, waitMs ->
        Log.w(TAG, "$label failed; listening again in ${waitMs / 1_000} s", e)
        onFailure(e)
    }

/**
 * Starts this flow again after every failure, pausing [backoffMs] first: 1 s, then 2 s, 4 s and so
 * on, never more than a minute, so a listener that can't recover (signed out, no longer allowed)
 * asks once a minute instead of spinning. The count is kept for as long as the flow is collected.
 * The SDK's flows end with a [kotlinx.coroutines.CancellationException] wrapping the error; that is
 * retried too, while cancelling the collector still stops it. Failures thrown by the collector
 * itself are not caught: put work that should be retried in an `onEach` before this.
 */
fun <T> Flow<T>.retryWithBackoff(onFailure: suspend (cause: Throwable, waitMs: Long) -> Unit = { _, _ -> }): Flow<T> =
    retryWhen { cause, attempt ->
        val waitMs = backoffMs(attempt)
        onFailure(cause, waitMs)
        delay(waitMs)
        true
    }

/**
 * Holds back what [fromCache] says came from this phone's cache while [online], for up to
 * [waitMs], so a screen opened after a change made elsewhere (a Bumblebee answering) doesn't act
 * on the old copy first. The server's copy, arriving meanwhile, replaces it; offline, or with a
 * server slow to answer, the cached copy is what there is. Listen with metadata changes, or a
 * server that only confirms the cache is never heard and the wait always runs out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> Flow<T>.preferServer(
    fromCache: (T) -> Boolean,
    online: () -> Boolean = { Connectivity.online.value },
    waitMs: Long = SERVER_WAIT_MS,
): Flow<T> = transformLatest {
    if (fromCache(it) && online()) delay(waitMs)
    emit(it)
}

const val SERVER_WAIT_MS = 2_000L

/** The pause before listening again after failure number [attempt] (counted from 0). */
fun backoffMs(attempt: Long): Long = minOf(MAX_BACKOFF_MS, 1_000L shl attempt.coerceIn(0L, 6L).toInt())

const val MAX_BACKOFF_MS = 60_000L

/**
 * Waits for the server to confirm a write, but not forever. Offline, the write's task only
 * completes once back online; Firestore has already applied it locally and keeps it queued, so
 * there's nothing to wait for. A write the server rejects still throws.
 */
suspend fun <T> Task<T>.awaitWrite(timeoutMs: Long = WRITE_TIMEOUT_MS) {
    if (!Connectivity.online.value) return
    withTimeoutOrNull(timeoutMs) { await() }
}

const val WRITE_TIMEOUT_MS = 8_000L

fun DocumentSnapshot.millis(field: String): Long =
    getTimestamp(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L

fun DocumentSnapshot.stringList(field: String): List<String> =
    (get(field) as? List<*>)?.filterIsInstance<String>() ?: emptyList()

fun DocumentSnapshot.int(field: String): Int = (getLong(field) ?: 0L).toInt()

fun DocumentSnapshot.stringMap(field: String): Map<String, String> =
    (get(field) as? Map<*, *>)?.entries
        ?.mapNotNull { (k, v) -> if (k is String && v is String) k to v else null }
        ?.toMap() ?: emptyMap()

/** The times in a map. One that the server hasn't set yet reads as this phone's estimate, as in [millis]. */
fun DocumentSnapshot.timestampMap(field: String): Map<String, Long> =
    (get(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) as? Map<*, *>)?.entries
        ?.mapNotNull { (k, v) -> if (k is String && v is Timestamp) k to v.toDate().time else null }
        ?.toMap() ?: emptyMap()

fun DocumentSnapshot.toAvatar() = Avatar(
    emoji = getString("flower") ?: Avatar.Default.emoji,
    color = getString("avatarColor") ?: Avatar.Default.color,
    photoUrl = getString("photoUrl"),
)

/**
 * Someone's name card. Pass [account] (your own account doc) for your own profile: private
 * settings and status live there. Profiles not yet migrated still carry them, so fall back.
 */
fun DocumentSnapshot.toProfile(account: DocumentSnapshot? = null): UserProfile {
    val acc = account?.takeIf { it.exists() }?.toAccount()
    val own = account != null
    fun <T> pick(field: String, read: DocumentSnapshot.(String) -> T?): T? =
        account?.takeIf { it.exists() && it.contains(field) }?.read(field) ?: if (own) read(field) else null
    return UserProfile(
        uid = id,
        displayName = getString("displayName") ?: "Friend",
        avatar = toAvatar(),
        bio = getString("bio").orEmpty(),
        friendCode = pick("friendCode") { getString(it) }.orEmpty(),
        approverIds = acc?.approverIds.orEmpty(),
        approveeIds = acc?.approveeIds.orEmpty(),
        pendingRemovals = acc?.pendingRemovals.orEmpty(),
        privacy = Privacy.read { name -> pick("privacy") { getBoolean("privacy.$name") } },
        strictMode = pick("strictMode") { getBoolean(it) } ?: false,
        emergencyUntilMillis = pick("emergencyUntil") { getTimestamp(it)?.toDate()?.time } ?: 0L,
        emergencyPackage = pick("emergencyPackage") { getString(it) },
        emergencyUsesMillis = pick("emergencyUses") { timestampList(it) }.orEmpty(),
    )
}

fun DocumentSnapshot.timestampList(field: String): List<Long> =
    (get(field) as? List<*>)?.filterIsInstance<Timestamp>()?.map { it.toDate().time } ?: emptyList()

fun DocumentSnapshot.toAccount() = Account(
    approverIds = stringList("approverIds"),
    approveeIds = stringList("approveeIds"),
    pendingRemovals = timestampMap("pendingRemovals"),
    friendCode = getString("friendCode").orEmpty(),
    strictMode = getBoolean("strictMode") ?: false,
    privacy = Privacy.read { getBoolean("privacy.$it") },
    emergencyUntilMillis = getTimestamp("emergencyUntil")?.toDate()?.time ?: 0L,
    emergencyPackage = getString("emergencyPackage"),
    emergencyUsesMillis = timestampList("emergencyUses"),
    theme = getString("theme"),
    darkMode = getString("darkMode"),
    acceptedTermsVersion = (getLong("acceptedTerms.version") ?: 0L).toInt(),
)

fun DocumentSnapshot.toLimit() = AppLimit(
    packageName = getString("packageName") ?: id,
    appName = getString("appName") ?: id,
    dailyMinutes = int("dailyMinutes"),
    weeklyMinutes = int("weeklyMinutes"),
    schedule = Schedule.fromFirestore(get("schedule")),
    dayMinutes = DayMinutes.fromFirestore(get("dayMinutes")),
    caps = TimeCap.listFromFirestore(get("caps")),
    plant = getLong("plant")?.toInt()?.takeIf { it in 0 until PLANTS_PER_THEME },
    breaks = Breaks.fromFirestore(get("breakAfterMinutes"), get("breakMinutes")),
)

fun DocumentSnapshot.toGrant() = Grant(
    id = id,
    packageName = getString("packageName") ?: "",
    minutes = int("minutes"),
    dayKey = getString("dayKey") ?: "",
    atMillis = millis("createdAt"),
    reasons = RestReason.listFromWire(get("reasons")),
    capFrom = getLong("capFrom")?.toInt(),
    capTo = getLong("capTo")?.toInt(),
    open = openTime(minutes = "openMinutes"),
)

/** A time to come, which lasts what the field [minutes] says, or null when the document has none. */
private fun DocumentSnapshot.openTime(minutes: String): OpenTime? = OpenTime.fromFirestore(
    getString("openDay"), getLong("openFrom")?.toInt(), getLong(minutes)?.toInt(), getLong("totalMinutes")?.toInt(),
    Breaks.fromFirestore(get("breakAfterMinutes"), get("breakMinutes")),
)

/** A request doc (as its asker) or an inbox copy (as one Bumblebee), keyed by the request's id. */
fun DocumentSnapshot.toRequest() = LimitRequest(
    id = getString("requestId") ?: id,
    requesterId = getString("requesterId") ?: "",
    requesterName = getString("requesterName") ?: "Friend",
    type = RequestType.fromWire(getString("type")),
    packageName = getString("packageName"),
    appName = getString("appName"),
    minutes = int("minutes"),
    dailyMinutes = int("dailyMinutes"),
    weeklyMinutes = int("weeklyMinutes"),
    message = getString("message") ?: "",
    status = RequestStatus.effective(RequestStatus.fromWire(getString("status")), millis("createdAt"), startsAtMillis = getLong("startsAt")),
    approverIds = stringList("approverIds"),
    decidedByName = getString("decidedByName"),
    decisionNote = getString("decisionNote"),
    dayKey = getString("dayKey") ?: "",
    createdAtMillis = millis("createdAt"),
    schedule = Schedule.fromFirestore(get("schedule")),
    dayMinutes = DayMinutes.fromFirestore(get("dayMinutes")),
    caps = TimeCap.listFromFirestore(get("caps")),
    requesterFlower = getString("requesterFlower") ?: "🌼",
    myDecision = getString("myDecision"),
    grantedMinutes = int("grantedMinutes"),
    decidedAtMillis = millis("decidedAt"),
    usedMinutes = getLong("usedMinutes")?.toInt(),
    allowedMinutes = getLong("allowedMinutes")?.toInt(),
    previous = getString("packageName")?.let { pkg -> limitShapeOrNull(get("previous"), pkg, getString("appName") ?: pkg) },
    breaks = Breaks.fromFirestore(get("breakAfterMinutes"), get("breakMinutes")),
    reasons = RestReason.listFromWire(get("reasons")),
    capFrom = getLong("capFrom")?.toInt(),
    capTo = getLong("capTo")?.toInt(),
    open = openTime(minutes = "minutes"),
    startsAtMillis = getLong("startsAt"),
)

fun DocumentSnapshot.toInvite() = Invite(
    id = id,
    fromUid = getString("fromUid") ?: "",
    fromName = getString("fromName") ?: "Friend",
    fromFlower = getString("fromFlower") ?: "🌼",
    toUid = getString("toUid") ?: "",
    toName = getString("toName") ?: "Friend",
    status = when (getString("status")) {
        "accepted" -> InviteStatus.ACCEPTED
        "declined" -> InviteStatus.DECLINED
        "cancelled" -> InviteStatus.CANCELLED
        else -> InviteStatus.PENDING
    },
    createdAtMillis = millis("createdAt"),
    offer = getBoolean("offer") == true,
)

fun DocumentSnapshot.toChat() = Chat(
    id = id,
    participants = stringList("participants"),
    names = stringMap("names"),
    avatars = (get("avatars") as? Map<*, *>)?.entries?.mapNotNull { (k, v) ->
        val m = v as? Map<*, *> ?: return@mapNotNull null
        (k as? String ?: return@mapNotNull null) to Avatar(
            emoji = m["flower"] as? String ?: Avatar.Default.emoji,
            color = m["color"] as? String ?: Avatar.Default.color,
            photoUrl = m["photo"] as? String,
        )
    }?.toMap() ?: emptyMap(),
    lastMessageAtMillis = millis("lastMessageAt"),
    lastSenderId = getString("lastSenderId"),
    lastReadMillis = timestampMap("lastRead"),
    closed = getBoolean("closed") == true,
    keys = stringMap("publicKeys"),
)

fun DocumentSnapshot.toMessage() = ChatMessage(
    id = id,
    senderId = getString("senderId") ?: "",
    text = getString("text") ?: "",
    kind = when (getString("kind")) {
        "request" -> MessageKind.REQUEST
        "system" -> MessageKind.SYSTEM
        "image" -> MessageKind.IMAGE
        // A card this version can't read shows its words ("Shared a limit for …"), not a broken card.
        "limit" -> if (cardLimit() != null) MessageKind.LIMIT else MessageKind.TEXT
        else -> MessageKind.TEXT
    },
    requestId = getString("requestId"),
    createdAtMillis = millis("createdAt"),
    pending = metadata.hasPendingWrites(),
    picture = getString("path")?.let { path ->
        ChatPicture(
            path = path,
            width = (getLong("width") ?: 1L).toInt().coerceAtLeast(1),
            height = (getLong("height") ?: 1L).toInt().coerceAtLeast(1),
            gif = getBoolean("gif") == true,
        )
    },
    limit = cardLimit(),
    limitMode = LimitCardMode.fromWire(getString("mode")),
    presetName = getString("name").takeIf { LimitCardMode.fromWire(getString("mode")) == LimitCardMode.PRESET },
    sealed = getString("sealed")?.let { sealed -> SealedText(sealed, getString("from").orEmpty(), getString("to").orEmpty()) },
)

/** The limit on a limit card, or null when this version can't read the card. A preset's names no app. */
private fun DocumentSnapshot.cardLimit(): AppLimit? = when (LimitCardMode.fromWire(getString("mode"))) {
    null -> null
    LimitCardMode.PRESET -> getString("name")?.takeIf { it.isNotBlank() }?.let { limitShapeOrNull(get("limit"), "", "") }
    else -> limitOrNull(get("limit"))
}

/** A limit preset (#255), or null when the document isn't one. */
fun DocumentSnapshot.toPreset(): LimitPreset? {
    val name = getString("name")?.takeIf { it.isNotBlank() } ?: return null
    val limit = limitShapeOrNull(get("limit"), "", "") ?: return null
    return LimitPreset(id, name, limit)
}

/** A limit stored as a map (on a chat's limit card), or null when it isn't one. */
fun limitOrNull(raw: Any?): AppLimit? {
    val map = raw as? Map<*, *> ?: return null
    val pkg = map["packageName"] as? String ?: return null
    return limitShapeOrNull(map, pkg, map["appName"] as? String ?: pkg)
}

/** What a limit holds back, stored as a map without its app, for [packageName]; null when it isn't one. */
fun limitShapeOrNull(raw: Any?, packageName: String, appName: String): AppLimit? {
    val map = raw as? Map<*, *> ?: return null
    fun int(key: String) = (map[key] as? Number)?.toInt() ?: 0
    return AppLimit(
        packageName = packageName,
        appName = appName,
        dailyMinutes = int("dailyMinutes"),
        weeklyMinutes = int("weeklyMinutes"),
        schedule = Schedule.fromFirestore(map["schedule"]),
        dayMinutes = DayMinutes.fromFirestore(map["dayMinutes"]),
        caps = TimeCap.listFromFirestore(map["caps"]),
        breaks = Breaks.fromFirestore(map["breakAfterMinutes"], map["breakMinutes"]),
    )
}

fun DocumentSnapshot.toSharedApps(): List<SharedAppUsage> =
    (get("apps") as? List<*>)?.mapNotNull { raw ->
        val map = raw as? Map<*, *> ?: return@mapNotNull null
        SharedAppUsage(
            packageName = map["packageName"] as? String ?: return@mapNotNull null,
            appName = map["appName"] as? String ?: "",
            minutes = (map["minutes"] as? Number)?.toInt() ?: 0,
        )
    } ?: emptyList()

fun SharedAppUsage.toFirestore(): Map<String, Any> =
    mapOf("packageName" to packageName, "appName" to appName, "minutes" to minutes)

fun DocumentSnapshot.toProgress() = Progress(
    weekChange = getLong("weekChange")?.toInt(),
    calmerWeeks = int("calmerWeeks"),
    keptDays = int("keptDays"),
    limitDays = int("limitDays"),
)

fun Progress.toFirestore(): Map<String, Any?> =
    mapOf("weekChange" to weekChange, "calmerWeeks" to calmerWeeks, "keptDays" to keptDays, "limitDays" to limitDays)
