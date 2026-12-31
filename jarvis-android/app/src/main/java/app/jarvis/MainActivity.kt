package app.jarvis

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.jarvis.ui.JarvisRoot
import app.jarvis.ui.JarvisTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent { JarvisTheme { JarvisRoot() } }
        if (savedInstanceState == null) onAssist(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        onAssist(intent)
    }

    private fun onAssist(intent: Intent?) {
        val app = application as JarvisApp
        if (intent?.action == Intent.ACTION_ASSIST && app.microphone.hasPermission()) app.engine.toggleTalk()
    }
}
