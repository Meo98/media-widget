package com.meo.mediawidget

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.annotation.VisibleForTesting
import java.util.Locale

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
        // Zugriff (wieder) da: Widgets zeigen sofort die Wiedergabe statt des Hinweises.
        MediaWidgetProvider.requestUpdate(this)
        if (!receiverRegistered) {
            registerReceiver(configReceiver, IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED))
            receiverRegistered = true
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        cleanup()
        // Manche Hersteller (OxygenOS, MIUI) trennen den Listener im Hintergrund.
        // Ist der Zugriff noch erteilt, bittet requestRebind Android, ihn wieder zu verbinden.
        try {
            requestRebind(ComponentName(this, NotifListener::class.java))
        } catch (_: RuntimeException) {}
        MediaWidgetProvider.requestUpdate(this)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        if (instance === this) instance = null
        MediaSessionTracker.stop()
        if (receiverRegistered) {
            try {
                unregisterReceiver(configReceiver)
            } catch (_: IllegalArgumentException) {
                // Already unregistered by the system during teardown.
            } finally {
                receiverRegistered = false
            }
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
            val notifications = try { svc.activeNotifications } catch (_: RuntimeException) { return false }
            for (sbn in notifications.orEmpty()) {
                if (sbn.packageName != pkg) continue
                val n = sbn.notification
                val extras = n.extras ?: continue
                val isMedia = extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                    n.category == Notification.CATEGORY_TRANSPORT
                if (!isMedia) continue
                val actions = n.actions ?: continue
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "notif actions for $pkg: " + actions.joinToString { "'${it.title}'" })
                }
                val pi = pick(actions, extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS), kind, playing)
                    ?.actionIntent ?: continue
                return try { pi.send(); true } catch (_: PendingIntent.CanceledException) { false }
            }
            return false
        }

        @VisibleForTesting
        internal fun pick(
            actions: Array<Notification.Action>,
            compact: IntArray?,
            kind: Transport,
            playing: Boolean,
        ): Notification.Action? {
            val titles = actions.map { it.title?.toString()?.lowercase(Locale.ROOT).orEmpty() }
            fun first(match: (String) -> Boolean) = titles.indexOfFirst(match).takeIf { it >= 0 }?.let { actions[it] }
            fun isPrev(t: String) = "prev" in t || "back" in t || "rewind" in t
            fun isNext(t: String) = !isPrev(t) && ("next" in t || "forward" in t || "skip" in t)

            val byTitle = when (kind) {
                // Pause vor Stop: manche Apps zeigen beide, Stop beendet die Wiedergabe ganz.
                Transport.PLAY_PAUSE ->
                    if (playing) first { "pause" in it } ?: first { "stop" in it }
                    else first { "play" in it && "list" !in it }
                Transport.NEXT -> first(::isNext)
                Transport.PREV -> first(::isPrev)
            }
            if (byTitle != null) return byTitle

            // Ohne passende Titel (z. B. andere Sprache): die kompakte Ansicht der
            // Benachrichtigung ist fast immer Zurück, Play/Pause, Weiter; sonst die
            // ersten drei Knöpfe in derselben Reihenfolge.
            val order = compact?.takeIf { it.size == 3 && it.all { i -> i in actions.indices } }
                ?: if (actions.size >= 3) intArrayOf(0, 1, 2) else return null
            return actions[when (kind) {
                Transport.PREV -> order[0]
                Transport.PLAY_PAUSE -> order[1]
                Transport.NEXT -> order[2]
            }]
        }
    }
}
