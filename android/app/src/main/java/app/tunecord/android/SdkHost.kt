package app.tunecord.android

import android.app.Activity
import android.content.Context

/**
 * Discord's SDK talks to the Discord app by binding a service through
 * DiscordSocialSdkInit.getEngineActivity(). A real Activity would stop that
 * binding as soon as the TuneCord screen closes, so we hand the SDK this
 * never-shown stand-in that only wraps the application context. That keeps
 * the status updating while TuneCord runs in the background.
 */
class SdkHost private constructor() : Activity() {
    private fun attach(context: Context) = attachBaseContext(context)

    companion object {
        @Volatile private var installed = false

        /** Returns null on success, or the error. Safe to call more than once. */
        fun install(context: Context): String? {
            if (installed) return null
            if (!BuildConfig.HAS_DISCORD_SDK) return "no SDK"
            return try {
                val host = SdkHost().apply { attach(context.applicationContext) }
                setEngineActivity(host)
                installed = true
                null
            } catch (t: Throwable) {
                "${t.javaClass.simpleName}: ${t.message}"
            }
        }

        /** Fallback: give the SDK the real screen (works while it's open). */
        fun installFallback(activity: Activity): String? {
            if (installed || !BuildConfig.HAS_DISCORD_SDK) return null
            return try {
                setEngineActivity(activity)
                null
            } catch (t: Throwable) {
                "${t.javaClass.simpleName}: ${t.message}"
            }
        }

        private fun setEngineActivity(a: Activity) {
            val cls = Class.forName("com.discord.socialsdk.DiscordSocialSdkInit")
            try {
                cls.getMethod("setEngineActivity", Activity::class.java).invoke(null, a)
            } catch (e: java.lang.reflect.InvocationTargetException) {
                throw e.cause ?: e
            }
        }
    }
}
