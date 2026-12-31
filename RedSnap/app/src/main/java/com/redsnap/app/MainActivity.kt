package com.redsnap.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.redsnap.app.data.SnapchatSharer
import com.redsnap.app.ui.RedSnapApp
import com.redsnap.app.ui.theme.RedSnapTheme
import com.redsnap.app.viewmodel.RedSnapViewModel
import com.redsnap.app.viewmodel.ShareRequest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: RedSnapViewModel by viewModels { RedSnapViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)

        // Les autres apps ne s'ouvrent que depuis le premier plan, comme l'exigent Android et HyperOS.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.shareRequests.collect(::launchShare) }
        }

        setContent {
            RedSnapTheme {
                RedSnapApp(viewModel, onInstallSnapchat = ::openStore, onOpenPortal = { openUrl(SnapchatSharer.PORTAL_URL) })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }

    override fun onPause() {
        super.onPause()
        viewModel.onAppPaused()
    }

    override fun onStop() {
        super.onStop()
        // Un écran éteint masque aussi RedSnap, sans que Snapchat se soit ouvert.
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        if (screenOn && !isChangingConfigurations) viewModel.onAppStopped()
    }

    private fun launchShare(request: ShareRequest) {
        val sharer = (application as RedSnapApplication).sharer
        try {
            startActivity(sharer.intent(request.route, request.item.snap, request.clientId))
        } catch (_: ActivityNotFoundException) {
            viewModel.onLaunchRejected()
        } catch (_: SecurityException) {
            viewModel.onLaunchRejected()
        }
    }

    private fun openStore() {
        if (!openUrl(SnapchatSharer.STORE_URI)) openUrl(SnapchatSharer.STORE_WEB_URL)
    }

    private fun openUrl(url: String): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
