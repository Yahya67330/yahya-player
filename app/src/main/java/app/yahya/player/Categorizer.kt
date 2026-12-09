package app.yahya.player

/**
 * Guesses a channel's language and its category (Général / Info / Découverte / Sports / Kids)
 * from its group-title and name. Everything is a heuristic over common IPTV naming.
 */
object Categorizer {

    const val ALL = "Tous"

    // Fixed category order used by the TV tab.
    val CATEGORIES = listOf(ALL, "Général", "Info", "Découverte", "Sports", "Kids")

    // Fixed genre order used by the Films / Séries tabs.
    val GENRES = listOf(
        ALL, "Action", "Aventure", "Comédie", "Drame", "Horreur", "Thriller",
        "Sci-Fi", "Fantastique", "Animation", "Romance", "Famille",
        "Documentaire", "Crime", "Guerre", "Western", "Autres"
    )

    private val genreRules = listOf(
        "Action" to listOf("action"),
        "Aventure" to listOf("aventure", "adventure"),
        "Comédie" to listOf("comedie", "comédie", "comedy"),
        "Drame" to listOf("drame", "drama"),
        "Horreur" to listOf("horreur", "horror", "epouvante", "épouvante"),
        "Thriller" to listOf("thriller", "suspense"),
        "Sci-Fi" to listOf("sci-fi", "science fiction", "science-fiction", "sci fi"),
        "Fantastique" to listOf("fantastique", "fantasy", "fantastic"),
        "Animation" to listOf("animation", "anime", "animé", "dessin anime", "dessin animé", "cartoon"),
        "Romance" to listOf("romance", "romantique", "romantic"),
        "Famille" to listOf("famille", "family", "enfant", "kids", "jeunesse"),
        "Documentaire" to listOf("documentaire", "documentary", "docu"),
        "Crime" to listOf("crime", "policier", "mafia", "polar"),
        "Guerre" to listOf("guerre", "war"),
        "Western" to listOf("western")
    )

    private val sports = listOf(
        "sport", "foot", "bein", "espn", "dazn", "nba", "nfl", "tennis", "rugby",
        "golf", "ligue", "motogp", "formula", "f1", "eurosport", "canal+ sport", "rmc sport"
    )
    private val info = listOf(
        "info", "news", "actu", "bfm", "cnn", "lci", "franceinfo", "france info",
        "i24", "euronews", "al jazeera", "aljazeera", "sky news", "cnews"
    )
    private val discovery = listOf(
        "docu", "discovery", "national geographic", "nat geo", "natgeo", "histoire",
        "history", "science", "planet", "ushuaia", "découverte", "decouverte",
        "animaux", "animal", "nature", "voyage", "rmc découverte", "rmc decouverte"
    )
    private val kids = listOf(
        "kids", "enfant", "junior", "disney", "nickelodeon", "nick", "cartoon",
        "gulli", "boomerang", "baby", "piwi", "tiji", "canal j", "mangas", "toon"
    )

    /** Language code/word -> display label. Checked as whole-ish tokens in the group/name. */
    private val languages = listOf(
        LangRule("Français", listOf("fr", "france", "french", "francais", "français", "be", "belgique", "ch", "suisse", "qc", "quebec", "canada fr")),
        LangRule("Arabe", listOf("ar", "arabic", "arabe", "ma", "maroc", "morocco", "dz", "algerie", "algérie", "tn", "tunisie", "eg", "egypt", "ksa", "mbc", "osn", "bein ar")),
        LangRule("Anglais", listOf("en", "uk", "us", "usa", "english", "gb", "ireland", "canada en", "au", "australia")),
        LangRule("Espagnol", listOf("es", "spain", "spanish", "espana", "españa", "espagne", "latino", "mexico", "mx")),
        LangRule("Italien", listOf("it", "italy", "italia", "italian", "italien")),
        LangRule("Allemand", listOf("de", "germany", "german", "deutsch", "allemand", "at", "austria")),
        LangRule("Portugais", listOf("pt", "portugal", "portuguese", "brasil", "brazil", "br")),
        LangRule("Turc", listOf("tr", "turkey", "turkish", "turc", "turkiye", "türkiye"))
    )

    private data class LangRule(val label: String, val tokens: List<String>)

    fun category(channel: Channel): String {
        val hay = (channel.group + " " + channel.name).lowercase()
        if (kids.any { hay.contains(it) }) return "Kids"
        if (sports.any { hay.contains(it) }) return "Sports"
        if (info.any { hay.contains(it) }) return "Info"
        if (discovery.any { hay.contains(it) }) return "Découverte"
        return "Général"
    }

    fun genre(channel: Channel): String {
        val hay = (channel.group + " " + channel.name).lowercase()
        for ((label, keys) in genreRules) {
            if (keys.any { hay.contains(it) }) return label
        }
        return "Autres"
    }

    /** VOD entry that looks like a TV series rather than a single film. */
    fun isSeries(channel: Channel): Boolean {
        val u = channel.url.lowercase()
        val hay = (channel.group + " " + channel.name).lowercase()
        if (u.contains("/series/")) return true
        if (hay.contains("serie") || hay.contains("série") ||
            hay.contains("season") || hay.contains("saison")
        ) return true
        return Regex("s\\d{1,2}[ ._-]?e\\d{1,2}").containsMatchIn(hay)
    }

    fun language(channel: Channel): String {
        val hay = (channel.group + " " + channel.name).lowercase()
        // Prefer a token match at a word boundary to avoid false hits (e.g. "fr" inside "france" is fine).
        for (rule in languages) {
            for (t in rule.tokens) {
                if (tokenMatch(hay, t)) return rule.label
            }
        }
        return "Autres"
    }

    private fun tokenMatch(hay: String, token: String): Boolean {
        if (token.length > 3) return hay.contains(token)
        // Short codes (fr, ar, en...) must be bounded by a non-letter to avoid false positives.
        var idx = hay.indexOf(token)
        while (idx >= 0) {
            val before = if (idx == 0) ' ' else hay[idx - 1]
            val afterPos = idx + token.length
            val after = if (afterPos >= hay.length) ' ' else hay[afterPos]
            if (!before.isLetter() && !after.isLetter()) return true
            idx = hay.indexOf(token, idx + 1)
        }
        return false
    }
}
