package app.tunecord.android

/** What a music app is playing right now. */
data class Track(
    val packageName: String,
    val player: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val positionMs: Long,
    val positionAt: Long,       // System.currentTimeMillis() when positionMs was true
    val playing: Boolean,
) {
    val key: String get() = "${artist.lowercase()}|${title.lowercase()}"
    fun positionNow(now: Long = System.currentTimeMillis()): Long {
        val p = if (playing) positionMs + (now - positionAt) else positionMs
        return if (durationMs > 0) p.coerceAtMost(durationMs) else p
    }
}

object Players {
    private val names = mapOf(
        "com.spotify.music" to "Spotify",
        "com.aspiro.tidal" to "TIDAL",
        "com.apple.android.music" to "Apple Music",
        "com.soundcloud.android" to "SoundCloud",
        "deezer.android.app" to "Deezer",
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.google.android.youtube" to "YouTube",
        "com.amazon.mp3" to "Amazon Music",
        "com.pandora.android" to "Pandora",
        "com.qobuz.music" to "Qobuz",
        "com.bandcamp.android" to "Bandcamp",
        "org.videolan.vlc" to "VLC",
        "com.maxmpz.audioplayer" to "Poweramp",
        "com.android.chrome" to "Chrome",
    )

    /** Apps that are not music (video calls, Discord itself…) are ignored. */
    val ignored = setOf("com.discord", "com.google.android.apps.meetings", "com.zhiliaoapp.musically")

    fun name(pkg: String, label: String?): String = names[pkg] ?: label ?: pkg.substringAfterLast('.')

    /** Settings keys used for the "Open in …" button. */
    fun serviceKey(player: String): String? = when (player) {
        "Spotify" -> "spotify"
        "Apple Music" -> "appleMusic"
        "TIDAL" -> "tidal"
        "SoundCloud" -> "soundcloud"
        "Deezer" -> "deezer"
        "YouTube Music" -> "youtubeMusic"
        "YouTube" -> "youtube"
        else -> null
    }
}

object Links {
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private val search = mapOf<String, (String) -> String>(
        "spotify" to { q -> "https://open.spotify.com/search/$q" },
        "appleMusic" to { q -> "https://music.apple.com/search?term=$q" },
        "youtubeMusic" to { q -> "https://music.youtube.com/search?q=$q" },
        "tidal" to { q -> "https://tidal.com/search?q=$q" },
        "soundcloud" to { q -> "https://soundcloud.com/search?q=$q" },
        "deezer" to { q -> "https://www.deezer.com/search/$q" },
        "youtube" to { q -> "https://www.youtube.com/results?search_query=$q" },
    )
    val labels = mapOf(
        "spotify" to "Spotify", "appleMusic" to "Apple Music", "youtubeMusic" to "YouTube Music",
        "tidal" to "TIDAL", "soundcloud" to "SoundCloud", "deezer" to "Deezer", "youtube" to "YouTube",
    )

    fun song(service: String, t: Track): String? =
        search[service]?.invoke(enc(listOf(t.title, t.artist).filter { it.isNotBlank() }.joinToString(" ")))

    fun artist(t: Track): String? {
        if (t.artist.isBlank()) return null
        val svc = Players.serviceKey(t.player) ?: "spotify"
        return search[svc]?.invoke(enc(t.artist))
    }

    /** "Open in <the app you use>" — falls back to Spotify search for unknown players. */
    fun source(t: Track): Pair<String, String> {
        val svc = Players.serviceKey(t.player) ?: "spotify"
        return labels.getValue(svc) to song(svc, t)!!
    }
}
