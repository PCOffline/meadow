package dev.pcoffline.meadow.data

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import dev.pcoffline.meadow.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/** Why a name can't name a new preset. */
enum class PresetNameProblem { EMPTY, TOO_LONG, TAKEN }

/** The rules of limit presets (#255), with no screen and no backend. */
object Presets {
    /** Each place a preset can take, in order. The security rules allow only these. */
    val ids: List<String> = (0 until LimitPreset.MAX).map { "p$it" }

    /**
     * What's wrong with [name] for a new preset next to [presets], or null when it will do. A name
     * has 1 to [LimitPreset.NAME_MAX] letters, without the spaces at its ends, and no other preset
     * has it, in any case.
     */
    fun nameProblem(name: String, presets: List<LimitPreset>): PresetNameProblem? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> PresetNameProblem.EMPTY
            trimmed.length > LimitPreset.NAME_MAX -> PresetNameProblem.TOO_LONG
            presets.any { it.name.equals(trimmed, ignoreCase = true) } -> PresetNameProblem.TAKEN
            else -> null
        }
    }

    /** The first free place for a new preset, or null when all [LimitPreset.MAX] are taken. */
    fun freeId(presets: List<LimitPreset>): String? = ids.firstOrNull { id -> presets.none { it.id == id } }

    /** What a preset keeps of [limit]: what it holds back, with no app and no plant. */
    fun partsOf(limit: AppLimit): AppLimit = limit.copy(packageName = "", appName = "", plant = null)

    /** [preset] copied into [limit]: what it holds back, with the app and plant of [limit]. */
    fun copyInto(preset: LimitPreset, limit: AppLimit): AppLimit =
        preset.limit.copy(packageName = limit.packageName, appName = limit.appName, plant = limit.plant)

    /** [limit]'s parts as Firestore stores them on a preset and on a preset card. */
    fun fields(limit: AppLimit): Map<String, Any> = LimitsRepository.limitFields(limit) - setOf("packageName", "appName")
}

/** The limit presets on the account (#255). Only their owner reads them. */
class PresetsRepository(private val backend: Backend) {
    private fun presets(uid: String) = backend.user(uid).collection("presets")

    /** My presets, oldest first. */
    fun presetsOf(uid: String): Flow<List<LimitPreset>> =
        presets(uid).orderBy("createdAt", Query.Direction.ASCENDING).observe()
            .map { snapshot -> snapshot.documents.mapNotNull { it.toPreset() } }

    /**
     * Saves what [limit] holds back as a preset named [name], next to [current], my presets. Throws
     * when the name won't do, the limit holds nothing back, or all places are taken.
     */
    suspend fun save(name: String, limit: AppLimit, current: List<LimitPreset>) {
        val uid = backend.requireUid()
        when (Presets.nameProblem(name, current)) {
            null -> Unit
            PresetNameProblem.TAKEN -> throw FriendlyException(R.string.preset_name_taken)
            PresetNameProblem.TOO_LONG -> throw FriendlyException(R.string.preset_name_long)
            PresetNameProblem.EMPTY -> throw FriendlyException(R.string.preset_name_needed)
        }
        if (!limit.holdsBack) throw FriendlyException(R.string.error_set_a_limit)
        val id = Presets.freeId(current) ?: throw FriendlyException(R.string.presets_full)
        presets(uid).document(id).set(
            mapOf(
                "name" to name.trim(),
                "limit" to Presets.fields(limit),
                "createdAt" to FieldValue.serverTimestamp(),
            ),
        ).awaitWrite()
    }

    /**
     * Saves a preset that someone shared with me as one of my own, next to my presets as the
     * server has them (or this phone, offline). Throws as [save] does.
     */
    suspend fun saveCopy(name: String, limit: AppLimit) {
        val uid = backend.requireUid()
        val current = presets(uid).get().await().documents.mapNotNull { it.toPreset() }
        save(name, limit, current)
    }

    suspend fun delete(id: String) {
        val uid = backend.requireUid()
        presets(uid).document(id).delete().awaitWrite()
    }
}
