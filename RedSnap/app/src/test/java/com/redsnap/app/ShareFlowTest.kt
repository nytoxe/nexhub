package com.redsnap.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.redsnap.app.data.HandoffTarget
import com.redsnap.app.data.HistoryStore
import com.redsnap.app.data.ShareRoute
import com.redsnap.app.data.SnapFormat
import com.redsnap.app.data.SnapSettings
import com.redsnap.app.data.SnapchatSharer
import com.redsnap.app.viewmodel.RedSnapViewModel
import com.redsnap.app.viewmodel.Screen
import com.redsnap.app.viewmodel.ShareRequest
import com.redsnap.app.viewmodel.ShareStatus
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val CLIENT_ID = "11111111-2222-3333-4444-555555555555"

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = RedSnapApplication::class)
class ShareFlowTest {
    private val app = ApplicationProvider.getApplicationContext<RedSnapApplication>()
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val saved = SavedStateHandle()
    private val processor = testProcessor()
    private val history = HistoryStore(app.filesDir, processor)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(handle: SavedStateHandle = saved) =
        RedSnapViewModel(handle, processor, app.importer, history, app.settings, app.sharer, app.gallery, dispatcher)

    private fun installSnapchat() = shadowOf(app.packageManager).installPackage(
        PackageInfo().apply {
            packageName = SnapchatSharer.PACKAGE
            applicationInfo = ApplicationInfo().apply { packageName = SnapchatSharer.PACKAGE; enabled = true }
        },
    )

    private fun photoUri(): Uri {
        val file = File(app.cacheDir, "galerie.jpg")
        file.outputStream().use { Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return Uri.fromFile(file)
    }

    private suspend fun RedSnapViewModel.importAndConvert(route: ShareRoute = ShareRoute.SNAPCHAT_SHARE): ShareRequest {
        importPhoto(photoUri())
        scope.advanceTimeBy(1_000)
        assertEquals(Screen.PREPARE, state.value.screen)
        convert()
        if (state.value.showSnapGuide) chooseRoute(route)
        return shareRequests.first()
    }

    @Test
    fun `transmise seulement quand l'autre app est vraiment ouverte`() = scope.runTest {
        installSnapchat()
        val vm = viewModel()
        val request = vm.importAndConvert()
        assertEquals(ShareRoute.SNAPCHAT_SHARE, request.route)
        assertTrue(vm.state.value.share?.status is ShareStatus.Running)
        assertNull(vm.state.value.history.single().handoff)

        vm.onAppPaused()
        vm.onAppStopped()
        advanceTimeBy(100)
        assertEquals(ShareStatus.HandedOff, vm.state.value.share?.status)
        assertEquals(HandoffTarget.SNAPCHAT, vm.state.value.history.single().handoff)
        vm.onAppResumed()
        assertEquals(ShareStatus.HandedOff, vm.state.value.share?.status)
    }

    @Test
    fun `refus de la fenetre HyperOS signale comme echec`() = scope.runTest {
        installSnapchat()
        val vm = viewModel()
        vm.importAndConvert()
        vm.onAppPaused()
        advanceTimeBy(20_000) // l'utilisateur prend son temps
        assertTrue(vm.state.value.share?.status is ShareStatus.Running)
        vm.onAppResumed()
        assertEquals(ShareStatus.Failed(R.string.error_open_snapchat), vm.state.value.share?.status)
        assertNull(vm.state.value.history.single().handoff)
    }

    @Test
    fun `sans reaction le partage echoue au bout du delai`() = scope.runTest {
        installSnapchat()
        val vm = viewModel()
        vm.importAndConvert()
        advanceTimeBy(6_000)
        assertEquals(ShareStatus.Failed(R.string.error_open_snapchat), vm.state.value.share?.status)
        // Quitter l'app ensuite ne transforme pas l'échec en succès.
        vm.onAppStopped()
        assertTrue(vm.state.value.share?.status is ShareStatus.Failed)
    }

    @Test
    fun `snapchat absent propose une autre voie`() = scope.runTest {
        val vm = viewModel()
        vm.importPhoto(photoUri())
        advanceTimeBy(1_000)
        vm.convert()
        assertTrue(vm.state.value.showSnapchatMissing)
        assertEquals(Screen.PREPARE, vm.state.value.screen)
        vm.chooseRoute(ShareRoute.SHARE_SHEET)
        assertEquals(ShareRoute.SHARE_SHEET, vm.shareRequests.first().route)
        assertFalse(vm.state.value.showSnapchatMissing)
    }

    @Test
    fun `sans client id la photo est enregistree avant d'ouvrir snapchat`() = scope.runTest {
        installSnapchat()
        val vm = viewModel()
        val request = vm.importAndConvert(ShareRoute.SNAP_CAMERA)
        assertEquals(ShareRoute.SNAP_CAMERA, request.route)
        val inserted = shadowOf(app.contentResolver).insertStatements.single()
        assertEquals("RedSnap-${request.item.id}.jpg", inserted.contentValues.getAsString("_display_name"))
        vm.onAppPaused()
        vm.onAppStopped()
        advanceTimeBy(100)
        assertEquals(HandoffTarget.GALLERY, vm.state.value.history.single().handoff)
    }

    @Test
    fun `mode snap direct conforme a creative kit lite`() = scope.runTest {
        installSnapchat()
        app.settings.clientId = CLIENT_ID
        val request = viewModel().importAndConvert()
        assertEquals(ShareRoute.SNAP_PREVIEW, request.route)

        val intent = app.sharer.intent(request.route, request.item.snap, request.clientId)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("com.snapchat.android", intent.`package`)
        assertEquals("snapchat://creativekit/preview", intent.dataString)
        assertEquals("image/*", intent.type)
        assertEquals(CLIENT_ID, intent.getStringExtra("CLIENT_ID"))
        assertTrue(intent.hasExtra("RESULT_INTENT"))
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)

        val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("content", uri.scheme)
        assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
        assertEquals("image/jpeg", app.contentResolver.getType(uri))
        assertTrue(app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }.contentEquals(request.item.snap.readBytes()))
    }

    @Test
    fun `la photo en cours survit a la fermeture par le systeme`() = scope.runTest {
        val vm = viewModel()
        vm.importPhoto(photoUri())
        advanceTimeBy(1_000)
        vm.setFormat(SnapFormat.BLUR)

        val restored = viewModel(saved)
        advanceTimeBy(1_000)
        assertEquals(Screen.PREPARE, restored.state.value.screen)
        assertNotNull(restored.state.value.preview)
        assertEquals(SnapFormat.BLUR, restored.state.value.edit.format)

        restored.back()
        runCurrent()
        assertTrue(File(app.cacheDir, "import").listFiles().isNullOrEmpty())
    }

    @Test
    fun `une photo illisible affiche un message sans planter`() = scope.runTest {
        val vm = viewModel()
        vm.importPhoto(Uri.fromFile(File(app.cacheDir, "absente.jpg")))
        advanceTimeBy(500)
        assertEquals(R.string.error_read, vm.state.value.error)

        val text = File(app.cacheDir, "texte.jpg").apply { writeText("bonjour") }
        vm.importPhoto(Uri.fromFile(text))
        advanceTimeBy(500)
        assertEquals(R.string.error_format, vm.state.value.error)
        assertEquals(Screen.HOME, vm.state.value.screen)
    }

    @Test
    fun `format du client id`() {
        assertTrue(SnapSettings.isValid(CLIENT_ID))
        assertFalse(SnapSettings.isValid(""))
        assertFalse(SnapSettings.isValid("$CLIENT_ID "))
        assertFalse(SnapSettings.isValid("mon-id"))
    }
}
