package app.tunecord.android

import android.util.Log

/** Thin Kotlin wrapper around the native bridge (tunecord_bridge.cpp). Call only from PresenceManager's worker thread. */
object DiscordBridge {
    var onResult: ((Boolean, String) -> Unit)? = null
    var loadError: String? = null
        private set

    val loaded: Boolean = try {
        System.loadLibrary("tunecord_bridge")
        true
    } catch (t: Throwable) {
        loadError = t.message
        Log.e("TuneCord", "native bridge failed to load", t)
        false
    }

    val hasSdk: Boolean get() = loaded && nativeHasSdk()

    @JvmStatic
    fun onNativeResult(ok: Boolean, message: String) {
        onResult?.invoke(ok, message)
    }

    external fun nativeHasSdk(): Boolean
    external fun nativeSetApplicationId(appId: Long)
    external fun nativeUpdate(type: Int, statusDisplay: Int, fields: Array<String?>, start: Long, end: Long)
    external fun nativeClear()
    external fun nativeRunCallbacks()
}
