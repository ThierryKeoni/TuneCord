package app.tunecord.android

import android.content.Context
import android.content.SharedPreferences

/** The Discord application TuneCord shows up as. Same one as the desktop app. */
const val BUILTIN_CLIENT_ID = "1575102298840109157"
const val ICON_BASE_URL = "https://raw.githubusercontent.com/ThierryKeoni/TuneCord/main/assets/presence/"

class Settings(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("tunecord", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = p.getBoolean("enabled", true)
        set(v) = p.edit().putBoolean("enabled", v).apply()

    var clientId: String
        get() = p.getString("clientId", "") ?: ""
        set(v) = p.edit().putString("clientId", v.filter { it.isDigit() }).apply()

    val effectiveClientId: String get() = clientId.ifBlank { BUILTIN_CLIENT_ID }

    /** "listening" | "playing" */
    var activityType: String
        get() = p.getString("activityType", "listening") ?: "listening"
        set(v) = p.edit().putString("activityType", v).apply()

    /** What the member list shows: "artist" | "title" | "app" */
    var statusLine: String
        get() = p.getString("statusLine", "artist") ?: "artist"
        set(v) = p.edit().putString("statusLine", v).apply()

    /** "progress" | "elapsed" | "none" */
    var timestamps: String
        get() = p.getString("timestamps", "progress") ?: "progress"
        set(v) = p.edit().putString("timestamps", v).apply()

    /** "show" | "hide" */
    var paused: String
        get() = p.getString("paused", "show") ?: "show"
        set(v) = p.edit().putString("paused", v).apply()

    /** "none" | "source" | "spotify" | "appleMusic" | … */
    var button1: String
        get() = p.getString("button1", "source") ?: "source"
        set(v) = p.edit().putString("button1", v).apply()

    var button2: String
        get() = p.getString("button2", "none") ?: "none"
        set(v) = p.edit().putString("button2", v).apply()

    var hideList: List<String>
        get() = (p.getString("hideList", "") ?: "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = p.edit().putString("hideList", v.joinToString("\n")).apply()

    var blockedPlayers: Set<String>
        get() = p.getStringSet("blocked", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("blocked", v).apply()
}
