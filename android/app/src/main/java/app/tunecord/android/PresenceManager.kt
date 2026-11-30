package app.tunecord.android

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Decides what Discord shows and sends it through the Social SDK.
 * Everything that touches the native bridge runs on one worker thread.
 */
object PresenceManager {
    data class Status(
        val track: Track?,
        val art: Bitmap?,
        val players: List<Track>,
        val discordOk: Boolean?,      // null = nothing sent yet
        val discordMessage: String,
        val lines: List<String>,      // preview: header, details, state, album
        val live: Boolean,
    )

    private lateinit var settings: Settings
    private val worker = HandlerThread("tunecord-discord").apply { start() }
    private val handler = Handler(worker.looper)
    private val main = Handler(Looper.getMainLooper())
    private val lookups = Executors.newSingleThreadExecutor()

    private var initialised = false
    @Volatile var sdkHostError: String? = null
        private set
    private var appIdSet: String? = null

    private var players: List<Track> = emptyList()
    private var current: Track? = null
    private var art: Bitmap? = null
    private var pausedSince = 0L
    private var anchor: Pair<String, Long>? = null
    private val covers = HashMap<String, CoverLookup.Result?>()
    private val pendingCovers = HashSet<String>()

    private var lastSentSig: String? = null
    private var lastSentAt = 0L
    private var discordOk: Boolean? = null
    private var discordMessage = "Waiting for music"
    private var live = false
    private var testUntil = 0L

    private val logLines = ArrayDeque<String>()
    private val listeners = mutableListOf<(Status) -> Unit>()
    @Volatile private var lastStatus: Status? = null

    private const val MIN_GAP_MS = 4100L   // Discord: 5 updates per 20 s

    fun init(context: Context) {
        if (initialised) return
        initialised = true
        settings = Settings(context.applicationContext)
        DiscordBridge.onResult = { ok, msg -> onDiscordResult(ok, msg) }
        // Give Discord's SDK its Android context before the first call (on the main thread).
        val app = context.applicationContext
        main.post {
            val err = SdkHost.install(app)
            if (err != null && err != "no SDK") log("Background mode unavailable ($err) — keep TuneCord open")
            sdkHostError = err
        }
        handler.post {
            log(
                when {
                    !DiscordBridge.loaded -> "Native bridge failed to load: ${DiscordBridge.loadError}"
                    !DiscordBridge.hasSdk -> "This build has no Discord SDK — it can't update Discord"
                    else -> "Discord SDK ready"
                }
            )
            pump()
        }
    }

    /** Runs the SDK's callbacks regularly and re-checks the activity once a second. */
    private fun pump() {
        if (DiscordBridge.loaded) DiscordBridge.nativeRunCallbacks()
        tickCounter++
        if (tickCounter % 5 == 0) recompute()
        handler.postDelayed(::pump, 200)
    }
    private var tickCounter = 0

    fun addListener(l: (Status) -> Unit) { synchronized(listeners) { listeners += l }; lastStatus?.let { s -> main.post { l(s) } } }
    fun removeListener(l: (Status) -> Unit) { synchronized(listeners) { listeners -= l } }
    fun logText(): String = synchronized(logLines) { logLines.joinToString("\n") }

    fun log(msg: String) {
        val line = "${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())}  $msg"
        synchronized(logLines) {
            logLines.addLast(line)
            while (logLines.size > 120) logLines.removeFirst()
        }
    }

    /** Called by MediaListenerService whenever a player changes. */
    fun update(allPlayers: List<Track>, chosen: Track?, cover: Bitmap?) {
        handler.post {
            val changedSong = chosen?.key != current?.key
            players = allPlayers
            current = chosen
            art = cover
            if (changedSong && chosen != null) log("Now ${if (chosen.playing) "playing" else "paused"}: ${chosen.title} — ${chosen.artist} (${chosen.player})")
            recompute()
        }
    }

