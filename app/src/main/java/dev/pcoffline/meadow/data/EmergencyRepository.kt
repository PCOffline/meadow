package dev.pcoffline.meadow.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.firebase.firestore.FieldValue
import com.google.firebase.functions.FirebaseFunctionsException.Code
import dev.pcoffline.meadow.R
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Emergency unlocks lift limits right away, without waiting for an approver. They're rationed
 * (three per 30 days, counted by the backend) and Bumblebees hear about each one with its reason.
 * Without a connection, one unlock per 30 days can be taken offline; it's reported once back online.
 */
class EmergencyRepository(
    private val context: Context,
    private val backend: Backend,
    private val store: LocalStore,
) {
    data class Result(val untilMillis: Long, val offline: Boolean)

    fun canUnlockOffline(now: Long = System.currentTimeMillis()): Boolean =
        now - store.lastOfflineEmergencyMillis > Emergency.WINDOW_MS

    suspend fun unlock(minutes: Int, reason: String, packageName: String?, appName: String?): Result {
        if (minutes !in Emergency.MINUTE_OPTIONS) throw FriendlyException(R.string.error_emergency_minutes)
        if (reason.trim().length < MIN_REASON_LENGTH) throw FriendlyException(R.string.error_emergency_reason)
        // When the reply to an online unlock is lost, the phone takes it offline and reports it
        // under the same id, so the backend counts it once.
        val reportId = "unlock-${UUID.randomUUID()}"
        if (backend.uid != null && isOnline()) {
            try {
                val response = backend.call(
                    "emergencyUnlock",
                    mapOf(
                        "minutes" to minutes, "reason" to reason.trim(), "packageName" to packageName,
                        "appName" to appName, "reportId" to reportId,
                    ),
                )
                val until = (response["until"] as? Number)?.toLong() ?: (System.currentTimeMillis() + minutes * 60_000L)
                store.setEmergency(Emergency(until, packageName))
                return Result(until, offline = false)
            } catch (e: Backend.CallFailed) {
                if (!e.unreachable) throw e
            }
        }
        return unlockOffline(minutes, reason, packageName, appName, reportId)
    }

    private fun unlockOffline(minutes: Int, reason: String, packageName: String?, appName: String?, reportId: String): Result {
        if (!canUnlockOffline()) throw FriendlyException(R.string.error_emergency_offline_used)
        val now = System.currentTimeMillis()
        val until = now + minutes * 60_000L
        store.lastOfflineEmergencyMillis = now
        store.pendingEmergency = PendingEmergency(minutes, reason.trim(), packageName, appName, startedAt = now, ownerUid = backend.uid, reportId = reportId)
        store.setEmergency(Emergency(until, packageName))
        return Result(until, offline = true)
    }

    private val flushing = Mutex()

    /**
     * Reports an offline unlock so approvers hear about it and it counts against the allowance.
     * App start and background sync can both get here at once; the lock keeps it to one report.
     */
    suspend fun flushPending(): Unit = flushing.withLock {
        val pending = store.pendingEmergency ?: return@withLock
        val uid = backend.uid ?: return@withLock
        if (pending.ownerUid != null && pending.ownerUid != uid) return@withLock
        try {
            val response = backend.call(
                "emergencyUnlock",
                mapOf(
                    "minutes" to pending.minutes,
                    "reason" to pending.reason,
                    "packageName" to pending.packageName,
                    "appName" to pending.appName,
                    "startedAt" to pending.startedAt,
                    "endedAt" to pending.endedAt,
                    "reportId" to pending.reportId,
                ),
            )
            // Ended early, but the backend doesn't know: the end came while this report was on its
            // way, or the backend already had the unlock from a call whose reply was lost.
            val until = (response["until"] as? Number)?.toLong() ?: 0L
            if (store.pendingEmergency?.endedAt != null && until > System.currentTimeMillis()) endOnAccount(uid)
            store.pendingEmergency = null
        } catch (e: Backend.CallFailed) {
            // The backend refused the report itself, so it would never succeed. After any other
            // failure, the next sync tries again.
            if (e.code in REFUSED) store.pendingEmergency = null
        }
    }

    /** Ends the current unlock early. Works offline too; Firestore queues the write. */
    suspend fun end() {
        val now = System.currentTimeMillis()
        store.setEmergency(Emergency(now, null))
        store.pendingEmergency?.let {
            store.pendingEmergency = it.copy(endedAt = now)
            return
        }
        endOnAccount(backend.uid ?: return)
    }

    private suspend fun endOnAccount(uid: String) =
        backend.account(uid).update("emergencyUntil", FieldValue.serverTimestamp()).awaitWrite()

    companion object {
        const val MIN_REASON_LENGTH = 10

        /** What the backend answers to a report that it can never accept. */
        private val REFUSED by lazy {
            setOf(Code.INVALID_ARGUMENT, Code.FAILED_PRECONDITION, Code.PERMISSION_DENIED)
        }
    }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
