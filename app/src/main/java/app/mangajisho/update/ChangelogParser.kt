package app.mangajisho.update

object ChangelogParser {

    private val versionHeading = Regex("""^\[?v?(\d+\.\d+\.\d+)\]?(?:$|\s|[-–—:(]).*$""")

    fun parse(markdown: String): Map<AppVersion, String> {
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val sections = LinkedHashMap<AppVersion, String>()
        var current: AppVersion? = null
        val body = StringBuilder()

        fun flush() {
            val version = current ?: return
            val notes = body.toString().trim()
            if (notes.isNotEmpty()) sections[version] = notes
            body.setLength(0)
        }

        for (line in lines) {
            if (line.startsWith("## ")) {
                flush()
                current = null
                val heading = line.removePrefix("## ").trim()
                val match = versionHeading.matchEntire(heading)
                if (match != null) {
                    current = AppVersion.parse(match.groupValues[1])
                }
                continue
            }
            if (current != null) body.append(line).append('\n')
        }
        flush()
        return sections
    }

    fun resolveNotes(sections: Map<AppVersion, String>, release: RawRelease): String {
        val fromChangelog = sections[release.version]?.trim().orEmpty()
        if (fromChangelog.isNotEmpty()) return fromChangelog
        val body = release.body.trim()
        if (body.isNotEmpty()) return body
        return ""
    }

    fun resolveNotes(sections: Map<AppVersion, String>, release: ReleaseEntry): String {
        val fromChangelog = sections[release.version]?.trim().orEmpty()
        if (fromChangelog.isNotEmpty()) return fromChangelog
        val body = release.releaseBody.trim()
        return body
    }
}
