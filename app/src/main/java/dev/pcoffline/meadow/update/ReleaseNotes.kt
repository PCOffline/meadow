package dev.pcoffline.meadow.update

/** A highlight of a release: its title, and the picture that shows it. */
data class Highlight(val title: String, val pictureUrl: String?, val pictureDescription: String)

/** One kind of change in a release, such as "New", and a line for each change. */
data class NoteSection(val heading: String, val items: List<String>)

/**
 * A release's notes as the update pop-up shows them: an overview, the highlights, then a list for
 * each kind of change. Deliver writes them (.github/scripts/release_notes.py).
 */
data class ReleaseNotes(
    val overview: String?,
    val highlights: List<Highlight>,
    val sections: List<NoteSection>,
) {
    companion object {
        private const val FOR_PEOPLE_START = "<!-- for people: start -->"
        private const val FOR_PEOPLE_END = "<!-- for people: end -->"
        private val pullRequest = Regex("""\s*\(#(\d+)\)\s*$""")
        private val bullet = Regex("""^[*-]\s+""")
        private val heading = Regex("""^#{2,}\s+""")
        private val image = Regex("""<img\s+src="(https://[^"]+)"[^>]*?alt="([^"]*)"""")

        /**
         * The notes in a release's [body], or null for a release from before Deliver wrote them.
         * A highlight's line doesn't repeat in the lists, and a list left empty doesn't show.
         */
        fun parse(body: String): ReleaseNotes? {
            val text = body.replace("\r\n", "\n")
            val start = text.indexOf(FOR_PEOPLE_START)
            val end = text.indexOf(FOR_PEOPLE_END, start + 1)
            if (start < 0 || end < 0) return null
            val highlights = highlights(text.substring(end))
            val shown = highlights.mapNotNull { it.second }.toSet()

            val overview = mutableListOf<String>()
            val sections = mutableListOf<Pair<String, MutableList<String>>>()
            for (raw in text.substring(start + FOR_PEOPLE_START.length, end).lineSequence()) {
                val line = raw.trim()
                when {
                    line.isEmpty() -> Unit
                    line.startsWith("#") -> sections += line.replace(heading, "").trim() to mutableListOf()
                    bullet.containsMatchIn(line) && sections.isNotEmpty() -> {
                        val item = line.replace(bullet, "")
                        val number = pullRequest.find(item)?.groupValues?.get(1)
                        if (number == null || number !in shown) sections.last().second += item.replace(pullRequest, "")
                    }
                    sections.isEmpty() -> overview += line
                }
            }
            return ReleaseNotes(
                overview = overview.joinToString(" ").ifBlank { null },
                highlights = highlights.map { it.first },
                sections = sections.filter { it.second.isNotEmpty() }.map { (h, items) -> NoteSection(h, items) },
            )
        }

        /** Each highlight under "## Highlights", with the pull request its line names. */
        private fun highlights(rest: String): List<Pair<Highlight, String?>> {
            val from = rest.indexOf("## Highlights")
            if (from < 0) return emptyList()
            val part = rest.substring(from + "## Highlights".length).let { s ->
                Regex("""^##\s""", RegexOption.MULTILINE).find(s)?.let { s.substring(0, it.range.first) } ?: s
            }
            val found = mutableListOf<Pair<Highlight, String?>>()
            for (block in part.split(Regex("""^###\s+""", RegexOption.MULTILINE)).drop(1)) {
                val title = block.lineSequence().first().trim()
                val number = pullRequest.find(title)?.groupValues?.get(1)
                val picture = image.find(block)
                found += Highlight(
                    title = title.replace(pullRequest, ""),
                    pictureUrl = picture?.groupValues?.get(1),
                    pictureDescription = picture?.groupValues?.get(2).orEmpty(),
                ) to number
            }
            return found
        }
    }
}
