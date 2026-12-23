package com.meo.mediawidget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings

/**
 * Kapselt den Zugriff auf die aktiven Media-Sessions des Geräts. Ohne
 * aktivierten Notification-Listener verweigert Android den Zugriff
 * (SecurityException) — dann liefern alle Funktionen leere Ergebnisse.
 */
object MediaState {

    fun listenerEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val expected = ComponentName(context, NotifListener::class.java).flattenToString()
        return flat.split(":").any { it == expected }
    }

    /**
     * Öffnet direkt die Zugriffs-Einstellung dieser App (Android 11+ kennt die
     * Detailseite); manche Hersteller haben sie nicht, dann die Liste aller Listener.
     */
    fun listenerSettingsIntent(context: Context): Intent {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(context, NotifListener::class.java).flattenToString()
            )
        val intent = if (detail.resolveActivity(context.packageManager) != null) detail
        else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Alle aktiven Sessions, ungefiltert. Leer, wenn die Berechtigung fehlt. */
    fun rawSessions(context: Context): List<MediaController> {
        if (!listenerEnabled(context)) return emptyList()
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE)
            as? MediaSessionManager ?: return emptyList()
        return try {
            msm.getActiveSessions(ComponentName(context, NotifListener::class.java))
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    /**
     * Die Sessions, die ins Widget gehören: keine Anrufe, keine ausgeblendeten
     * Apps, nur solche mit Titel. Spielende zuerst, pro App ein Eintrag.
     */
    fun mediaSessions(context: Context, visibility: Map<String, Boolean>): List<MediaController> {
        val media = rawSessions(context).filter { c ->
            SessionFilter.isMedia(
                SessionInfo(
                    pkg = c.packageName,
                    usage = c.playbackInfo?.audioAttributes?.usage,
                    hasTitle = c.metadata.hasTitle()
                ),
                visibility
            )
        }
        val sorted = media.sortedByDescending { c ->
            when (c.playbackState?.state) {
                PlaybackState.STATE_PLAYING -> 2
                PlaybackState.STATE_PAUSED -> 1
                else -> 0
            }
        }
        val seen = mutableSetOf<String>()
        return sorted.filter { seen.add(it.packageName) }
    }

    fun isPlaying(context: Context, pkg: String): Boolean =
        rawSessions(context).any { it.packageName == pkg && it.playbackState?.state == PlaybackState.STATE_PLAYING }

    private fun MediaMetadata?.hasTitle(): Boolean =
        !(this?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: this?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)).isNullOrBlank()
}
