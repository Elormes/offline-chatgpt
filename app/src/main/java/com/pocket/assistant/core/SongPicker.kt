package com.pocket.assistant.core

/**
 * Picks the song to play. A clear name finds that song. A mood, like
 * "a cool song" or "something for the gym", finds a song of that mood.
 * The list is on the phone, so this needs no internet and no premium plan.
 */
object SongPicker {

    data class Song(
        val title: String,
        val artist: String,
        val tags: Set<String>,
    )

    /** A song, a mood, or neither when the user named a song we do not know. */
    data class Pick(val song: Song?, val mood: String?) {
        val title: String get() = song?.title ?: ""
        val artist: String get() = song?.artist ?: ""
    }

    private class Mood(val label: String, val words: Set<String>, val tags: Set<String>)

    private val SONGS = listOf(
        Song("Heat Waves", "Glass Animals", setOf("chill", "pop")),
        Song("Sunflower", "Post Malone, Swae Lee", setOf("chill", "hip hop")),
        Song("As It Was", "Harry Styles", setOf("chill", "pop")),
        Song("Calm Down", "Rema, Selena Gomez", setOf("chill", "afrobeats")),
        Song("Peru", "Fireboy DML, Ed Sheeran", setOf("chill", "afrobeats")),
        Song("Essence", "Wizid, Tems", setOf("chill", "love", "afrobeats")),
        Song("Too Sweet", "Hozier", setOf("chill")),
        Song("Birds of a Feather", "Billie Eilish", setOf("chill", "love", "pop")),
        Song("Lofi hip hop mix", "Chillhop Music", setOf("focus", "chill", "lofi")),
        Song("Weightless", "Marconi Union", setOf("focus", "sleep", "calm")),
        Song("Experience", "Ludovico Einaudi", setOf("focus", "calm")),
        Song("Clair de Lune", "Claude Debussy", setOf("sleep", "calm")),
        Song("Blinding Lights", "The Weeknd", setOf("party", "pop")),
        Song("Levitating", "Dua Lipa", setOf("party", "pop")),
        Song("Flowers", "Miley Cyrus", setOf("party", "pop")),
        Song("Cruel Summer", "Taylor Swift", setOf("party", "pop")),
        Song("Espresso", "Sabrina Carpenter", setOf("party", "pop")),
        Song("Uptown Funk", "Mark Ronson, Bruno Mars", setOf("party", "pop")),
        Song("Rush", "Ayra Starr", setOf("party", "afrobeats")),
        Song("Last Last", "Burna Boy", setOf("party", "afrobeats")),
        Song("Water", "Tyla", setOf("party", "afrobeats")),
        Song("Houdini", "Dua Lipa", setOf("party")),
        Song("Believer", "Imagine Dragons", setOf("workout", "rock")),
        Song("Stronger", "Kanye West", setOf("workout", "hip hop")),
        Song("Lose Yourself", "Eminem", setOf("workout", "hip hop")),
        Song("Not Like Us", "Kendrick Lamar", setOf("workout", "hip hop")),
        Song("Titanium", "David Guetta, Sia", setOf("workout", "party")),
        Song("Someone Like You", "Adele", setOf("sad", "love")),
        Song("The Night We Met", "Lord Huron", setOf("sad")),
        Song("lovely", "Billie Eilish, Khalid", setOf("sad")),
        Song("Kill Bill", "SZA", setOf("sad", "hip hop")),
        Song("Ordinary", "Alex Warren", setOf("sad", "love")),
        Song("Someone You Loved", "Lewis Capaldi", setOf("sad")),
        Song("Perfect", "Ed Sheeran", setOf("love")),
        Song("Snooze", "SZA", setOf("love", "r&b")),
        Song("Die With A Smile", "Lady Gaga, Bruno Mars", setOf("love", "pop")),
        Song("Golden Hour", "JVKE", setOf("love")),
        Song("Luther", "Kendrick Lamar, SZA", setOf("love", "r&b")),
        Song("Anti-Hero", "Taylor Swift", setOf("chill", "pop")),
        Song("Stay", "The Kid LAROI, Justin Bieber", setOf("party", "pop")),
    )

