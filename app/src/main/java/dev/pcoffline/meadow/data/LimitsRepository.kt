package dev.pcoffline.meadow.data

import com.google.firebase.firestore.FieldValue
import dev.pcoffline.meadow.R

enum class ChangeOutcome { APPLIED, REQUESTED }

/**
 * Tightening a limit always applies immediately. Loosening or removing one needs a Bumblebee
 * to agree once you have any approvers; Firestore rules and the backend enforce the same.
 */
class LimitsRepository(
    private val backend: Backend,
    private val store: LocalStore,
    private val requests: RequestRepository,
) {
    /** [approverIds] picks which Bumblebees to ask if it needs a yes; null asks all of them. */
    suspend fun save(limit: AppLimit, message: String = "", approverIds: List<String>? = null): ChangeOutcome {
        val uid = backend.requireUid()
        if (!limit.holdsBack) {
            throw FriendlyException(R.string.error_set_a_limit)
        }
        val current = store.limits.value.firstOrNull { it.packageName == limit.packageName }
        val hasBumblebees = store.approverCount.value > 0
        if (current != null && isLooser(current, limit) && hasBumblebees) {
            requests.create(
                type = RequestType.CHANGE_LIMIT,
                message = message,
                packageName = limit.packageName,
                appName = limit.appName,
                dailyMinutes = limit.dailyMinutes,
                weeklyMinutes = limit.weeklyMinutes,
                schedule = limit.schedule,
                dayMinutes = limit.dayMinutes,
                caps = limit.caps,
                breaks = limit.breaks,
                approverIds = approverIds,
            )
            savePlant(uid, current, limit)
            return ChangeOutcome.REQUESTED
        }
        // Rules can't compare hours, days' own limits or caps, so with Bumblebees a change to them
        // goes through the backend, which only accepts stricter ones.
        if (current != null && hasBumblebees && LimitRules.needsBackend(current, limit)) {
            backend.call(
                "saveLimit",
                mapOf(
                    "packageName" to limit.packageName,
                    "appName" to limit.appName,
                    "dailyMinutes" to limit.dailyMinutes,
                    "weeklyMinutes" to limit.weeklyMinutes,
                    "schedule" to limit.schedule?.toFirestore(),
                    "dayMinutes" to limit.dayMinutes.takeIf { it.isNotEmpty() }?.let(DayMinutes::toFirestore),
                    "caps" to limit.caps.map(TimeCap::toFirestore),
                    "breakAfterMinutes" to limit.breaks?.afterMinutes,
                    "breakMinutes" to limit.breaks?.restMinutes,
                ),
            )
            savePlant(uid, current, limit)
            return ChangeOutcome.APPLIED
        }
        val data = limitFields(limit).toMutableMap()
        limit.plant?.let { data["plant"] = it }
        data["updatedAt"] = FieldValue.serverTimestamp()
        if (current == null) data["createdAt"] = FieldValue.serverTimestamp()
        // The local snapshot updates right away; offline writes are queued by Firestore.
        backend.user(uid).collection("limits").document(limit.packageName).set(data).awaitWrite()
        return ChangeOutcome.APPLIED
    }

    /**
     * Saves the plant of [limit] when it differs from that of [current]. A plant holds nothing
     * back, so it changes at once, also while a Bumblebee is asked about the rest.
     */
    private suspend fun savePlant(uid: String, current: AppLimit, limit: AppLimit) {
        if (current.plant == limit.plant) return
        backend.user(uid).collection("limits").document(limit.packageName)
            .update("plant", limit.plant ?: FieldValue.delete()).awaitWrite()
    }

    suspend fun remove(limit: AppLimit, message: String = "", approverIds: List<String>? = null): ChangeOutcome {
        val uid = backend.requireUid()
        if (store.approverCount.value > 0) {
            requests.create(
                type = RequestType.REMOVE_LIMIT,
                message = message,
                packageName = limit.packageName,
                appName = limit.appName,
                approverIds = approverIds,
            )
            return ChangeOutcome.REQUESTED
        }
        backend.user(uid).collection("limits").document(limit.packageName).delete().awaitWrite()
        // Offline, SyncManager can't tell that the last limit went from a cache that has none yet.
        store.setLimits(store.limits.value.filterNot { it.packageName == limit.packageName })
        return ChangeOutcome.APPLIED
    }

    /**
     * Applies a limit one of my Bumblebees suggested in our chat. Their suggestion is the approval
     * a change needs, and the backend checks that it is theirs and saves it as they sent it.
     */
    suspend fun applySuggestion(chatId: String, messageId: String) {
        backend.call("applyLimitSuggestion", mapOf("chatId" to chatId, "messageId" to messageId))
    }

    companion object {
        fun isLooser(old: AppLimit, new: AppLimit): Boolean = LimitRules.isLooser(old, new)

        /** A limit's own fields, as Firestore stores them on a limit and on a chat's limit card. */
        fun limitFields(limit: AppLimit): Map<String, Any> = buildMap {
            put("packageName", limit.packageName)
            put("appName", limit.appName)
            put("dailyMinutes", limit.dailyMinutes)
            put("weeklyMinutes", limit.weeklyMinutes)
            limit.schedule?.let { put("schedule", it.toFirestore()) }
            if (limit.dayMinutes.isNotEmpty()) put("dayMinutes", DayMinutes.toFirestore(limit.dayMinutes))
            if (limit.caps.isNotEmpty()) put("caps", limit.caps.map(TimeCap::toFirestore))
            limit.breaks?.let { putAll(it.toFirestore()) }
        }
    }
}
