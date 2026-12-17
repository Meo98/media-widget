package com.meo.mediawidget

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.service.notification.NotificationListenerService
import android.util.Log

/**
 * Required for MediaSessionManager.getActiveSessions() permission AND
 * acts as the lifecycle host for MediaSessionTracker — the tracker
 * starts when Android binds us (permission granted, post-boot, etc.)
 * and stops on unbind.
 */
class NotifListener : NotificationListenerService() {

    /** Hell/Dunkel-Wechsel: die Stilfarben werden beim Zeichnen gewählt, also neu zeichnen. */
    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) = MediaWidgetProvider.requestUpdate(ctx)
    }
    private var receiverRegistered = false

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        MediaSessionTracker.start(this)
        if (!receiverRegistered) {
            registerReceiver(configReceiver, IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED))
            receiverRegistered = true
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (instance === this) instance = null
        MediaSessionTracker.stop()
        if (receiverRegistered) {
            unregisterReceiver(configReceiver)
            receiverRegistered = false
        }
    }

    enum class Transport { PLAY_PAUSE, NEXT, PREV }

    companion object {
        private const val TAG = "MediaWidget"

        @Volatile
        private var instance: NotifListener? = null

        /**
         * Löst den passenden Knopf der Medien-Benachrichtigung einer App aus (wie ein
         * Tipp darauf). Für Apps wie Sonos, deren Session transportControls und
         * Medientasten ignoriert. Gibt true zurück, wenn ein Knopf ausgelöst wurde.
         */
        fun fireTransport(pkg: String, kind: Transport, playing: Boolean): Boolean {
            val svc = instance ?: return false
            val notifications = try { svc.activeNotifications } catch (_: Throwable) { return false }
            for (sbn in notifications) {
                if (sbn.packageName != pkg) continue
                val n = sbn.notification
                val isMedia = n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                    n.category == Notification.CATEGORY_TRANSPORT
                if (!isMedia) continue
                val actions = n.actions ?: continue
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "notif actions for $pkg: " + actions.joinToString { "'${it.title}'" })
                }
                val action = pick(actions, kind, playing) ?: continue
                val pi = action.actionIntent ?: continue
                return try { pi.send(); true } catch (_: PendingIntent.CanceledException) { false }
            }
            return false
        }

        private fun pick(actions: Array<Notification.Action>, kind: Transport, playing: Boolean): Notification.Action? {
            fun title(a: Notification.Action) = a.title?.toString()?.lowercase().orEmpty()
            fun isPrev(t: String) = "prev" in t || "back" in t || "rewind" in t
            fun isNext(t: String) = !isPrev(t) && ("next" in t || "forward" in t || "skip" in t)
            val byTitle = when (kind) {
                Transport.PLAY_PAUSE -> actions.firstOrNull {
                    val t = title(it)
                    if (playing) "pause" in t || "stop" in t else "play" in t && "list" !in t
                }
                Transport.NEXT -> actions.firstOrNull { isNext(title(it)) }
                Transport.PREV -> actions.firstOrNull { isPrev(title(it)) }
            }
            if (byTitle != null) return byTitle
            // Ohne lesbare Titel: übliche Reihenfolge Zurück, Play/Pause, Weiter
            if (actions.size < 3) return null
            return when (kind) {
                Transport.PREV -> actions[0]
                Transport.PLAY_PAUSE -> actions[1]
                Transport.NEXT -> actions[2]
            }
        }
    }
}
