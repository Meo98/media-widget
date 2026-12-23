package com.meo.mediawidget

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekTest {

    private val seekable = PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_PLAY_PAUSE

    @Test
    fun `only long titles of apps that can seek get the buttons`() {
        assertFalse(Seek.offered(4 * 60_000L, seekable))            // Song
        assertTrue(Seek.offered(45 * 60_000L, seekable))            // Podcast
        assertFalse(Seek.offered(45 * 60_000L, PlaybackState.ACTION_PLAY_PAUSE))
        assertFalse(Seek.offered(0L, seekable))                     // Livestream ohne Länge
    }

    @Test
    fun `position runs on while playing`() {
        assertEquals(70_000L, Seek.currentPosition(60_000L, 1_000L, 1f, true, 11_000L))
        assertEquals(80_000L, Seek.currentPosition(60_000L, 1_000L, 2f, true, 11_000L))
        assertEquals(60_000L, Seek.currentPosition(60_000L, 1_000L, 1f, false, 11_000L))
    }

    @Test
    fun `target stays inside the title`() {
        assertEquals(0L, Seek.target(4_000L, -Seek.BACK_MS, 600_000L))
        assertEquals(600_000L, Seek.target(590_000L, Seek.FORWARD_MS, 600_000L))
        assertEquals(130_000L, Seek.target(100_000L, Seek.FORWARD_MS, 0L))
    }
}
