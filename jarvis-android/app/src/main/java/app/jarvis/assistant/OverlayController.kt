package app.jarvis.assistant

import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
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
import app.jarvis.ui.OverlayHud
import app.jarvis.ui.JarvisTheme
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
        if (view != null || !Settings.canDrawOverlays(app)) return
        val o = Owner().apply { start() }
        val v = ComposeView(app).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setContent { JarvisTheme { OverlayHud(app, onClose = { app.engine.stop(); hide() }) } }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (app.resources.displayMetrics.density * 36).toInt() }
        runCatching { windows.addView(v, params) }.onSuccess { view = v; owner = o }.onFailure { o.stop() }
    }

    private fun hide() {
        view?.let { runCatching { windows.removeView(it) } }
        owner?.stop()
        view = null
        owner = null
    }
}
