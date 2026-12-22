package com.meo.mediawidget

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class BlurHelperTest {

    private fun naivePass(src: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean): IntArray {
        val dst = IntArray(src.size)
        val n = 2 * r + 1
        for (y in 0 until h) for (x in 0 until w) {
            var red = 0; var green = 0; var blue = 0
            for (k in -r..r) {
                val sx = if (horizontal) (x + k).coerceIn(0, w - 1) else x
                val sy = if (horizontal) y else (y + k).coerceIn(0, h - 1)
                val c = src[sy * w + sx]
                red += (c shr 16) and 0xFF; green += (c shr 8) and 0xFF; blue += c and 0xFF
            }
            dst[y * w + x] = (0xFF shl 24) or ((red / n) shl 16) or ((green / n) shl 8) or (blue / n)
        }
        return dst
    }

    @Test fun `sliding-window blur matches naive box blur identically`() {
        val w = 16
        val h = 12
        val r = 4
        val src = IntArray(w * h) { i ->
            val red = (i * 37) and 0xFF
            val green = (i * 91) and 0xFF
            val blue = (i * 17) and 0xFF
            (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
        }
        val horiz = IntArray(src.size)
        val vert = IntArray(src.size)
        BlurHelper.pass(src, horiz, w, h, r, horizontal = true)
        assertArrayEquals(naivePass(src, w, h, r, horizontal = true), horiz)
        BlurHelper.pass(horiz, vert, w, h, r, horizontal = false)
        assertArrayEquals(naivePass(naivePass(src, w, h, r, true), w, h, r, false), vert)
    }

    @Test fun `blurForGlass returns opaque 288x288 bitmap without recycling source`() {
        val src = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        val out = BlurHelper.blurForGlass(src)
        assertFalse(src.isRecycled)
        assertEquals(288, out.width)
        assertEquals(288, out.height)
        assertEquals(255, Color.alpha(out.getPixel(144, 144)))
    }
}
