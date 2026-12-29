package dev.pcoffline.meadow.data

import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Minutes spent on an app today, and minutes today allows in all (null when only hours limit it). */
data class DayUsage(val usedMinutes: Int, val allowedMinutes: Int?)

class RequestRepository(
    private val backend: Backend,
    /** How the day stands for an app, sent along so Bumblebees can decide. */
    private val usage: (packageName: String) -> DayUsage? = { null },
) {
    private val requests get() = backend.db.collection("requests")

    /**
     * Requests other people sent to me as one of their Bumblebees: my own copies, which don't say
     * who else was asked or who answered.
     */
    fun incoming(uid: String, limit: Long = 100): Flow<List<LimitRequest>> =
        backend.inbox(uid)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(limit)
            .observe()
            .map { snapshot -> snapshot.documents.map { it.toRequest() } }

    /**
     * Requests I sent. [fresh] waits a moment for the server's copy rather than show the cached
     * one first, for screens that decide from whether one is still waiting: it may well have been
     * answered while nothing here was listening.
     */
    fun outgoing(uid: String, fresh: Boolean = false): Flow<List<LimitRequest>> =
        requests.whereEqualTo("requesterId", uid)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(100)
            .observe(if (fresh) MetadataChanges.INCLUDE else MetadataChanges.EXCLUDE)
            .let { if (fresh) it.preferServer({ snapshot -> snapshot.metadata.isFromCache }) else it }
            .map { snapshot -> snapshot.documents.map { it.toRequest() } }
            .distinctUntilChanged()

    /** One of my own requests. */
    fun observe(id: String): Flow<LimitRequest?> =
        requests.document(id).observe().map { if (it.exists()) it.toRequest() else null }

    /** My copy of a request someone sent me. */
    fun observeInbox(uid: String, id: String): Flow<LimitRequest?> =
        backend.inbox(uid).document(id).observe().map { if (it.exists()) it.toRequest() else null }

    suspend fun create(
        type: RequestType,
        message: String = "",
        packageName: String? = null,
        appName: String? = null,
        minutes: Int = 0,
        dailyMinutes: Int = 0,
        weeklyMinutes: Int = 0,
        schedule: Schedule? = null,
        dayMinutes: Map<Int, Int> = emptyMap(),
        caps: List<TimeCap> = emptyList(),
        breaks: Breaks? = null,
        /** Which Bumblebees to ask; null asks all of them. */
        approverIds: List<String>? = null,
        /** For extra time (#254): why the app rests, the reason that ends last first, and a cap's hours. */
        reasons: List<RestReason> = emptyList(),
        cap: TimeCap? = null,
        /** For a time to come: when the app opens. It brings its own minutes and breaks. */
        open: OpenTime? = null,
    ): String {
        val day = packageName?.let { pkg -> withContext(Dispatchers.IO) { runCatching { usage(pkg) }.getOrNull() } }
        val result = backend.call(
            "createRequest",
            mapOf(
                "type" to type.wire,
                "message" to message.trim(),
                "packageName" to packageName,
                "appName" to appName,
                "minutes" to (open?.minutes ?: minutes),
                "dailyMinutes" to dailyMinutes,
                "weeklyMinutes" to weeklyMinutes,
                "dayKey" to Days.todayKey(),
                "schedule" to schedule?.toFirestore(),
                "dayMinutes" to dayMinutes.takeIf { it.isNotEmpty() }?.let(DayMinutes::toFirestore),
                "caps" to caps.map(TimeCap::toFirestore),
                "breakAfterMinutes" to (open?.breaks ?: breaks)?.afterMinutes,
                "breakMinutes" to (open?.breaks ?: breaks)?.restMinutes,
                "approverIds" to approverIds,
                "usedMinutes" to day?.usedMinutes,
                "allowedMinutes" to day?.allowedMinutes,
                "reasons" to reasons.takeIf { it.isNotEmpty() }?.map(RestReason::wire),
                "capFrom" to cap?.from?.takeIf { RestReason.CAP in reasons },
                "capTo" to cap?.to?.takeIf { RestReason.CAP in reasons },
                "openDay" to open?.day,
                "openFrom" to open?.from,
                "startsAt" to open?.startMillis(),
                "totalMinutes" to open?.totalMinutes,
            ),
        )
        return result["requestId"] as? String ?: ""
    }

    suspend fun decide(id: String, approve: Boolean, note: String = "", minutes: Int? = null) {
        backend.call(
            "decideRequest",
            mapOf("requestId" to id, "approve" to approve, "note" to note.trim(), "minutes" to minutes),
        )
    }

    suspend fun cancel(id: String) {
        backend.call("cancelRequest", mapOf("requestId" to id))
    }

    /** Withdraws my open questions to change or remove [packageName]'s limit: a limit just applied settles them. */
    suspend fun withdrawChanges(packageName: String) {
        val uid = backend.uid ?: return
        outgoing(uid, fresh = true).first()
            .filter { it.packageName == packageName && it.status == RequestStatus.PENDING && it.type in OPEN_CHANGES }
            .forEach { cancel(it.id) }
    }

    private companion object {
        val OPEN_CHANGES = setOf(RequestType.CHANGE_LIMIT, RequestType.REMOVE_LIMIT)
    }
}
