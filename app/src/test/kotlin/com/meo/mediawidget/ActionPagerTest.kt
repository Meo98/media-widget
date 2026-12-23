package com.meo.mediawidget

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionPagerTest {

    @Test
    fun `everything fits, no more button`() {
        assertEquals(ActionPager.Page(listOf(0, 1), false), ActionPager.page(2, 4, 0))
        assertEquals(ActionPager.Page(listOf(0, 1, 2, 3), false), ActionPager.page(4, 4, 0))
    }

    @Test
    fun `spotify with four actions on two slots pages one by one`() {
        // 2 Plätze: eine Aktion + «…»
        assertEquals(ActionPager.Page(listOf(0), true), ActionPager.page(4, 2, 0))
        assertEquals(1, ActionPager.next(4, 2, 0))
        assertEquals(ActionPager.Page(listOf(3), true), ActionPager.page(4, 2, 3))
        assertEquals(0, ActionPager.next(4, 2, 3))
    }

    @Test
    fun `six actions on four slots`() {
        assertEquals(ActionPager.Page(listOf(0, 1, 2), true), ActionPager.page(6, 4, 0))
        assertEquals(3, ActionPager.next(6, 4, 0))
        assertEquals(ActionPager.Page(listOf(3, 4, 5), true), ActionPager.page(6, 4, 3))
        assertEquals(0, ActionPager.next(6, 4, 3))
    }

    @Test
    fun `stale offset after the app lost actions starts over`() {
        assertEquals(ActionPager.Page(listOf(0, 1, 2), true), ActionPager.page(5, 4, 9))
    }

    @Test
    fun `a single slot never shows only the more button`() {
        assertEquals(ActionPager.Page(listOf(0), false), ActionPager.page(4, 1, 0))
    }
}