    fun settingsChanged() = handler.post { lastSentSig = null; lastSentAt = 0; recompute() }

    fun sendTest() = handler.post {
        val now = System.currentTimeMillis()
        val t = Track("test", "TuneCord", "TuneCord test ✓", "M83", "Hurry Up, We're Dreaming", 243_000, 95_000, now, true)
        testUntil = now + 30_000
        lastSentAt = 0
        send(build(t, now, null, paused = false, hidden = false), "test")
        log("Sent a test song for 30 seconds")
    }

    private fun onDiscordResult(ok: Boolean, msg: String) {
        // called on the worker thread (inside nativeRunCallbacks)
        if (ok != discordOk || (!ok && msg != discordMessage)) log(if (ok) "Discord accepted the status" else "Discord: $msg")
        discordOk = ok
        discordMessage = if (ok) "Showing on Discord" else msg
        publish()
    }

    // -------------------------------------------------------------- activity

    private class Activity(
        val type: Int, val statusDisplay: Int, val fields: Array<String?>, val start: Long, val end: Long, val preview: List<String>,
    ) {
        val signature: String get() = "$type|$statusDisplay|${fields.joinToString("|")}|$start|$end"
    }

    private fun clip(s: String?, max: Int = 128): String? {
        val t = s?.trim().orEmpty()
        if (t.isEmpty()) return null
        var out = if (t.codePointCount(0, t.length) > max) t.substring(0, t.offsetByCodePoints(0, max - 1)) + "…" else t
        if (out.codePointCount(0, out.length) < 2) out += "⠀"  // Discord wants at least 2 characters
        return out
    }

    private fun httpsOrNull(u: String?, max: Int = 300) = u?.takeIf { it.startsWith("https://") && it.length <= max }

    private fun buttonFor(kind: String, t: Track): Pair<String, String>? = when (kind) {
        "none" -> null
        "source" -> Links.source(t).let { (label, url) -> "Open in $label".take(32) to url }
        else -> Links.song(kind, t)?.let { url -> "${if (kind == "youtube") "Watch" else "Listen"} on ${Links.labels[kind] ?: kind}".take(32) to url }
    }

    private fun build(t: Track, now: Long, cover: CoverLookup.Result?, paused: Boolean, hidden: Boolean): Activity {
        val type = if (settings.activityType == "playing") 0 else 2
        val name = t.player
        if (hidden) {
            val f = arrayOfNulls<String>(14)
            f[0] = clip("🎵 Listening to music")
            f[4] = ICON_BASE_URL + "logo.png"
            f[13] = name
            return Activity(type, 0, f, 0, 0, listOf("Listening to TuneCord", "🎵 Listening to music"))
        }
        val album = t.album.ifBlank { cover?.album.orEmpty() }
        val f = arrayOfNulls<String>(14)
        f[0] = clip(t.title) ?: "Music"
        f[1] = clip(t.artist)
        val (_, sourceUrl) = Links.source(t)
        f[2] = httpsOrNull(sourceUrl, 256)
        f[3] = if (f[1] != null) httpsOrNull(Links.artist(t), 256) else null
        f[4] = httpsOrNull(cover?.art) ?: (ICON_BASE_URL + "logo.png")
        f[5] = clip(album)
        f[6] = httpsOrNull(sourceUrl, 256)
        f[7] = ICON_BASE_URL + if (paused) "paused.png" else "playing.png"
        f[8] = clip("${if (paused) "Paused" else "Playing"} on ${t.player}")
        val buttons = listOf(settings.button1, settings.button2).mapNotNull { buttonFor(it, t) }.distinctBy { it.second }
        buttons.getOrNull(0)?.let { f[9] = it.first; f[10] = it.second }
        buttons.getOrNull(1)?.let { f[11] = it.first; f[12] = it.second }
        f[13] = name

        val statusDisplay = when (settings.statusLine) {
            "title" -> 2
            "app" -> 0
            else -> if (f[1] != null) 1 else 2
        }

        var start = 0L
        var end = 0L
        if (!paused && t.playing && settings.timestamps != "none") {
            val pos = t.positionNow(now)
            val s = now - pos
            start = anchor?.takeIf { it.first == t.key && kotlin.math.abs(it.second - s) < 3000 }?.second ?: s.also { anchor = t.key to it }
            val dur = if (t.durationMs > 0) t.durationMs else cover?.durationMs ?: 0
            if (settings.timestamps == "progress" && dur > 0) end = start + dur
        }
        val verb = if (type == 0) "Playing" else "Listening to"
        return Activity(type, statusDisplay, f, start, end, listOfNotNull("$verb TuneCord · on ${t.player}", f[0], f[1], f[5]))
    }

