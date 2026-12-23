package com.meo.mediawidget

/**
 * Blättert durch die App-Aktionen, wenn mehr da sind als Plätze. Dann zeigt der
 * letzte Platz «…», die anderen eine Seite der Aktionen; «…» springt zur nächsten
 * Seite und nach der letzten wieder zur ersten.
 */
object ActionPager {

    data class Page(val indices: List<Int>, val more: Boolean)

    fun page(total: Int, slots: Int, offset: Int): Page {
        if (total <= 0 || slots <= 0) return Page(emptyList(), more = false)
        // Alles passt, oder nur ein Platz (dort wäre «…» allein nutzlos): ohne Blättern.
        if (total <= slots || slots == 1) return Page((0 until minOf(total, slots)).toList(), more = false)
        val per = slots - 1
        val start = (offset.coerceAtLeast(0) / per * per).let { if (it >= total) 0 else it }
        return Page((start until minOf(start + per, total)).toList(), more = true)
    }

    fun next(total: Int, slots: Int, offset: Int): Int {
        val per = (slots - 1).coerceAtLeast(1)
        val n = offset.coerceAtLeast(0) / per * per + per
        return if (n >= total) 0 else n
    }
}
