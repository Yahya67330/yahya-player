package app.yahya.player

/** One entry of an M3U playlist. */
data class Channel(
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = "",
    val isVod: Boolean = false
)
