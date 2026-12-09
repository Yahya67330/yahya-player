package app.yahya.player

/**
 * Minimal but robust parser for extended M3U playlists (#EXTM3U / #EXTINF).
 * Reads channel name, logo, group and the stream URL that follows each #EXTINF line,
 * and classifies each entry as live TV or VOD (films/series).
 */
object M3uParser {

    fun parse(content: String): List<Channel> {
        val channels = ArrayList<Channel>()
        var pendingName = ""
        var pendingLogo = ""
        var pendingGroup = ""
        var hasInfo = false

        content.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> { /* skip */ }

                line.startsWith("#EXTM3U", ignoreCase = true) -> { /* header */ }

                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    pendingLogo = attr(line, "tvg-logo")
                    pendingGroup = attr(line, "group-title")
                    val comma = line.indexOf(',')
                    pendingName = if (comma >= 0 && comma < line.length - 1) {
                        line.substring(comma + 1).trim()
                    } else {
                        attr(line, "tvg-name")
                    }
                    if (pendingName.isEmpty()) pendingName = "Chaîne"
                    hasInfo = true
                }

                line.startsWith("#") -> { /* other directives ignored */ }

                else -> {
                    val name = if (hasInfo && pendingName.isNotEmpty()) pendingName else line
                    channels.add(
                        Channel(
                            name = name,
                            url = line,
                            logo = pendingLogo,
                            group = pendingGroup,
                            isVod = classifyVod(line, pendingGroup)
                        )
                    )
                    pendingName = ""
                    pendingLogo = ""
                    pendingGroup = ""
                    hasInfo = false
                }
            }
        }
        return channels
    }

    /** Heuristic: is this entry a film / VOD (true) or live TV (false)? */
    private fun classifyVod(url: String, group: String): Boolean {
        val u = url.lowercase()
        val g = group.lowercase()
        if (u.contains("/movie/") || u.contains("/vod/") || u.contains("/series/")) return true
        if (u.endsWith(".mp4") || u.endsWith(".mkv") || u.endsWith(".avi") || u.endsWith(".m4v")) return true
        val keys = listOf("film", "movie", "vod", "cinema", "cinéma", "serie", "série", "replay")
        return keys.any { g.contains(it) }
    }

    private fun attr(line: String, key: String): String {
        val marker = "$key=\""
        val start = line.indexOf(marker, ignoreCase = true)
        if (start < 0) return ""
        val from = start + marker.length
        val end = line.indexOf('"', from)
        if (end < 0) return ""
        return line.substring(from, end).trim()
    }
}
