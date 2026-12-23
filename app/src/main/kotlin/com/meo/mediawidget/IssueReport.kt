package com.meo.mediawidget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.util.SizeF

/**
 * «Problem melden»: öffnet das Fehler-Formular auf GitHub, vorausgefüllt mit
 * Gerät, Launcher, Widget-Grössen und Zustand. Nichts wird von selbst gesendet;
 * der User sieht alles im Browser und schickt es erst dort ab.
 * Titel und Interpreten kommen nicht hinein, nur die Paketnamen der Media-Apps.
 */
object IssueReport {

    const val NEW_ISSUE_URL = "https://github.com/Meo98/media-widget/issues/new"

    /** Freiwillige Spende; die App selbst nimmt kein Geld an. */
    const val DONATE_URL = "https://liberapay.com/Meo98/donate"

    /** Einmalige Spende; Liberapay kann das nur umständlich. */
    const val DONATE_ONCE_URL = "https://paypal.me/meo98"

    /** Ein platziertes Widget: Provider-Klasse, Grösse laut Launcher (dp) und gewählte Stufe. */
    data class WidgetInfo(val provider: String, val minW: Int, val minH: Int, val maxW: Int, val maxH: Int, val bucket: String)

    data class Info(
        val appVersion: String,
        val device: String,
        val android: String,
        val launcher: String,
        val listener: Boolean,
        val batteryExempt: Boolean,
        val widgets: List<WidgetInfo>,
        val sessions: List<String>,
    )

    fun collect(ctx: Context): Info {
        val pm = ctx.packageManager
        val version = try { pm.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { null } ?: "?"
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launcherPkg = pm.resolveActivity(home, 0)?.activityInfo?.packageName
        val launcher = launcherPkg?.let { pkg ->
            val v = try { pm.getPackageInfo(pkg, 0).versionName } catch (_: Exception) { null }
            if (v != null) "$pkg $v" else pkg
        } ?: "?"
        val manager = AppWidgetManager.getInstance(ctx)
        val widgets = WidgetIds.all(ctx).map { id ->
            val o = manager.getAppWidgetOptions(id)
            val minW = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val minH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            WidgetInfo(
                provider = manager.getAppWidgetInfo(id)?.provider?.shortClassName?.removePrefix(".") ?: "?",
                minW = minW, minH = minH,
                maxW = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
                maxH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                bucket = Bucket.pickForSize(SizeF(minW.toFloat(), minH.toFloat())).name,
            )
        }
        val sessions = MediaState.rawSessions(ctx).map { c ->
            "${c.packageName} ${stateName(c.playbackState?.state)}"
        }
        return Info(
            appVersion = version,
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            launcher = launcher,
            listener = MediaState.listenerEnabled(ctx),
            batteryExempt = ctx.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(ctx.packageName) == true,
            widgets = widgets,
            sessions = sessions,
        )
    }

    /** Baut die Adresse des Formulars; die Feld-Ids stammen aus .github/ISSUE_TEMPLATE/bug_report.yml. */
    fun url(info: Info): String {
        val details = buildString {
            appendLine("Notification access: ${if (info.listener) "granted" else "missing"}")
            appendLine("Battery optimisation: ${if (info.batteryExempt) "off" else "on"}")
            appendLine("Launcher: ${info.launcher}")
            if (info.widgets.isEmpty()) appendLine("Widgets: none placed")
            for (w in info.widgets) {
                appendLine("Widget ${w.provider}: ${w.minW}x${w.minH} to ${w.maxW}x${w.maxH} dp -> ${w.bucket}")
            }
            if (info.sessions.isEmpty()) appendLine("Media sessions: none")
            for (s in info.sessions) appendLine("Session: $s")
        }.trimEnd()
        val params = linkedMapOf(
            "template" to "bug_report.yml",
            "phone" to "${info.device}, Android ${info.android}",
            "app" to info.sessions.joinToString(", ") { it.substringBefore(' ') },
            "version" to info.appVersion,
            "log" to details,
        )
        return NEW_ISSUE_URL + "?" + params.entries.joinToString("&") { (k, v) ->
            "$k=${Uri.encode(v)}"
        }
    }

    private fun stateName(state: Int?): String = when (state) {
        PlaybackState.STATE_PLAYING -> "playing"
        PlaybackState.STATE_PAUSED -> "paused"
        PlaybackState.STATE_STOPPED -> "stopped"
        PlaybackState.STATE_BUFFERING -> "buffering"
        PlaybackState.STATE_ERROR -> "error"
        null -> "no state"
        else -> "state $state"
    }
}
