package com.meo.mediawidget

import android.app.Notification
import com.meo.mediawidget.NotifListener.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric, weil Notification.Action im reinen JVM-Test nur als Stub vorliegt.
@RunWith(RobolectricTestRunner::class)
class NotifButtonPickTest {

    private fun actions(vararg titles: String): Array<Notification.Action> =
        titles.map { @Suppress("DEPRECATION") Notification.Action.Builder(0, it, null).build() }.toTypedArray()

    private fun pick(
        a: Array<Notification.Action>, kind: Transport, playing: Boolean = false, compact: IntArray? = null
    ) = NotifListener.pick(a, compact, kind, playing)?.title?.toString()

    private val sonos = actions("Previous", "Pause", "Next")

    @Test fun `play-pause while playing picks Pause`() =
        assertEquals("Pause", pick(sonos, Transport.PLAY_PAUSE, playing = true))

    @Test fun `next and previous are matched by title`() {
        assertEquals("Next", pick(sonos, Transport.NEXT))
        assertEquals("Previous", pick(sonos, Transport.PREV))
    }

    @Test fun `Pause wins over Stop when both are shown`() =
        assertEquals("Pause", pick(actions("Stop", "Previous", "Pause", "Next"), Transport.PLAY_PAUSE, playing = true))

    @Test fun `Stop is used when there is no Pause`() =
        assertEquals("Stop", pick(actions("Previous", "Stop", "Next"), Transport.PLAY_PAUSE, playing = true))

    @Test fun `Play does not match Playlist`() =
        assertEquals("Play", pick(actions("Add to playlist", "Play", "Next"), Transport.PLAY_PAUSE))

    @Test fun `skip back counts as previous, not next`() {
        val a = actions("Skip back", "Play", "Skip forward")
        assertEquals("Skip back", pick(a, Transport.PREV))
        assertEquals("Skip forward", pick(a, Transport.NEXT))
    }

    @Test fun `unknown titles fall back to the compact actions`() {
        val a = actions("Daumen", "Zurück", "Wiedergabe", "Weiter", "Mehr")
        val compact = intArrayOf(1, 2, 3)
        assertEquals("Zurück", pick(a, Transport.PREV, compact = compact))
        assertEquals("Wiedergabe", pick(a, Transport.PLAY_PAUSE, compact = compact))
        assertEquals("Weiter", pick(a, Transport.NEXT, compact = compact))
    }

    @Test fun `without compact actions the first three buttons are used`() =
        assertEquals("Weiter", pick(actions("Zurück", "Wiedergabe", "Weiter"), Transport.NEXT))

    @Test fun `out-of-range compact indices are ignored`() =
        assertEquals("Weiter", pick(actions("Zurück", "Wiedergabe", "Weiter"), Transport.NEXT, compact = intArrayOf(0, 1, 7)))

    @Test fun `fewer than three unknown buttons picks nothing`() =
        assertNull(pick(actions("Eins", "Zwei"), Transport.NEXT))
}