    private fun recompute() {
        if (!initialised) return
        val now = System.currentTimeMillis()
        if (testUntil > now) { publish(); return }
        testUntil = 0
        val t = current
        var activity: Activity? = null
        if (settings.enabled && t != null) {
            var paused = false
            if (!t.playing) {
                if (pausedSince == 0L) pausedSince = now
                paused = true
            } else pausedSince = 0L
            val hideBecausePaused = paused && (settings.paused == "hide" || now - pausedSince > 15 * 60_000)
            if (!hideBecausePaused) {
                val hidden = settings.hideList.any { w ->
                    "${t.title}\n${t.artist}\n${t.album}".lowercase().contains(w.lowercase())
                }
                activity = build(t, now, coverFor(t), paused, hidden)
            }
        }
        send(activity, "music")
        publish(activity)
    }

    private fun coverFor(t: Track): CoverLookup.Result? {
        val key = "${t.key}|${t.album.lowercase()}"
        if (covers.containsKey(key)) return covers[key]
        if (pendingCovers.add(key)) {
            lookups.execute {
                val r = CoverLookup.lookup(t)
                handler.post {
                    covers[key] = r
                    if (covers.size > 300) covers.clear()
                    pendingCovers.remove(key)
                    if (r == null) log("No matching album cover found for ${t.title} — showing the TuneCord logo")
                    recompute()
                }
            }
        }
        return null
    }

    private fun send(a: Activity?, why: String) {
        if (!DiscordBridge.hasSdk) { live = false; return }
        val wantId = settings.effectiveClientId
        if (appIdSet != wantId) {
            val id = wantId.toLongOrNull()
            if (id == null) { discordMessage = "Application ID is not a number"; return }
            DiscordBridge.nativeSetApplicationId(id)
            appIdSet = wantId
            lastSentSig = null
        }
        val sig = a?.signature ?: "clear"
        if (sig == lastSentSig) return
        val now = System.currentTimeMillis()
        val wait = lastSentAt + MIN_GAP_MS - now
        if (wait > 0) return   // pump() retries in ≤ 1 s; latest state wins
        if (a == null) {
            DiscordBridge.nativeClear()
            log("Cleared the Discord status")
            live = false
        } else {
            DiscordBridge.nativeUpdate(a.type, a.statusDisplay, a.fields, a.start, a.end)
            live = true
            if (why == "music") log("Discord → ${a.fields[0]}${a.fields[1]?.let { " · $it" } ?: ""}")
        }
        lastSentSig = sig
        lastSentAt = now
    }

    private var lastPreview: List<String> = emptyList()
    private fun publish(a: Activity? = null) {
        if (a != null || current == null || !settings.enabled) lastPreview = a?.preview ?: emptyList()
        val s = Status(current, art, players, discordOk, discordMessage, lastPreview, live && settings.enabled)
        lastStatus = s
        val copy = synchronized(listeners) { listeners.toList() }
        main.post { copy.forEach { it(s) } }
    }

    // -------------------------------------------------------------- controls (from the UI)
    var controlHandler: ((String) -> Unit)? = null
    fun control(action: String) = controlHandler?.invoke(action)
}
