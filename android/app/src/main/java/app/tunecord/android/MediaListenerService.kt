package app.tunecord.android

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import android.service.notification.NotificationListenerService

/**
 * Android only lets apps read other apps' "now playing" (media sessions) when the
 * user grants Notification access. That's the only reason this is a notification
 * listener: TuneCord never reads your notifications themselves.
 */
class MediaListenerService : NotificationListenerService() {
    private var msm: MediaSessionManager? = null
    private val controllers = LinkedHashMap<MediaSession.Token, MediaController>()
    private val callbacks = HashMap<MediaSession.Token, MediaController.Callback>()
    private val main = Handler(Looper.getMainLooper())
    private var lastActivePkg: String? = null
    private var currentController: MediaController? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> setControllers(list ?: emptyList()) }

    override fun onListenerConnected() {
        super.onListenerConnected()
        PresenceManager.init(applicationContext)
        PresenceManager.log("Got access to media sessions")
        val m = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        msm = m
        val me = ComponentName(this, MediaListenerService::class.java)
        try {
            m.addOnActiveSessionsChangedListener(sessionsListener, me, main)
            setControllers(m.getActiveSessions(me))
        } catch (e: SecurityException) {
            PresenceManager.log("No permission to read media sessions: ${e.message}")
        }
        PresenceManager.controlHandler = { action -> control(action) }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        msm?.removeOnActiveSessionsChangedListener(sessionsListener)
        setControllers(emptyList())
        PresenceManager.controlHandler = null
        PresenceManager.log("Lost access to media sessions")
    }

    private fun setControllers(list: List<MediaController>) {
        val wanted = list.associateBy { it.sessionToken }
        for ((k, c) in controllers.toMap()) {
            if (k !in wanted) {
                callbacks.remove(k)?.let { c.unregisterCallback(it) }
                controllers.remove(k)
            }
        }
        for ((k, c) in wanted) {
            if (k in controllers) continue
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
                override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
                override fun onSessionDestroyed() { setControllers(controllers.values.filter { it !== c }) }
            }
            c.registerCallback(cb, main)
            controllers[k] = c
            callbacks[k] = cb
        }
        publish()
    }

    private fun label(pkg: String): String? = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun toTrack(c: MediaController): Track? {
        val pkg = c.packageName
        if (pkg in Players.ignored || pkg == packageName) return null
        val md = c.metadata ?: return null
        val st = c.playbackState
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return null
        if (title.isBlank()) return null
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val playing = st?.state == PlaybackState.STATE_PLAYING || st?.state == PlaybackState.STATE_BUFFERING
        var pos = st?.position ?: 0L
        if (st != null && playing && st.lastPositionUpdateTime > 0) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        val player = Players.name(pkg, label(pkg))
        return Track(
            packageName = pkg,
            player = player,
            title = title,
            artist = artist,
            album = md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "",
            durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
            positionMs = pos.coerceAtLeast(0),
            positionAt = System.currentTimeMillis(),
            playing = playing,
        )
    }

    private fun publish() {
        val settings = Settings(this)
        val blocked = settings.blockedPlayers
        val pairs = controllers.values.mapNotNull { c -> toTrack(c)?.let { it to c } }
        val visible = pairs.filter { it.first.player !in blocked }
        // the player that's actually playing wins; stick with the last one if several play
        val playing = visible.filter { it.first.playing }
        val chosen = playing.firstOrNull { it.first.packageName == lastActivePkg }
            ?: playing.firstOrNull()
            ?: visible.firstOrNull { it.first.packageName == lastActivePkg }
            ?: visible.firstOrNull()
        lastActivePkg = chosen?.first?.packageName ?: lastActivePkg
        currentController = chosen?.second
        val bmp: Bitmap? = chosen?.second?.metadata?.let {
            it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
        }
        PresenceManager.update(pairs.map { it.first }, chosen?.first, bmp)
    }

    private fun control(action: String) {
        main.post {
            val tc = currentController?.transportControls ?: return@post
            when (action) {
                "playpause" -> if (currentController?.playbackState?.state == PlaybackState.STATE_PLAYING) tc.pause() else tc.play()
                "next" -> tc.skipToNext()
                "previous" -> tc.skipToPrevious()
            }
        }
    }

    companion object {
        fun hasAccess(context: Context): Boolean {
            val flat = SystemSettings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, MediaListenerService::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        fun rebind(context: Context) {
            requestRebind(ComponentName(context, MediaListenerService::class.java))
        }
    }
}
