package com.meo.mediawidget

import android.media.session.PlaybackState

/**
 * Spul-Knöpfe −10 s / +30 s. Nur bei langen Titeln (Hörbücher, Podcasts,
 * Mitschnitte): bei Songs bleibt die Reihe aufgeräumt wie bisher.
 */
object Seek {
    const val BACK_MS = 10_000L
    const val FORWARD_MS = 30_000L

    /** Ab dieser Länge gilt ein Titel als Hörbuch/Podcast und bekommt Spul-Knöpfe. */
    const val LONG_FROM_MS = 10 * 60_000L

    fun offered(durationMs: Long, actions: Long): Boolean =
        durationMs >= LONG_FROM_MS && (actions and PlaybackState.ACTION_SEEK_TO) != 0L

    /**
     * Aktuelle Position: die Session meldet sie nur bei Zustandswechseln, dazwischen
     * läuft sie mit der Wiedergabe-Geschwindigkeit weiter.
     */
    fun currentPosition(positionMs: Long, lastUpdateMs: Long, speed: Float, playing: Boolean, nowMs: Long): Long {
        if (!playing || lastUpdateMs <= 0L) return positionMs
        return positionMs + ((nowMs - lastUpdateMs) * speed).toLong()
    }

    /** Ziel des Sprungs, nie vor den Anfang und nie hinter das Ende. */
    fun target(currentMs: Long, deltaMs: Long, durationMs: Long): Long {
        val end = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        return (currentMs + deltaMs).coerceIn(0L, end)
    }
}
