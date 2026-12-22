package com.meo.mediawidget

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.runBlocking

object MediaSessionTracker {

    private var appContext: Context? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val controllerCallbacks = mutableMapOf<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pushUpdate = Runnable { reallyPushUpdate() }

    fun start(ctx: Context) {
        if (appContext != null) return  // already started
        val app = ctx.applicationContext

        val msm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(app, NotifListener::class.java)

        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            rebind(controllers ?: emptyList())
            scheduleUpdate()
        }

        // Set up registration first; only commit state on full success so a
        // SecurityException doesn't leak the listener or block future start() calls.
        val initialControllers = try {
            msm.addOnActiveSessionsChangedListener(listener, component, mainHandler)
            msm.getActiveSessions(component)
        } catch (_: SecurityException) {
            try { msm.removeOnActiveSessionsChangedListener(listener) } catch (_: Throwable) {}
            return
        }

        appContext = app
        sessionsListener = listener
        rebind(initialControllers)
        scheduleUpdate()
    }

    fun stop() {
        val app = appContext ?: return
        val msm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        sessionsListener?.let { msm?.removeOnActiveSessionsChangedListener(it) }
        sessionsListener = null

        controllerCallbacks.values.forEach { (controller, cb) -> safeUnregister(controller, cb) }
        controllerCallbacks.clear()

        mainHandler.removeCallbacks(pushUpdate)
        appContext = null
    }

    private fun safeUnregister(controller: MediaController, cb: MediaController.Callback) {
        try { controller.unregisterCallback(cb) } catch (_: Throwable) {}
    }

    private fun rebind(controllers: List<MediaController>) {
        val incomingTokens = controllers.map { it.sessionToken }.toSet()

        // unsubscribe controllers whose session token is no longer active
        val staleTokens = controllerCallbacks.keys.filterNot { it in incomingTokens }
        staleTokens.forEach { token ->
            controllerCallbacks.remove(token)?.let { (controller, cb) -> safeUnregister(controller, cb) }
        }

        // subscribe controllers whose session token isn't yet tracked
        for (controller in controllers) {
            val token = controller.sessionToken
            if (token in controllerCallbacks) continue
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = scheduleUpdate()
                override fun onMetadataChanged(metadata: MediaMetadata?) = scheduleUpdate()
                override fun onSessionDestroyed() {
                    controllerCallbacks.remove(token)?.let { (c, callback) -> safeUnregister(c, callback) }
                    scheduleUpdate()
                }
            }
            controller.registerCallback(cb, mainHandler)
            controllerCallbacks[token] = controller to cb
        }
    }

    private fun scheduleUpdate() {
        mainHandler.removeCallbacks(pushUpdate)
        mainHandler.postDelayed(pushUpdate, DEBOUNCE_MS)
    }

    private fun reallyPushUpdate() {
        val app = appContext ?: return
        // Erst das Gedächtnis nachführen, dann zeichnen: das Widget liest daraus,
        // welche App zuletzt zu spielen begann.
        val remember = runBlocking { SettingsRepo(app).readGlobalConfig().rememberLast }
        MediaMemory.sync(app, controllerCallbacks.values.map { it.first }, keepDetails = remember)
        MediaWidgetProvider.requestUpdate(app)
    }

    private const val DEBOUNCE_MS = 100L
}
