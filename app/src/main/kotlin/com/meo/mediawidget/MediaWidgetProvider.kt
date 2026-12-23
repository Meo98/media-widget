package com.meo.mediawidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import android.util.SizeF
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

open class MediaWidgetProvider : AppWidgetProvider() {

    /**
     * Was ein Widget gerade zeigt: entweder eine lebende Session ([controller])
     * oder den gemerkten Stand einer beendeten App ([remembered]) — oder nichts.
     */
    private class Shown(
        val controller: MediaController?,
        val remembered: Remembered?,
        /** Lebende Medien-Sessions, für den App-Umschalter. */
        val sessions: List<MediaController>,
        /** Gemerkte, nicht mehr laufende Apps, neueste zuerst. */
        val memory: List<Remembered>
    ) {
        val pkg: String? get() = controller?.packageName ?: remembered?.pkg
    }

    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
        val repo = SettingsRepo(ctx)
        runAsync { ids.forEach { id -> renderInto(ctx, manager, repo, id) } }
    }

    override fun onAppWidgetOptionsChanged(
        ctx: Context, manager: AppWidgetManager,
        id: Int, newOptions: Bundle?
    ) {
        super.onAppWidgetOptionsChanged(ctx, manager, id, newOptions)
        runAsync { renderInto(ctx, manager, SettingsRepo(ctx), id) }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) {
        super.onDeleted(ctx, ids)
        val repo = SettingsRepo(ctx)
        runAsync { ids.forEach { repo.clearWidget(it) } }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        // Knopf-Tipps nur über den nicht exportierten [WidgetActionReceiver]: der
        // exportierte Provider nähme sonst Befehle von jeder App auf dem Telefon an.
        if (this !is WidgetActionReceiver) return

        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)

        if (intent.action == ACTION_SWITCH_APP) {
            val pkg = intent.getStringExtra(EXTRA_SWITCH_APP_PACKAGE) ?: return
            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                runAsync {
                    SettingsRepo(ctx).writeWidgetSelectedApp(widgetId, pkg)
                    requestUpdate(ctx)
                }
            }
            return
        }
        if (intent.action == ACTION_MORE_ACTIONS) {
            val pkg = intent.getStringExtra(EXTRA_MORE_PACKAGE) ?: return
            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                actionPages[widgetId] = pkg to intent.getIntExtra(EXTRA_MORE_NEXT, 0)
                runAsync { requestUpdate(ctx) }
            }
            return
        }
        if (intent.action == ACTION_RESUME) {
            val pkg = intent.getStringExtra(EXTRA_RESUME_PACKAGE) ?: return
            resumeClosedApp(ctx, pkg)
            return
        }
        if (intent.action !in TRANSPORT_ACTIONS) return

        // Knöpfe steuern die App, die DIESES Widget zeigt — nicht die global
        // zuletzt aktive. Die Widget-Id reist in den PendingIntent-Extras mit.
        val repo = SettingsRepo(ctx)
        val config = runBlocking {
            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) repo.resolve(widgetId)
            else repo.readGlobalConfig()
        }
        val controller = resolve(ctx, config).controller ?: return

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "transport ${intent.action} pkg=${controller.packageName} actions=${controller.playbackState?.actions}")
        }

        // Sonos ignoriert transportControls; die Knöpfe seiner Medien-Benachrichtigung
        // funktionieren. Für diese Apps zuerst die, dann Medientasten als Rückfall.
        val transport = when (intent.action) {
            ACTION_PLAY_PAUSE -> NotifListener.Transport.PLAY_PAUSE
            ACTION_NEXT -> NotifListener.Transport.NEXT
            ACTION_PREV -> NotifListener.Transport.PREV
            else -> null
        }
        if (transport != null && controller.packageName in NOTIFICATION_TRANSPORT_PACKAGES) {
            val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
            if (!NotifListener.fireTransport(controller.packageName, transport, playing)) {
                sendMediaKey(controller, mediaKeyFor(transport, playing))
            }
            return
        }

        when (intent.action) {
            ACTION_PLAY_PAUSE -> {
                if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) controller.transportControls.pause()
                else controller.transportControls.play()
            }
            ACTION_NEXT -> controller.transportControls.skipToNext()
            ACTION_PREV -> controller.transportControls.skipToPrevious()
            ACTION_SEEK_BACK -> seekBy(controller, -Seek.BACK_MS)
            ACTION_SEEK_FORWARD -> seekBy(controller, Seek.FORWARD_MS)
            ACTION_CUSTOM -> {
                val name = intent.getStringExtra(EXTRA_CUSTOM_ACTION_NAME) ?: return
                controller.transportControls.sendCustomAction(name, null)
            }
        }
        // Kein manuelles Neuzeichnen: MediaSessionTracker meldet sich, sobald die App reagiert hat.
    }

    /** Läuft abseits des Hauptthreads; goAsync() hält den Empfänger bis zum Ende am Leben. */
    private fun runAsync(block: suspend () -> Unit) {
        val pending = goAsync()
        scope.launch {
            try { block() } finally { pending?.finish() }
        }
    }

    private fun mediaKeyFor(transport: NotifListener.Transport, playing: Boolean): Int = when (transport) {
        NotifListener.Transport.PLAY_PAUSE -> if (playing) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY
        NotifListener.Transport.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
        NotifListener.Transport.PREV -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
    }

    /** Schickt eine Medientaste (Drücken + Loslassen) direkt an die Session. */
    private fun sendMediaKey(controller: MediaController, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        controller.dispatchMediaButtonEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        controller.dispatchMediaButtonEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    /**
     * Startet eine beendete App ohne sichtbares Fenster wieder. goAsync() hält
     * den Empfänger am Leben, bis [Resumer] fertig ist (höchstens ein paar Sekunden).
     * Klappt es nicht, merken wir uns das: der Play-Knopf öffnet diese App künftig direkt.
     */
    private fun resumeClosedApp(ctx: Context, pkg: String) {
        val pending = goAsync()
        Resumer.resume(ctx, pkg) { outcome ->
            try {
                MediaMemory.setNeedsOpen(ctx, pkg, outcome == Resumer.Outcome.OPEN_APP)
                if (outcome == Resumer.Outcome.OPEN_APP) {
                    // Aus dem Hintergrund oft verboten; dann greift beim nächsten Tipp der direkte Start.
                    try {
                        ctx.packageManager.getLaunchIntentForPackage(pkg)
                            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { ctx.startActivity(it) }
                    } catch (_: Exception) {}
                    requestUpdate(ctx)
                }
            } finally {
                pending?.finish()
            }
        }
    }

    /** Wählt, was ein Widget mit dieser Konfiguration zeigt (siehe [SourcePicker]). */
    private fun resolve(ctx: Context, config: WidgetConfig): Shown {
        val sessions = MediaState.mediaSessions(ctx, config.appVisibility)
        val livePkgs = sessions.map { it.packageName }.toSet()
        val allMemory = MediaMemory.all(ctx)
        val sinceByPkg = allMemory.associate { it.pkg to it.playingSince }

        val memory = if (!config.rememberLast) emptyList() else allMemory.filter {
            it.title.isNotBlank() && it.pkg !in livePkgs &&
                SessionFilter.isVisible(it.pkg, config.appVisibility) && isInstalled(ctx, it.pkg)
        }
        val live = sessions.map {
            LiveInfo(
                pkg = it.packageName,
                playing = it.playbackState?.state == PlaybackState.STATE_PLAYING,
                playingSince = sinceByPkg[it.packageName] ?: 0L
            )
        }
        val source = SourcePicker.pick(
            live, memory.map { it.pkg },
            selected = config.selectedAppPackage, selectedAt = config.selectedAt,
            preferred = config.preferredApp
        )
        return Shown(
            controller = (source as? Source.Live)?.let { s -> sessions.firstOrNull { it.packageName == s.pkg } },
            remembered = (source as? Source.Remembered)?.let { s -> memory.firstOrNull { it.pkg == s.pkg } },
            sessions = sessions, memory = memory
        )
    }

    private fun isInstalled(ctx: Context, pkg: String): Boolean =
        ctx.packageManager.getLaunchIntentForPackage(pkg) != null

    private suspend fun renderInto(ctx: Context, manager: AppWidgetManager, repo: SettingsRepo, id: Int) {
        val config = repo.resolve(id)
        // Tatsächliche Grösse aus den Optionen lesen; die setzt der Launcher.
        val opts = manager.getAppWidgetOptions(id)
        val w = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 210).toFloat()
        val h = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 70).toFloat()
        manager.updateAppWidget(id, render(ctx, config, w, h, id))
    }

    /** Demo-Cover: das Icon einer installierten Media-App, sonst der Farbverlauf. */
    private var demoApp: String? = null

    private fun demoCover(ctx: Context): Bitmap? = demoApp?.let { appIconCover(ctx, it) } ?: try {
        ctx.getDrawable(R.drawable.preview_cover)?.let { drawableToBitmap(it, 384) }
    } catch (_: Exception) { null }

    /**
     * Setzt das Cover quadratisch und so gross, wie die Stufe Platz lässt.
     * In kleinen Hochformaten fallen App-Icons, Aktionen und Fortschritt weg,
     * damit das Cover nicht zur Briefmarke wird.
     */
    private fun sizeCover(rv: RemoteViews, bucket: Bucket, w: Float, h: Float) {
        val side = when (bucket) {
            Bucket.MID_CARD -> minOf(h - 24f, w * 0.45f)
            Bucket.MEGA -> minOf(h - 28f, w * 0.45f)
            Bucket.WIDE -> {
                val compact = h < TALL_COMPACT_BELOW
                val showActions = h >= TALL_ACTIONS_FROM
                if (compact) {
                    rv.setViewVisibility(R.id.app_switcher_row, View.GONE)
                    rv.setViewVisibility(R.id.progress, View.GONE)
                }
                if (!showActions) rv.setViewVisibility(R.id.actions_row, View.GONE)
                // Höhe von Rand, Text und Knöpfen (und Aktionen, Fortschritt), gemessen am Layout
                val chrome = (if (compact) 122f else 134f) + (if (showActions) 40f else 0f)
                val fit = minOf(w - 24f, h - chrome)
                // Füllt das Cover die ganze Breite, lägen die App-Icons in der Ecke darauf:
                // dann das Cover etwas kleiner, sodass sie darüber Platz haben.
                if (!compact && w - 24f - fit < 56f) fit - 40f else fit
            }
            else -> return
        }
        if (side < 40f) {
            rv.setViewVisibility(R.id.cover, View.GONE)
        } else {
            rv.setViewVisibility(R.id.cover, View.VISIBLE)
            rv.setViewLayoutWidth(R.id.cover, side, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.cover, side, TypedValue.COMPLEX_UNIT_DIP)
        }
    }

    /**
     * Baut das Widget für eine Grösse in dp. Auch die Grössen-Übersicht in der
     * App ruft das auf, damit sie exakt zeigt, was der Launcher bekäme.
     */
    fun render(
        ctx: Context, config: WidgetConfig, w: Float, h: Float, id: Int, demo: Boolean = false,
        demoApp: String? = null
    ): RemoteViews {
        this.demoApp = demoApp
        // demo: Beispielinhalt statt der echten Wiedergabe, für Vorschau und Bildschirmfotos.
        val shown = if (demo) Shown(
            controller = null,
            remembered = Remembered(
                DEMO_PKG, ctx.getString(R.string.preview_title), ctx.getString(R.string.preview_artist),
                positionMs = 95_000, durationMs = 240_000, playing = false, playingSince = 0, savedAt = 0
            ),
            sessions = emptyList(), memory = emptyList()
        ) else resolve(ctx, config)
        val bucket = Bucket.pickForSize(SizeF(w, h))
        // Einschalten mit: adb shell setprop log.tag.MediaWidget DEBUG
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "render id=$id w=${w}dp h=${h}dp → bucket=$bucket app=${shown.pkg} live=${shown.controller != null}")
        }
        val rv = build(ctx, bucket, config, shown, id, w)
        sizeCover(rv, bucket, w, h)
        return rv
    }

    private fun build(
        ctx: Context, bucket: Bucket, config: WidgetConfig, shown: Shown, widgetId: Int, widthDp: Float
    ): RemoteViews {
        val layoutId = when (bucket) {
            Bucket.MICRO_BAR -> R.layout.widget_microbar
            Bucket.BAR -> R.layout.widget_bar
            Bucket.MID_CARD -> R.layout.widget_midcard
            Bucket.WIDE -> R.layout.widget_wide
            Bucket.MEGA -> R.layout.widget_mega
        }
        val rv = RemoteViews(ctx.packageName, layoutId)
        val md = shown.controller?.metadata
        val art: Bitmap? = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: shown.remembered?.let { if (it.pkg == DEMO_PKG) demoCover(ctx) else MediaMemory.cover(ctx, it.pkg) }

        bindContent(ctx, rv, bucket, config, shown, art)
        config.theme.applyTo(ctx, rv, art)
        bindAppActions(ctx, rv, bucket, config, shown.controller, widgetId, widthDp)
        bindAppSwitchers(ctx, rv, bucket, shown, widgetId, widthDp)
        bindSeek(ctx, rv, bucket, shown.controller, widgetId)
        bindClicks(ctx, rv, config, shown, widgetId)
        return rv
    }

    private fun bindContent(
        ctx: Context, rv: RemoteViews, bucket: Bucket,
        config: WidgetConfig, shown: Shown, art: Bitmap?
    ) {
        val controller = shown.controller
        val remembered = shown.remembered

        if (controller == null && remembered == null) {
            val access = MediaState.listenerEnabled(ctx)
            tryText(rv, R.id.title, ctx.getString(if (access) R.string.idle_title else R.string.need_permission_title))
            tryText(rv, R.id.artist, ctx.getString(if (access) R.string.idle_artist else R.string.need_permission))
            tryImageRes(rv, R.id.cover, R.drawable.ic_music)
            tryImageRes(rv, R.id.btn_play_pause, R.drawable.ic_play)
            tryVisibility(rv, R.id.progress, View.GONE)
            return
        }

        val md = controller?.metadata
        tryText(rv, R.id.title, md?.titleOrNull() ?: remembered?.title ?: ctx.getString(R.string.unknown_title))
        tryText(
            rv, R.id.artist,
            md?.artistOrNull() ?: remembered?.artist?.takeIf { it.isNotBlank() }
                ?: ctx.getString(R.string.unknown_artist)
        )

        if (art != null) rv.setImageViewBitmap(R.id.cover, art)
        else tryImageRes(rv, R.id.cover, R.drawable.ic_music)

        val playing = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        tryImageRes(rv, R.id.btn_play_pause, if (playing) R.drawable.ic_pause else R.drawable.ic_play)

        // Fortschrittsbalken: in allen Stufen, deren Layout einen hat (ab Karte)
        val posMs = controller?.playbackState?.position ?: remembered?.positionMs ?: 0L
        val durMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: remembered?.durationMs ?: 0L
        if (config.showProgressBar && durMs > 0L) {
            try {
                // In Sekunden rechnen: Millisekunden sprengen Int bei langen Hörbüchern
                val posSec = (posMs / 1000L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                val durSec = (durMs / 1000L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                rv.setProgressBar(R.id.progress, durSec, posSec, false)
                rv.setViewVisibility(R.id.progress, View.VISIBLE)
            } catch (_: Exception) {
                tryVisibility(rv, R.id.progress, View.GONE)
            }
        } else {
            tryVisibility(rv, R.id.progress, View.GONE)
        }
    }

    /** Spul-Knöpfe nur bei langen Titeln (siehe [Seek]); Bar-Stufen haben keinen Platz. */
    private fun bindSeek(ctx: Context, rv: RemoteViews, bucket: Bucket, controller: MediaController?, widgetId: Int) {
        val duration = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val actions = controller?.playbackState?.actions ?: 0L
        val show = bucket != Bucket.MICRO_BAR && bucket != Bucket.BAR && Seek.offered(duration, actions)
        val vis = if (show) View.VISIBLE else View.GONE
        tryVisibility(rv, R.id.btn_seek_back, vis)
        tryVisibility(rv, R.id.btn_seek_forward, vis)
        if (show) {
            rv.setOnClickPendingIntent(R.id.btn_seek_back, transportIntent(ctx, ACTION_SEEK_BACK, widgetId))
            rv.setOnClickPendingIntent(R.id.btn_seek_forward, transportIntent(ctx, ACTION_SEEK_FORWARD, widgetId))
        }
    }

    private fun seekBy(controller: MediaController, deltaMs: Long) {
        val st = controller.playbackState ?: return
        val now = SystemClock.elapsedRealtime()
        val current = Seek.currentPosition(
            st.position, st.lastPositionUpdateTime, st.playbackSpeed,
            st.state == PlaybackState.STATE_PLAYING, now
        )
        val duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        controller.transportControls.seekTo(Seek.target(current, deltaMs, duration))
    }

    /** App-Icon als Beispiel-Cover der Galerie: mittig, mit Rand, damit die Cover-Fläche es einrahmt. */
    private fun appIconCover(ctx: Context, pkg: String): Bitmap? {
        val key = "cover:$pkg"
        appIconCache.get(key)?.let { if (!it.isRecycled) return it }
        return try {
            val drawable = ctx.packageManager.getApplicationIcon(pkg)
            val size = 256
            val inset = (size * 0.2f).toInt()
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            drawable.setBounds(inset, inset, size - inset, size - inset)
            drawable.draw(Canvas(bmp))
            bmp.also { appIconCache.put(key, it) }
        } catch (_: Exception) { null }
    }

    private fun bindClicks(
        ctx: Context, rv: RemoteViews, config: WidgetConfig, shown: Shown, widgetId: Int
    ) {
        // Ohne Zugriff kann das Widget nichts steuern: jeder Tipp führt zur Einstellung.
        if (!MediaState.listenerEnabled(ctx)) {
            val pi = PendingIntent.getActivity(
                ctx, "grant_access".hashCode(), MediaState.listenerSettingsIntent(ctx),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            for (id in intArrayOf(R.id.container, R.id.cover, R.id.btn_play_pause)) {
                try { rv.setOnClickPendingIntent(id, pi) } catch (_: Exception) {}
            }
            return
        }
        // Beendete App: Play startet sie wieder (siehe resumePendingIntent).
        val playIntent = shown.remembered?.let { resumePendingIntent(ctx, it.pkg, widgetId) }
            ?: transportIntent(ctx, ACTION_PLAY_PAUSE, widgetId)
        rv.setOnClickPendingIntent(R.id.btn_play_pause, playIntent)
        // Zurück/Weiter fehlen in der kleinsten Stufe; fehlende Ids ignoriert RemoteViews.
        try { rv.setOnClickPendingIntent(R.id.btn_prev, transportIntent(ctx, ACTION_PREV, widgetId)) } catch (_: Exception) {}
        try { rv.setOnClickPendingIntent(R.id.btn_next, transportIntent(ctx, ACTION_NEXT, widgetId)) } catch (_: Exception) {}

        val pkg = shown.pkg
        if (config.openAppOnCoverTap && pkg != null) {
            try {
                val launchIntent = ctx.packageManager.getLaunchIntentForPackage(pkg)
                if (launchIntent != null) {
                    val pi = PendingIntent.getActivity(
                        ctx, ("cover_${widgetId}_$pkg").hashCode(), launchIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    rv.setOnClickPendingIntent(R.id.cover, pi)
                }
            } catch (_: Exception) {}
        }
    }

    private fun tryInt(rv: RemoteViews, viewId: Int, method: String, value: Int) {
        try { rv.setInt(viewId, method, value) } catch (_: Exception) {}
    }

    private fun tryVisibility(rv: RemoteViews, viewId: Int, visibility: Int) {
        try { rv.setViewVisibility(viewId, visibility) } catch (_: Exception) {}
    }

    private fun bindAppActions(
        ctx: Context, rv: RemoteViews, bucket: Bucket,
        config: WidgetConfig, controller: MediaController?, widgetId: Int, widthDp: Float
    ) {
        // Wie viele App-Aktionen Platz haben, hängt von der Breite neben dem Cover ab.
        val maxSlots = when (bucket) {
            Bucket.MEGA -> if (widthDp >= 380f) 4 else 2
            Bucket.WIDE -> if (widthDp >= 240f) 4 else 2
            Bucket.MID_CARD -> if (widthDp >= 320f) 2 else 0
            Bucket.BAR -> 1
            else -> 0
        }

        if (config.appActionsMode == AppActionsMode.OFF || maxSlots == 0 || controller == null) {
            tryVisibility(rv, R.id.actions_row, View.GONE)
            for (slotId in ACTION_SLOT_IDS) tryVisibility(rv, slotId, View.GONE)
            return
        }

        val pkg = controller.packageName
        // Erst alle zeigbaren Aktionen sammeln, dann eine Seite davon auf die Plätze legen.
        val usable = controller.playbackState?.customActions.orEmpty().mapNotNull { action ->
            val name = action.action.toString()
            val polish = CuratedActions.polish(name)
            when {
                polish != null -> ShownAction(name, polish.icon, null)
                config.appActionsMode == AppActionsMode.AUTO && config.appActionsAllowRaw ->
                    // unbekannte Aktion → Icon der App verwenden
                    loadForeignIcon(ctx, pkg, action.icon)?.let { ShownAction(name, null, it) }
                else -> null
            }
        }
        val offset = actionPages[widgetId]?.takeIf { it.first == pkg }?.second ?: 0
        val page = ActionPager.page(usable.size, maxSlots, offset)
        val tint = config.theme.colors(ctx).buttons

        var slotIdx = 0
        for (i in page.indices) {
            val a = usable[i]
            val slotId = ACTION_SLOT_IDS[slotIdx++]
            if (a.iconRes != null) {
                tryImageRes(rv, slotId, a.iconRes)
                tryInt(rv, slotId, "setColorFilter", tint)
            } else {
                rv.setImageViewBitmap(slotId, a.bitmap)
            }
            tryVisibility(rv, slotId, View.VISIBLE)
            rv.setOnClickPendingIntent(slotId, customActionPendingIntent(ctx, a.name, widgetId))
        }
        if (page.more) {
            val slotId = ACTION_SLOT_IDS[slotIdx++]
            tryImageRes(rv, slotId, R.drawable.ic_more)
            tryInt(rv, slotId, "setColorFilter", tint)
            try { rv.setContentDescription(slotId, ctx.getString(R.string.more_actions_desc)) } catch (_: Exception) {}
            tryVisibility(rv, slotId, View.VISIBLE)
            rv.setOnClickPendingIntent(slotId, moreActionsPendingIntent(ctx, pkg, usable.size, maxSlots, offset, widgetId))
        }
        for (i in slotIdx until ACTION_SLOT_IDS.size) tryVisibility(rv, ACTION_SLOT_IDS[i], View.GONE)
        tryVisibility(rv, R.id.actions_row, if (slotIdx > 0) View.VISIBLE else View.GONE)
    }

    private class ShownAction(val name: String, val iconRes: Int?, val bitmap: Bitmap?)

    private fun moreActionsPendingIntent(
        ctx: Context, pkg: String, total: Int, slots: Int, offset: Int, widgetId: Int
    ): PendingIntent {
        val intent = Intent(ctx, WidgetActionReceiver::class.java)
            .setAction(ACTION_MORE_ACTIONS)
            .putExtra(EXTRA_MORE_PACKAGE, pkg)
            .putExtra(EXTRA_MORE_NEXT, ActionPager.next(total, slots, offset))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        return PendingIntent.getBroadcast(
            ctx, ("more_$widgetId").hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * App-Icons in der Ecke: zuerst die laufenden Apps, dann die gemerkten.
     * Tipp wählt die App für dieses Widget.
     */
    private fun bindAppSwitchers(
        ctx: Context, rv: RemoteViews, bucket: Bucket, shown: Shown, widgetId: Int, widthDp: Float
    ) {
        // 22dp icon + 4dp gap; at least 3 as before, at most 8
        val maxIcons = ((widthDp - 24f) / 26f).toInt().coerceIn(3, APP_SWITCHER_SLOT_IDS.size)
        val pkgs = (shown.sessions.map { it.packageName } + shown.memory.map { it.pkg }).distinct()
        // Die kleinste Stufe hat keinen Platz dafür
        if (bucket == Bucket.MICRO_BAR || pkgs.isEmpty()) {
            tryVisibility(rv, R.id.app_switcher_row, View.GONE)
            for (slotId in APP_SWITCHER_SLOT_IDS) tryVisibility(rv, slotId, View.GONE)
            return
        }

        var shownCount = 0
        for (pkg in pkgs) {
            if (shownCount >= maxIcons) break
            val icon = loadAppIcon(ctx, pkg) ?: continue
            val slotId = APP_SWITCHER_SLOT_IDS[shownCount++]
            rv.setImageViewBitmap(slotId, icon)
            tryVisibility(rv, slotId, View.VISIBLE)
            rv.setOnClickPendingIntent(slotId, switchAppPendingIntent(ctx, pkg, widgetId))
            // Gezeigte App voll deckend, die anderen zurückgenommen
            tryInt(rv, slotId, "setImageAlpha", if (pkg == shown.pkg) 255 else 130)
        }
        for (i in shownCount until APP_SWITCHER_SLOT_IDS.size) tryVisibility(rv, APP_SWITCHER_SLOT_IDS[i], View.GONE)
        tryVisibility(rv, R.id.app_switcher_row, if (shownCount > 0) View.VISIBLE else View.GONE)
    }

    private fun drawableToBitmap(drawable: Drawable, size: Int): Bitmap? {
        if (size <= 0) return null
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bmp))
        return bmp
    }

    private fun loadAppIcon(ctx: Context, pkg: String): Bitmap? {
        val size = (28 * ctx.resources.displayMetrics.density).toInt()
        if (size <= 0) return null
        val key = "$pkg@$size"
        appIconCache.get(key)?.let { if (!it.isRecycled) return it }
        return try {
            val drawable = ctx.packageManager.getApplicationIcon(pkg)
            drawableToBitmap(drawable, size)?.also { appIconCache.put(key, it) }
        } catch (_: Exception) { null }
    }

    private fun switchAppPendingIntent(ctx: Context, pkg: String, widgetId: Int): PendingIntent {
        val intent = Intent(ctx, WidgetActionReceiver::class.java)
            .setAction(ACTION_SWITCH_APP)
            .putExtra(EXTRA_SWITCH_APP_PACKAGE, pkg)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        return PendingIntent.getBroadcast(
            ctx, ("switch_${widgetId}_$pkg").hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Play für eine beendete App. Normalfall: unsichtbarer Wiederstart per Broadcast.
     * Hat das bei dieser App schon einmal nicht geklappt, öffnet der Knopf sie direkt.
     */
    private fun resumePendingIntent(ctx: Context, pkg: String, widgetId: Int): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        if (MediaMemory.needsOpen(ctx, pkg)) {
            ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
                return PendingIntent.getActivity(ctx, ("open_${widgetId}_$pkg").hashCode(), it, flags)
            }
        }
        val intent = Intent(ctx, WidgetActionReceiver::class.java)
            .setAction(ACTION_RESUME)
            .putExtra(EXTRA_RESUME_PACKAGE, pkg)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        return PendingIntent.getBroadcast(ctx, ("resume_${widgetId}_$pkg").hashCode(), intent, flags)
    }

    private fun loadForeignIcon(ctx: Context, pkg: String, iconRes: Int): Bitmap? = try {
        val foreign = ctx.packageManager.getResourcesForApplication(pkg)
        val drawable = foreign.getDrawable(iconRes, null) ?: return null
        val size = (24 * ctx.resources.displayMetrics.density).toInt()
        drawableToBitmap(drawable, size)
    } catch (_: Exception) { null }

    private fun customActionPendingIntent(ctx: Context, actionName: String, widgetId: Int): PendingIntent {
        val intent = Intent(ctx, WidgetActionReceiver::class.java)
            .setAction(ACTION_CUSTOM)
            .putExtra(EXTRA_CUSTOM_ACTION_NAME, actionName)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        return PendingIntent.getBroadcast(
            ctx, ("custom_${widgetId}_$actionName").hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun transportIntent(ctx: Context, action: String, widgetId: Int): PendingIntent {
        val intent = Intent(ctx, WidgetActionReceiver::class.java)
            .setAction(action)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        return PendingIntent.getBroadcast(
            ctx, ("${action}_$widgetId").hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Toleranter Setter: ignoriert Views, die es in dieser Layout-Stufe nicht gibt. */
    private fun tryText(rv: RemoteViews, viewId: Int, text: CharSequence) {
        try { rv.setTextViewText(viewId, text) } catch (_: Exception) {}
    }

    private fun tryImageRes(rv: RemoteViews, viewId: Int, resId: Int) {
        try { rv.setImageViewResource(viewId, resId) } catch (_: Exception) {}
    }

    companion object {
        private const val TAG = "MediaWidget"
        private const val DEMO_PKG = "demo"
        private const val TALL_COMPACT_BELOW = 230f
        private const val TALL_ACTIONS_FROM = 330f
        const val ACTION_PLAY_PAUSE = "com.meo.mediawidget.ACTION_PLAY_PAUSE"
        const val ACTION_NEXT = "com.meo.mediawidget.ACTION_NEXT"
        const val ACTION_PREV = "com.meo.mediawidget.ACTION_PREV"
        const val ACTION_CUSTOM = "com.meo.mediawidget.ACTION_CUSTOM"
        const val ACTION_SEEK_BACK = "com.meo.mediawidget.ACTION_SEEK_BACK"
        const val ACTION_SEEK_FORWARD = "com.meo.mediawidget.ACTION_SEEK_FORWARD"
        const val EXTRA_CUSTOM_ACTION_NAME = "custom_action_name"
        const val ACTION_SWITCH_APP = "com.meo.mediawidget.ACTION_SWITCH_APP"
        const val EXTRA_SWITCH_APP_PACKAGE = "switch_app_package"
        const val ACTION_RESUME = "com.meo.mediawidget.ACTION_RESUME"
        const val ACTION_MORE_ACTIONS = "com.meo.mediawidget.ACTION_MORE_ACTIONS"
        const val EXTRA_MORE_PACKAGE = "more_package"
        const val EXTRA_MORE_NEXT = "more_next"

        /** Seite der App-Aktionen pro Widget, mit der App, für die sie gilt. Nur im Speicher. */
        private val actionPages = java.util.concurrent.ConcurrentHashMap<Int, Pair<String, Int>>()
        const val EXTRA_RESUME_PACKAGE = "resume_package"
        private val TRANSPORT_ACTIONS = setOf(
            ACTION_PLAY_PAUSE, ACTION_NEXT, ACTION_PREV, ACTION_CUSTOM, ACTION_SEEK_BACK, ACTION_SEEK_FORWARD
        )
        private val ACTION_SLOT_IDS = intArrayOf(
            R.id.action_slot_1, R.id.action_slot_2, R.id.action_slot_3, R.id.action_slot_4
        )
        private val APP_SWITCHER_SLOT_IDS = intArrayOf(
            R.id.app_switcher_1, R.id.app_switcher_2, R.id.app_switcher_3, R.id.app_switcher_4,
            R.id.app_switcher_5, R.id.app_switcher_6, R.id.app_switcher_7, R.id.app_switcher_8
        )
        private val appIconCache = LruCache<String, Bitmap>(24)
        /** Bekannte Musik- und Video-Apps; erscheinen nur, wenn sie installiert sind. */
        private val KNOWN_MEDIA_APPS = setOf(
            "com.spotify.music", "com.aspiro.tidal", "com.google.android.apps.youtube.music",
            "com.google.android.youtube",
            "deezer.android.app", "com.apple.android.music", "com.amazon.mp3", "com.soundcloud.android",
        )
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /**
         * Apps, deren Session transportControls ignoriert: Play/Pause/Weiter/Zurück laufen
         * über die Knöpfe ihrer Medien-Benachrichtigung (Sonos S2 und S1).
         */
        private val NOTIFICATION_TRANSPORT_PACKAGES = setOf("com.sonos.acr2", "com.sonos.acr")

        /**
         * Zeichnet alle Widgets neu. Direkt im Prozess statt per Broadcast:
         * schneller, und ein wartender Broadcast kann das Neuzeichnen nicht aufhalten.
         */
        /**
         * Installierte Media-Apps, deren Icons das Widget zeigen darf. Zuerst bekannte
         * Musik- und Video-Apps; nur wenn keine davon installiert ist, andere gesehene
         * (dort sind auch News-Apps mit Vorlese-Funktion dabei).
         */
        fun mediaApps(ctx: Context, visibility: Map<String, Boolean>): List<String> {
            fun usable(pkg: String) = pkg != ctx.packageName && SessionFilter.isVisible(pkg, visibility) &&
                ctx.packageManager.getLaunchIntentForPackage(pkg) != null
            val known = KNOWN_MEDIA_APPS.filter(::usable).sorted()
            return known.ifEmpty { MediaMemory.seenPackages(ctx).filter(::usable).sorted() }
        }

        fun requestUpdate(ctx: Context) {
            val app = ctx.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val ids = WidgetIds.all(app)
            if (ids.isNotEmpty()) MediaWidgetProvider().onUpdate(app, manager, ids)
        }
    }
}

/**
 * Zusätzliche Einträge in der Widget-Auswahl. Sie unterscheiden sich nur in
 * Startgrösse und Vorschaubild (siehe res/xml); danach lässt sich jedes Widget
 * auf jede Grösse ziehen und verhält sich gleich.
 */
class MediaWidgetCardProvider : MediaWidgetProvider()

class MediaWidgetLargeProvider : MediaWidgetProvider()

/**
 * Empfängt die Knopf-Tipps aller Widgets (Play, Weiter, Zurück, Aktionen,
 * App-Wechsel, Wiederstart). Nicht exportiert: nur die PendingIntents dieser
 * App erreichen ihn, andere Apps können darüber nichts steuern oder starten.
 */
class WidgetActionReceiver : MediaWidgetProvider()

private fun MediaMetadata.titleOrNull(): String? =
    (getString(MediaMetadata.METADATA_KEY_TITLE) ?: getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))
        ?.takeIf { it.isNotBlank() }

private fun MediaMetadata.artistOrNull(): String? =
    (getString(MediaMetadata.METADATA_KEY_ARTIST) ?: getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))
        ?.takeIf { it.isNotBlank() }
