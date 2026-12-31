package com.redsnap.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.redsnap.app.data.Edit
import com.redsnap.app.data.HandoffTarget
import com.redsnap.app.data.HistoryItem
import com.redsnap.app.data.ShareRoute
import com.redsnap.app.data.SnapFormat
import com.redsnap.app.ui.screens.CropScreen
import com.redsnap.app.ui.screens.HistoryScreen
import com.redsnap.app.ui.screens.HomeScreen
import com.redsnap.app.ui.screens.PrepareScreen
import com.redsnap.app.ui.screens.SettingsScreen
import com.redsnap.app.ui.screens.ShareScreen
import com.redsnap.app.ui.theme.RedSnapColors
import com.redsnap.app.ui.theme.RedSnapTheme
import com.redsnap.app.viewmodel.Session
import com.redsnap.app.viewmodel.ShareState
import com.redsnap.app.viewmodel.ShareStatus
import com.redsnap.app.viewmodel.ShareStep
import com.redsnap.app.viewmodel.UiState
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Captures de chaque écran à la taille du Redmi 15 5G (1080×2340) : `./gradlew recordRoborazziDebug`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = RedSnapApplication::class, qualifiers = "fr-w393dp-h851dp-440dpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private val processor = testProcessor()

    private fun capture(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RedSnapTheme {
                CompositionLocalProvider(LocalContentColor provides RedSnapColors.White) {
                    Box(Modifier.fillMaxSize().background(RedSnapColors.Black)) { content() }
                }
            }
        }
        repeat(20) {
            compose.mainClock.advanceTimeBy(100)
            Thread.sleep(15) // chargement des miniatures
        }
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    /** Paysage dessiné : soleil sur des collines. */
    private fun photo(w: Int = 1600, h: Int = 1200): File {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF24466E.toInt(), 0xFFF2A65A.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = 0xFFFFE9B8.toInt()
        canvas.drawCircle(w * 0.55f, h * 0.52f, h * 0.09f, paint)
        paint.color = 0xFF2E5B57.toInt()
        canvas.drawOval(-w * 0.3f, h * 0.62f, w * 0.7f, h * 1.6f, paint)
        paint.color = 0xFF183B3A.toInt()
        canvas.drawOval(w * 0.35f, h * 0.7f, w * 1.4f, h * 1.7f, paint)
        return temp.newFile().also { file -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun preparedState(edit: Edit = Edit()): UiState {
        val file = photo()
        val session = Session(file, processor.load(file))
        return UiState(
            session = session, edit = edit, preview = processor.renderPreview(session.photo, edit), snapchatInstalled = true,
        )
    }

    private fun history(): List<HistoryItem> = SnapFormat.entries.mapIndexed { i, format ->
        val file = photo()
        val edit = Edit(format = format)
        val thumb = temp.newFile()
        processor.writeJpeg(processor.renderPreview(processor.load(file), edit), thumb)
        val handoff = listOf(HandoffTarget.SNAPCHAT, null, HandoffTarget.OTHER)[i]
        HistoryItem("$i", System.currentTimeMillis() - i * 5_400_000L - 120_000, edit, handoff, thumb, thumb, file)
    }

    @Composable
    private fun Home(state: UiState) = HomeScreen(state, {}, {}, {}, {}, {})

    @Composable
    private fun Prepare(state: UiState) = PrepareScreen(state, {}, {}, {}, {}, {}, {})

    @Composable
    private fun Share(status: ShareStatus, route: ShareRoute = ShareRoute.SNAP_PREVIEW, state: UiState = preparedState()) =
        ShareScreen(ShareState(route, status, state.preview), {}, {}, {}, {}, {})

    @Test fun accueil() = capture("01-accueil") { Home(UiState(snapchatInstalled = true)) }

    @Test fun accueilAvecHistorique() {
        val items = history()
        capture("02-accueil-historique") { Home(UiState(history = items)) }
    }

    @Test fun preparation() {
        val state = preparedState()
        capture("03-preparation") { Prepare(state) }
    }

    @Test fun preparationFondFlou() {
        val state = preparedState(Edit(format = SnapFormat.BLUR)).copy(snapModeEnabled = true)
        capture("04-fond-flou") { Prepare(state) }
    }

    @Test fun recadrage() {
        val state = preparedState()
        capture("05-recadrage") { CropScreen(state.session!!, state.edit, {}, { _, _ -> }) }
    }

    @Test fun conversion() {
        val state = preparedState()
        capture("06-conversion") { Share(ShareStatus.Running(ShareStep.SHARING), state = state) }
    }

    @Test fun transmise() {
        val state = preparedState()
        capture("07-transmise") { Share(ShareStatus.HandedOff, state = state) }
    }

    @Test fun echec() {
        val state = preparedState()
        capture("08-echec") { Share(ShareStatus.Failed(R.string.error_open_snapchat), state = state) }
    }

    @Test fun lens() {
        val state = preparedState()
        capture("12-lens") { Share(ShareStatus.HandedOff, ShareRoute.SNAP_CAMERA, state) }
    }

    @Test fun historique() {
        val items = history()
        capture("09-historique") { HistoryScreen(items, {}, {}, {}, {}, {}) }
    }

    @Test fun connexion() = capture("10-connexion") { SettingsScreen("", false, {}, {}, {}) }

    @Test
    @Config(qualifiers = "fr-w393dp-h851dp-440dpi", fontScale = 1.3f)
    fun grandTexte() {
        val state = preparedState()
        capture("11-grand-texte") { Prepare(state) }
    }
}
