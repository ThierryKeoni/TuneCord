package app.tunecord.android

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as SystemSettings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.materialswitch.MaterialSwitch

class MainActivity : AppCompatActivity() {
    private lateinit var settings: Settings
    private val main = Handler(Looper.getMainLooper())
    private var lastPlayers: List<String> = emptyList()

    private val statusListener: (PresenceManager.Status) -> Unit = { render(it) }
    private val logTick = object : Runnable {
        override fun run() {
            findViewById<TextView>(R.id.tvLog).text = PresenceManager.logText().lines().takeLast(25).joinToString("\n")
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = Settings(this)
        initDiscordSdk()
        PresenceManager.init(applicationContext)

        findViewById<Button>(R.id.btnGetDiscord).setOnClickListener { openStore("com.discord") }
        findViewById<Button>(R.id.btnAccess).setOnClickListener { openAccessSettings() }
        findViewById<Button>(R.id.btnPrev).setOnClickListener { PresenceManager.control("previous") }
        findViewById<Button>(R.id.btnPlay).setOnClickListener { PresenceManager.control("playpause") }
        findViewById<Button>(R.id.btnNext).setOnClickListener { PresenceManager.control("next") }
        findViewById<Button>(R.id.btnTest).setOnClickListener {
            if (!DiscordBridge.hasSdk) toast("This build can't talk to Discord (no SDK)")
            else { PresenceManager.sendTest(); toast("Test song sent — check your profile in Discord") }
        }

        val sw = findViewById<MaterialSwitch>(R.id.swEnabled)
        sw.isChecked = settings.enabled
        sw.setOnCheckedChangeListener { _, on -> settings.enabled = on; PresenceManager.settingsChanged() }

        spinner(R.id.spType, listOf("listening" to "Listening to…", "playing" to "Playing…"), settings.activityType) { settings.activityType = it }
        spinner(R.id.spStatusLine, listOf("artist" to "Artist", "title" to "Song", "app" to "Player name"), settings.statusLine) { settings.statusLine = it }
        spinner(R.id.spTime, listOf("progress" to "Progress bar", "elapsed" to "Elapsed time", "none" to "No time"), settings.timestamps) { settings.timestamps = it }
        spinner(R.id.spPaused, listOf("show" to "Show as paused", "hide" to "Hide"), settings.paused) { settings.paused = it }
        val buttons = listOf(
            "none" to "No button", "source" to "Open in the player I use", "spotify" to "Listen on Spotify",
            "appleMusic" to "Listen on Apple Music", "youtubeMusic" to "Listen on YouTube Music", "tidal" to "Listen on TIDAL",
            "soundcloud" to "Listen on SoundCloud", "deezer" to "Listen on Deezer", "youtube" to "Watch on YouTube",
        )
        spinner(R.id.spButton1, buttons, settings.button1) { settings.button1 = it }
        spinner(R.id.spButton2, buttons, settings.button2) { settings.button2 = it }

        val hide = findViewById<EditText>(R.id.etHideList)
        hide.setText(settings.hideList.joinToString("\n"))
        hide.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                settings.hideList = s.toString().split('\n')
                PresenceManager.settingsChanged()
            }
        })

        val id = findViewById<EditText>(R.id.etClientId)
        id.setText(settings.clientId)
        id.hint = "Built-in ($BUILTIN_CLIENT_ID)"
        findViewById<Button>(R.id.btnSaveId).setOnClickListener {
            val v = id.text.toString().filter { it.isDigit() }
            if (v.isNotEmpty() && v.length !in 17..20) { toast("An Application ID has 17–20 digits"); return@setOnClickListener }
            settings.clientId = v
            PresenceManager.settingsChanged()
            toast(if (v.isEmpty()) "Using the built-in application" else "Saved")
        }

        findViewById<TextView>(R.id.tvVersion).text =
            "TuneCord ${BuildConfig.VERSION_NAME} for Android · ${if (BuildConfig.HAS_DISCORD_SDK) "Discord SDK included" else "built without Discord SDK"}"
    }

    /** Discord's SDK needs the app's activity once (for its Android context). */
    private fun initDiscordSdk() {
        if (!BuildConfig.HAS_DISCORD_SDK) return
        try {
            val cls = Class.forName("com.discord.socialsdk.DiscordSocialSdkInit")
            cls.getMethod("setEngineActivity", android.app.Activity::class.java).invoke(null, this)
        } catch (t: Throwable) {
            PresenceManager.log("Discord SDK init failed: ${t.cause?.message ?: t.message}")
        }
    }

    override fun onResume() {
        super.onResume()
        renderSetup()
        if (MediaListenerService.hasAccess(this)) MediaListenerService.rebind(this)
        PresenceManager.addListener(statusListener)
        main.post(logTick)
    }

    override fun onPause() {
        super.onPause()
        PresenceManager.removeListener(statusListener)
        main.removeCallbacks(logTick)
    }

    private fun discordInstalled(): Boolean = try {
        packageManager.getPackageInfo("com.discord", 0); true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun renderSetup() {
        val discord = discordInstalled()
        val access = MediaListenerService.hasAccess(this)
        findViewById<TextView>(R.id.tvDiscordState).text = if (discord) "✅  Discord app installed" else "❌  Discord app not installed"
        findViewById<Button>(R.id.btnGetDiscord).visibility = if (discord) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.tvAccessState).text = if (access) "✅  Can see what's playing" else "❌  Needs access to see what's playing"
        findViewById<Button>(R.id.btnAccess).visibility = if (access) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.tvSetupHint).text = when {
            !BuildConfig.HAS_DISCORD_SDK -> "⚠ This version was built without Discord's SDK, so it can't update your status."
            !discord -> "Install Discord and sign in. TuneCord sends your status through the Discord app — no extra login."
            !access -> "Android only shows other apps' music to apps with Notification access. TuneCord only uses it to see the song, never your notifications."
            else -> "All set. Play music in Spotify, TIDAL, SoundCloud, Apple Music or another app. On a Chromebook use the Android apps — music in the Chrome browser isn't visible to Android apps."
        }
        findViewById<View>(R.id.setupCard).visibility = View.VISIBLE
    }

    private fun render(s: PresenceManager.Status) {
        val t = s.track
        findViewById<TextView>(R.id.tvTitle).text = t?.title ?: "Nothing playing"
        findViewById<TextView>(R.id.tvArtist).text = t?.let { listOf(it.artist, it.album).filter { x -> x.isNotBlank() }.joinToString(" · ") } ?: "Start a song in a music app"
        findViewById<TextView>(R.id.tvPlayer).text = t?.let { "${if (it.playing) "Playing" else "Paused"} on ${it.player}" } ?: ""
        val cover = findViewById<ImageView>(R.id.ivCover)
        if (s.art != null) cover.setImageBitmap(s.art) else cover.setImageDrawable(null)

        val l = s.lines
        findViewById<TextView>(R.id.tvPrevHeader).text = l.getOrNull(0) ?: if (settings.enabled) "Nothing shown" else "Status off"
        findViewById<TextView>(R.id.tvPrevDetails).text = l.getOrNull(1) ?: ""
        findViewById<TextView>(R.id.tvPrevState).text = l.getOrNull(2) ?: ""
        findViewById<TextView>(R.id.tvPrevAlbum).text = l.getOrNull(3) ?: ""
        val msg = findViewById<TextView>(R.id.tvDiscordMsg)
        msg.text = when {
            !settings.enabled -> "Status is off."
            !BuildConfig.HAS_DISCORD_SDK -> "Preview only — this build has no Discord SDK."
            s.discordOk == false -> "⚠ Discord: ${s.discordMessage}"
            s.live && s.discordOk == true -> "✅ Live on your Discord profile."
            s.live -> "Sent to Discord…"
            else -> "Nothing shown right now."
        }
        msg.setTextColor(ContextCompat.getColor(this, if (s.discordOk == false) R.color.warn else R.color.dim))

        findViewById<TextView>(R.id.tvPlayers).text =
            if (s.players.isEmpty()) "No music apps found yet."
            else s.players.joinToString("\n") { "${it.player}: ${if (it.playing) "▶" else "⏸"} ${it.title}" }
        renderPlayerToggles(s.players.map { it.player })
    }

    private fun renderPlayerToggles(names: List<String>) {
        val all = (names + settings.blockedPlayers).distinct().sorted()
        if (all == lastPlayers) return
        lastPlayers = all
        val box = findViewById<LinearLayout>(R.id.playerToggles)
        box.removeAllViews()
        for (n in all) {
            val row = MaterialSwitch(this)
            row.text = "Show $n on Discord"
            row.setTextColor(ContextCompat.getColor(this, R.color.fg))
            row.isChecked = n !in settings.blockedPlayers
            row.setOnCheckedChangeListener { _, on ->
                settings.blockedPlayers = if (on) settings.blockedPlayers - n else settings.blockedPlayers + n
                lastPlayers = emptyList()
                MediaListenerService.rebind(this)
                PresenceManager.settingsChanged()
            }
            box.addView(row)
        }
    }

    private fun spinner(id: Int, options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
        val sp = findViewById<Spinner>(id)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, options.map { it.second })
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sp.adapter = adapter
        sp.setSelection(options.indexOfFirst { it.first == current }.coerceAtLeast(0), false)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, rowId: Long) {
                (view as? TextView)?.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.fg))
                val v = options[pos].first
                onPick(v)
                PresenceManager.settingsChanged()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun openAccessSettings() {
        val me = ComponentName(this, MediaListenerService::class.java)
        val detail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(SystemSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString())
        else null
        try {
            startActivity(detail ?: Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun openStore(pkg: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")))
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
