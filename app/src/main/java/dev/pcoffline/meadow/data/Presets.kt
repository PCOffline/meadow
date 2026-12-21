package dev.pcoffline.meadow.data

import androidx.annotation.StringRes
import com.google.firebase.firestore.FieldValue
import dev.pcoffline.meadow.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * A limit preset (#255): the parts of a limit under a [name], for any app's editor to start
 * from. [limit] has no app: its package and app names are empty, and it has no plant. [id] is
 * its place, p0 to p19.
 */
data class LimitPreset(val id: String, val name: String, val limit: AppLimit) {
    /** The preset's parts as the limit of [packageName], named [appName], keeping [plant]. */
    fun forApp(packageName: String, appName: String, plant: Int?): AppLimit =
        limit.copy(packageName = packageName, appName = appName, plant = plant)

    companion object {
        /** The most presets a person keeps. The rules hold the same, by place. */
        const val MAX = 20

        /** The longest name, in letters. */
        const val NAME_MAX = 30

        /** The places, in the order they fill. */
        val IDS = List(MAX) { "p$it" }

        /** [limit]'s parts under [name], at [id]. */
        fun of(id: String, name: String, limit: AppLimit) =
            LimitPreset(id, name.trim(), limit.copy(packageName = "", appName = "", plant = null))

        /** A stored preset, or null when it isn't one. */
        fun fromFirestore(id: String, data: Map<String, Any?>?): LimitPreset? {
            val name = (data?.get("name") as? String)?.takeIf { it.isNotBlank() } ?: return null
            val limit = limitShapeOrNull(data, "", "") ?: return null
            return LimitPreset(id, name, limit)
        }

        /** What a preset stores: its name and its limit's own fields, with no app. */
        fun toFirestore(preset: LimitPreset): Map<String, Any> =
            LimitsRepository.limitFields(preset.limit).filterKeys { it != "packageName" && it != "appName" } + ("name" to preset.name)
    }
}

/** The checks on a preset's name, as the dialog shows them. */
object PresetNames {
    /**
     * What is wrong with [name] among [presets], or null when it can be saved. A full list says
     * so at once; a blank name has nothing to say yet, and Save waits for a name.
     */
    @StringRes
    fun problem(name: String, presets: List<LimitPreset>): Int? {
        val trimmed = name.trim()
        return when {
            presets.size >= LimitPreset.MAX -> R.string.preset_full
            trimmed.isEmpty() -> null
            trimmed.length > LimitPreset.NAME_MAX -> R.string.preset_name_long
            presets.any { it.name.equals(trimmed, ignoreCase = true) } -> R.string.preset_name_taken
            else -> null
        }
    }

    /** The number that [problem]'s text shows: the most presets, or the most letters. */
    fun problemArg(@StringRes problem: Int): Int = if (problem == R.string.preset_full) LimitPreset.MAX else LimitPreset.NAME_MAX

    /** Whether [name] can be saved among [presets]. */
    fun canSave(name: String, presets: List<LimitPreset>): Boolean = name.isNotBlank() && problem(name, presets) == null

    /** The first free place among [presets], or null when all 20 are used. */
    fun freeId(presets: List<LimitPreset>): String? = LimitPreset.IDS.firstOrNull { id -> presets.none { it.id == id } }

    /** [presets] in the order the editor and the list show them: by name, whatever the case. */
    fun sorted(presets: List<LimitPreset>): List<LimitPreset> = presets.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

/** My limit presets, on my account, so they follow me to a new phone. Only I read and write them. */
class PresetsRepository(private val backend: Backend) {
    /** My presets as they change, sorted by name. */
    fun observe(uid: String): Flow<List<LimitPreset>> =
        backend.user(uid).collection("presets").observe().map { snapshot ->
            PresetNames.sorted(snapshot.documents.mapNotNull { LimitPreset.fromFirestore(it.id, it.data) })
        }

    /** Saves [limit]'s parts as a new preset named [name], among [presets] (all of mine). */
    suspend fun save(name: String, limit: AppLimit, presets: List<LimitPreset>) {
        val uid = backend.requireUid()
        if (!limit.holdsBack) throw FriendlyException(R.string.error_set_a_limit)
        PresetNames.problem(name, presets)?.let { throw FriendlyException(it, PresetNames.problemArg(it)) }
        if (name.isBlank()) throw FriendlyException(R.string.preset_name_needed)
        val id = PresetNames.freeId(presets) ?: throw FriendlyException(R.string.preset_full, LimitPreset.MAX)
        val data = LimitPreset.toFirestore(LimitPreset.of(id, name, limit)) + ("createdAt" to FieldValue.serverTimestamp())
        backend.user(uid).collection("presets").document(id).set(data).awaitWrite()
    }

    suspend fun delete(id: String) {
        val uid = backend.requireUid()
        backend.user(uid).collection("presets").document(id).delete().awaitWrite()
    }
}
