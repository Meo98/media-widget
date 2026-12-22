package com.meo.mediawidget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.core.graphics.scale

object BlurHelper {

    private val tintPaint = Paint().apply {
        isAntiAlias = true
        isFilterBitmap = true
        colorFilter = PorterDuffColorFilter(0x66000000, PorterDuff.Mode.SRC_ATOP)
    }

    /**
     * Unscharfer Hintergrund aus dem Cover. RenderEffect gibt es für
     * RemoteViews-Bitmaps nicht, also von Hand:
     *  1. stark verkleinern (mittelt die Farben),
     *  2. Kastenfilter in zwei Durchgängen (nimmt die Pixelkanten weg),
     *  3. in zwei Schritten weich hochskalieren,
     *  4. 40 % Schwarz darüber, damit heller Text lesbar bleibt.
     */
    fun blurForGlass(src: Bitmap): Bitmap {
        var small: Bitmap? = null
        var blurred: Bitmap? = null
        var mid: Bitmap? = null
        var big: Bitmap? = null
        try {
            small = src.scale(SMALL, SMALL, true)
            val px = IntArray(SMALL * SMALL)
            val tmp = IntArray(px.size)
            small.getPixels(px, 0, SMALL, 0, 0, SMALL, SMALL)
            repeat(2) {
                pass(px, tmp, SMALL, SMALL, RADIUS, horizontal = true)
                pass(tmp, px, SMALL, SMALL, RADIUS, horizontal = false)
            }
            blurred = Bitmap.createBitmap(px, SMALL, SMALL, Bitmap.Config.ARGB_8888)
            mid = blurred.scale(SMALL * 3, SMALL * 3, true)
            big = mid.scale(OUT, OUT, true)

            return Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ARGB_8888).also { tinted ->
                Canvas(tinted).drawBitmap(big, 0f, 0f, tintPaint)
            }
        } finally {
            if (small != null && small !== src) small.recycle()
            if (blurred != null && blurred !== mid) blurred.recycle()
            if (mid != null && mid !== big) mid.recycle()
            big?.recycle()
        }
    }

    /** O(w*h) Kastenfilter mit gleitendem Fenster, waagrecht oder senkrecht. Ränder werden wiederholt. */
    @androidx.annotation.VisibleForTesting
    internal fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val n = 2 * r + 1
        val outer = if (horizontal) h else w
        val inner = if (horizontal) w else h
        val stride = if (horizontal) 1 else w
        val rowStep = if (horizontal) w else 1

        for (o in 0 until outer) {
            val base = o * rowStep
            var red = 0
            var green = 0
            var blue = 0
            for (k in -r..r) {
                val c = src[base + k.coerceIn(0, inner - 1) * stride]
                red += (c ushr 16) and 0xFF
                green += (c ushr 8) and 0xFF
                blue += c and 0xFF
            }
            for (i in 0 until inner) {
                dst[base + i * stride] = (0xFF shl 24) or ((red / n) shl 16) or ((green / n) shl 8) or (blue / n)
                val outC = src[base + (i - r).coerceIn(0, inner - 1) * stride]
                val inC = src[base + (i + r + 1).coerceIn(0, inner - 1) * stride]
                red += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                green += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                blue += (inC and 0xFF) - (outC and 0xFF)
            }
        }
    }

    private const val SMALL = 48
    private const val RADIUS = 4
    private const val OUT = 288
}
