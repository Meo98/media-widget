package com.meo.mediawidget

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IssueReportTest {

    private val info = IssueReport.Info(
        appVersion = "0.5.0",
        device = "OnePlus CPH2747",
        android = "17 (API 37)",
        launcher = "com.android.launcher 15.0",
        listener = true,
        batteryExempt = false,
        widgets = listOf(IssueReport.WidgetInfo("MediaWidgetProvider", 326, 76, 326, 76, "BAR")),
        sessions = listOf("com.spotify.music playing", "com.aspiro.tidal paused"),
    )

    @Test
    fun `fills the fields of the bug template`() {
        val uri = Uri.parse(IssueReport.url(info))
        assertEquals("bug_report.yml", uri.getQueryParameter("template"))
        assertEquals("OnePlus CPH2747, Android 17 (API 37)", uri.getQueryParameter("phone"))
        assertEquals("com.spotify.music, com.aspiro.tidal", uri.getQueryParameter("app"))
        assertEquals("0.5.0", uri.getQueryParameter("version"))
        val log = uri.getQueryParameter("log")!!
        assertTrue(log, "Widget MediaWidgetProvider: 326x76 to 326x76 dp -> BAR" in log)
        assertTrue(log, "Battery optimisation: on" in log)
    }

    @Test
    fun `stays well below the URL length browsers accept`() {
        val many = info.copy(widgets = List(10) { info.widgets[0] }, sessions = List(10) { info.sessions[0] })
        assertTrue(IssueReport.url(many).length < 4000)
    }
}
