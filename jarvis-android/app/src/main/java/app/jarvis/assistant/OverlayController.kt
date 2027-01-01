package app.jarvis.assistant

import android.content.res.Configuration
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.jarvis.JarvisApp
import app.jarvis.ui.JarvisTheme
import app.jarvis.ui.ListeningPanel
import app.jarvis.ui.PANEL_ANIMATION_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Bandeau affiché par-dessus l'application en cours (jeu compris) pendant un
 * échange. Il ne prend pas le focus : le jeu continue de recevoir les touches.
 */
class OverlayController(private val app: JarvisApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windows = app.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null
    private var owner: Owner? = null
    private var visible by mutableStateOf(false)

    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        fun start() { saved.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
        fun stop() { registry.currentState = Lifecycle.State.DESTROYED }
    }

    fun start() {
        scope.launch {
            app.engine.state.map { it.phase == Phase.CONFIRMING }.distinctUntilChanged().collect { confirming ->
                view?.let { runCatching { windows.updateViewLayout(it, params(confirming)) } }
            }
        }
        scope.launch {
            combine(
                app.engine.state.map { (it.phase != Phase.IDLE) to (it.reply.isNotBlank() || it.error != null) },
                ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) },
                app.settings.state.map { it.overlay },
            ) { (busy, hasReply), foreground, enabled -> Triple(busy, hasReply, enabled && !foreground) }
                .distinctUntilChanged()
                .collectLatest { (busy, hasReply, allowed) ->
                    when {
                        !allowed -> hide()
                        busy -> show()
                        // Laisse le temps de lire la réponse.
                        view != null -> { if (hasReply) delay(5000); hide() }
                    }
                }
        }
    }

    private fun show() {
        if (!Settings.canDrawOverlays(app)) return
        visible = true
        if (view != null) return
        val o = Owner().apply { start() }
        val v = ComposeView(app).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setContent { JarvisTheme { ListeningPanel(app, visible) { app.engine.stop(); scope.launch { hide() } } } }
        }
        runCatching { windows.addView(v, params(app.engine.state.value.phase == Phase.CONFIRMING)) }.onSuccess { view = v; owner = o }.onFailure { o.stop() }
    }

    /**
     * En paysage (jeux), le bandeau laisse passer les touches vers l'application :
     * Android l'exige translucide pour cela. Il redevient tactile pour confirmer.
     */
    private fun params(confirming: Boolean): WindowManager.LayoutParams {
        val game = app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val through = game && !confirming
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                if (through) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            if (through) alpha = 0.8f
            if (game) width = minOf((app.resources.displayMetrics.density * 560).toInt(), app.resources.displayMetrics.widthPixels)
        }
    }

    private suspend fun hide() {
        val v = view ?: return
        visible = false
        delay(PANEL_ANIMATION_MS + 40L)
        if (view !== v || visible) return
        runCatching { windows.removeView(v) }
        owner?.stop()
        view = null
        owner = null
    }
}
