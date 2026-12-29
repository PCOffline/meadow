package dev.pcoffline.meadow.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A version like 1.4.2, optionally with a pre-release suffix (1.5.0-beta.1). */
data class Version(val major: Int, val minor: Int, val patch: Int, val preRelease: String? = null) : Comparable<Version> {
    override fun compareTo(other: Version): Int = compareValuesBy(
        this, other,
        { it.major }, { it.minor }, { it.patch },
        // A release sorts after its own pre-releases.
        { it.preRelease == null }, { it.preRelease.orEmpty() },
    )

    override fun toString() = "$major.$minor.$patch" + (preRelease?.let { "-$it" } ?: "")

    companion object {
        private val pattern = Regex("""^v?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?$""")

        fun parse(text: String): Version? {
            val m = pattern.matchEntire(text.trim()) ?: return null
            val (major, minor, patch, pre) = m.destructured
            return Version(major.toInt(), minor.toInt(), patch.ifEmpty { "0" }.toInt(), pre.ifEmpty { null })
        }
    }
}

@Serializable
data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long = 0,
    @SerialName("content_type") val contentType: String? = null,
    /** "sha256:<hex>", published by GitHub for every release asset. */
    val digest: String? = null,
)

@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val pageUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

/** What one release changed: its [text] as Settings shows it, and its [notes] for the update pop-up. */
data class VersionNotes(
    val version: Version,
    val text: String,
    /** Null for a release from before Deliver wrote notes. The pop-up then shows [text]. */
    val notes: ReleaseNotes?,
)

/** A newer Meadow, ready to download. */
data class AvailableUpdate(
    val version: Version,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val sha256: String?,
    val pageUrl: String,
    /** The notes for the update pop-up, or null for a release from before Deliver wrote them. */
    val releaseNotes: ReleaseNotes? = null,
    /** The other versions that this phone missed, between its own and [version], newest first. */
    val missed: List<VersionNotes> = emptyList(),
)

object Releases {
    private val json = Json { ignoreUnknownKeys = true }

    // "feat(chat)!: open at what's new": the kind of change, and what it says.
    private val titled = Regex("""^(\w+)(?:\([^)]*\))?!?:\s+(.+)$""")

    // GitHub ends each line of its notes with who made the change, and where.
    private val credit = Regex("""\s+by @\S+ in \S+$""")
    private val bullet = Regex("""^[*-]\s+""")

    /** The kinds of change that people see or feel. The rest (build, ci, docs, test…) is left out. */
    private val forPeople = setOf("feat", "fix", "perf")

    // Deliver writes the part of the notes for people between these lines (.github/scripts/release_notes.py).
    private const val FOR_PEOPLE_START = "<!-- for people: start -->"
    private const val FOR_PEOPLE_END = "<!-- for people: end -->"
    private val pullRequests = Regex("""(\s+\(#\d+\))+$""")

    /**
     * A release's notes as people read them in Settings. Deliver writes a part for people: an
     * overview, then a heading and a list for each kind of change. This keeps that part, with each
     * heading as a line, each item as a bullet, and no pull request numbers. An empty part gives
     * empty notes. Older releases have
     * GitHub's notes, written for developers. From those, this keeps what changed for people, a
     * line each. Empty when nothing is left.
     */
    fun notesForPeople(body: String): String {
        val start = body.indexOf(FOR_PEOPLE_START)
        val end = body.indexOf(FOR_PEOPLE_END, start + 1)
        if (start < 0 || end < 0) return generatedNotesForPeople(body)
        return body.substring(start + FOR_PEOPLE_START.length, end).lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                when {
                    line.startsWith("#") -> line.trimStart('#').trim()
                    bullet.containsMatchIn(line) -> "• " + line.replace(bullet, "").replace(pullRequests, "")
                    else -> line
                }
            }
            .joinToString("\n")
    }

    private fun generatedNotesForPeople(body: String): String = body.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("**") && !it.startsWith("<!--") }
        .map { it.replace(bullet, "").replace(credit, "") }
        // "@sam made their first contribution in …"
        .filterNot { it.startsWith("@") }
        .mapNotNull { line ->
            val match = titled.matchEntire(line) ?: return@mapNotNull line
            val (kind, summary) = match.destructured
            // A plain title with a colon ("Rest screen: read the usage log once") isn't a kind.
            when {
                kind.lowercase() in forPeople -> summary
                kind.lowercase() in notForPeople -> null
                else -> line
            }
        }
        .map { "• " + it.replaceFirstChar(Char::uppercase) }
        .joinToString("\n")

    private val notForPeople = setOf("build", "ci", "chore", "docs", "test", "refactor", "style", "revert")

    /** The releases in GitHub's answer. */
    fun parse(body: String): List<GitHubRelease> = json.decodeFromString(ListSerializer(GitHubRelease.serializer()), body)

    /**
     * The update to the newest of [releases], with the notes of each version after [current]. Null
     * if none is newer, or the newest has no APK.
     */
    fun updateFrom(releases: List<GitHubRelease>, current: String): AvailableUpdate? {
        val installed = Version.parse(current) ?: return null
        val newer = releases
            .filterNot { it.draft || it.prerelease }
            .mapNotNull { release -> Version.parse(release.tag)?.let { it to release } }
            .filter { (version, _) -> version > installed }
            .sortedByDescending { (version, _) -> version }
        val (offered, release) = newer.firstOrNull() ?: return null
        val apk = release.assets
            .filter { it.name.endsWith(".apk", ignoreCase = true) }
            .minByOrNull { if (it.name.startsWith("meadow", ignoreCase = true)) 0 else 1 }
            ?: return null
        return AvailableUpdate(
            version = offered,
            notes = notesForPeople(release.body.orEmpty()),
            apkUrl = apk.url,
            sizeBytes = apk.size,
            sha256 = apk.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
            pageUrl = release.pageUrl,
            releaseNotes = ReleaseNotes.parse(release.body.orEmpty()),
            missed = newer.drop(1).map { (version, earlier) ->
                VersionNotes(version, notesForPeople(earlier.body.orEmpty()), ReleaseNotes.parse(earlier.body.orEmpty()))
            },
        )
    }
}