    private val MOODS = listOf(
        Mood(
            "calm",
            setOf(
                "calm", "cool", "chill", "relax", "relaxing", "mellow", "soft",
                "nice", "slow", "quiet", "smooth", "peaceful", "easy",
            ),
            setOf("chill", "calm", "sleep"),
        ),
        Mood(
            "happy",
            setOf(
                "happy", "party", "upbeat", "dance", "dancing", "fun", "energetic",
                "energy", "hype", "banger", "loud", "celebrate",
            ),
            setOf("party"),
        ),
        Mood(
            "workout",
            setOf(
                "workout", "gym", "run", "running", "exercise", "train", "training",
                "fast", "intense", "pump", "power",
            ),
            setOf("workout"),
        ),
        Mood(
            "focus",
            setOf(
                "focus", "study", "studying", "work", "concentrate", "coding",
                "instrumental", "lofi", "lo-fi", "homework", "reading",
            ),
            setOf("focus", "lofi"),
        ),
        Mood(
            "quiet night",
            setOf(
                "sleep", "sleepy", "bedtime", "night", "tired", "dream", "ambient",
                "rain", "dark",
            ),
            setOf("sleep", "calm"),
        ),
        Mood(
            "love",
            setOf(
                "love", "romantic", "romance", "wedding", "valentine", "crush",
                "date", "girlfriend", "boyfriend", "wife", "husband",
            ),
            setOf("love"),
        ),
        Mood(
            "sad",
            setOf(
                "sad", "heartbreak", "heartbroken", "cry", "crying", "lonely",
                "blue", "breakup", "down", "miss",
            ),
            setOf("sad"),
        ),
        Mood("afrobeats", setOf("afrobeats", "afrobeat", "afro", "amapiano"), setOf("afrobeats")),
        Mood("hip hop", setOf("hip hop", "hip-hop", "rap", "trap", "drill"), setOf("hip hop")),
        Mood("pop", setOf("pop", "top hits", "charts"), setOf("pop")),
        Mood("r&b", setOf("r&b", "rnb", "soul", "slow jam"), setOf("r&b")),
    )

    private val FILLER = setOf(
        "a", "an", "the", "some", "any", "random", "please", "for", "me", "my",
        "music", "song", "songs", "tune", "tunes", "track", "tracks", "something",
        "anything", "from", "on", "in", "app", "phone", "device",
        "spotify", "youtube", "ytmusic", "built", "this", "play", "put", "start",
    )

    private var lastTitle: String? = null

    /**
     * Reads a play request.
     * [query] "heat waves" -> that song. "a cool song" -> a calm song.
     * A name we do not know returns null, and the app searches for it.
     */
    fun pick(query: String): Pick {
        val cleaned = clean(query)
        val named = namedSong(cleaned)
        if (named != null) return Pick(named, null)

        val mood = MOODS.firstOrNull { mood -> mood.words.any { containsWord(cleaned, it) } }
        if (mood != null) {
            val pool = SONGS.filter { song -> song.tags.any { it in mood.tags } }
            if (pool.isNotEmpty()) return Pick(oneOf(pool), mood.label)
        }
        if (cleaned.isEmpty()) return Pick(oneOf(SONGS), null)
        return Pick(null, null)
    }

    /** "Heat Waves" for "heat waves", or null. */
    private fun namedSong(cleaned: String): Song? {
        if (cleaned.isEmpty()) return null
        val words = cleaned.split(' ').filter { it.length > 1 }
        if (words.isEmpty()) return null
        return SONGS.firstOrNull { song ->
            val text = (song.title + " " + song.artist).lowercase()
            words.all { text.contains(it) }
        }
    }

    private fun oneOf(pool: List<Song>): Song {
        val other = pool.filter { it.title != lastTitle }
        val pick = (if (other.isEmpty()) pool else other).random()
        lastTitle = pick.title
        return pick
    }

    /** Lowercase and without the filler and app words. */
    fun clean(query: String): String =
        query.lowercase()
            .replace(Regex("[^a-z0-9&'\\- ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .split(' ')
            .filter { it.isNotEmpty() && it !in FILLER }
            .joinToString(" ")

    private fun containsWord(text: String, word: String): Boolean =
        Regex("(^|\\s)" + Regex.escape(word) + "(\\s|$)").containsMatchIn(text)

    /** True for words that mean "just play something". */
    fun isAnyMusic(query: String): Boolean {
        val words = setOf(
            "", "music", "a song", "song", "songs", "something", "anything",
            "any song", "some music", "a tune", "tune", "the music"
        )
        return words.contains(query.trim().lowercase())
    }

    /** Every word of the query must appear in the title, the artist or the album. */
    fun match(tracks: List<Track>, query: String): List<Track> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.length > 1 }
        if (words.isEmpty()) return emptyList()
        return tracks.filter { track ->
            val text = (track.title + " " + track.artist + " " + track.album).lowercase()
            words.all { text.contains(it) }
        }
    }
}
