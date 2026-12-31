package com.redsnap.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.redsnap.app.data.Edit
import com.redsnap.app.data.HandoffTarget
import com.redsnap.app.data.HistoryStore
import com.redsnap.app.data.NormRect
import com.redsnap.app.data.SnapFormat
import com.redsnap.app.utils.PxSize
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Décodage, rendu et historique avec le vrai moteur graphique d'Android (Skia). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = RedSnapApplication::class)
class ImagePipelineTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val processor = testProcessor()

    /** Quatre quadrants : rouge, vert / bleu, jaune. */
    private fun quadrants(w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val (x, y) = w / 2f to h / 2f
        fun fill(l: Float, t: Float, color: Int) = canvas.drawRect(l, t, l + x, t + y, Paint().apply { this.color = color })
        fill(0f, 0f, Color.RED)
        fill(x, 0f, Color.GREEN)
        fill(0f, y, Color.BLUE)
        fill(x, y, Color.YELLOW)
        return bitmap
    }

    private fun photo(w: Int, h: Int, format: Bitmap.CompressFormat, orientation: Int? = null): File {
        val file = temp.newFile()
        file.outputStream().use { quadrants(w, h).compress(format, 95, it) }
        if (orientation != null) {
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                setAttribute(ExifInterface.TAG_MODEL, "Redmi 15 5G")
                setLatLong(48.85, 2.35)
                saveAttributes()
            }
        }
        return file
    }

    private fun name(color: Int): String {
        val (r, g, b) = Triple(Color.red(color) > 128, Color.green(color) > 128, Color.blue(color) > 128)
        return when {
            r && g && !b -> "jaune"
            r && !g && !b -> "rouge"
            !r && g && !b -> "vert"
            !r && !g && b -> "bleu"
            !r && !g && !b -> "noir"
            else -> "autre"
        }
    }

    /** Couleurs haut-gauche, haut-droite, bas-gauche, bas-droite de la zone centrale [fx]×[fy]. */
    private fun corners(b: Bitmap, fx: Float = 0.8f, fy: Float = 0.8f): List<String> {
        fun at(sx: Int, sy: Int) = name(b.getPixel((b.width * (0.5f + sx * fx / 2)).toInt(), (b.height * (0.5f + sy * fy / 2)).toInt()))
        return listOf(at(-1, -1), at(1, -1), at(-1, 1), at(1, 1))
    }

    @Test
    fun `jpg png et webp sont convertis en 9-16`() {
        for (format in listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP_LOSSY)) {
            val file = photo(3000, 4000, format)
            val loaded = processor.load(file)
            assertEquals(PxSize(3000, 4000), loaded.size)
            val snap = processor.renderFinal(file, loaded.size, Edit())
            assertEquals(1440 to 2560, snap.width to snap.height)
            assertEquals("$format", listOf("rouge", "vert", "bleu", "jaune"), corners(snap))
        }
    }

    @Test
    fun `l'orientation exif est respectee et le cadrage aussi`() {
        // Capteur en paysage, photo tenue en portrait : affichée tournée de 90° horaire.
        val file = photo(4000, 3000, Bitmap.CompressFormat.JPEG, ExifInterface.ORIENTATION_ROTATE_90)
        val loaded = processor.load(file)
        assertEquals(PxSize(3000, 4000), loaded.size)
        assertEquals(listOf("bleu", "rouge", "jaune", "vert"), corners(processor.renderFinal(file, loaded.size, Edit())))

        val topRight = Edit(crop = NormRect(0.55f, 0.05f, 0.95f, 0.45f), format = SnapFormat.BLACK)
        val snap = processor.renderFinal(file, loaded.size, topRight)
        assertEquals(listOf("rouge", "rouge", "rouge", "rouge"), corners(snap, 0.8f, 0.4f))
    }

    @Test
    fun `apercu et rendu final sont identiques pour tous les reglages`() {
        val file = photo(1600, 1200, Bitmap.CompressFormat.PNG)
        val loaded = processor.load(file)
        val expected = mapOf(
            0 to listOf("rouge", "vert", "bleu", "jaune"),
            1 to listOf("bleu", "rouge", "jaune", "vert"),
            2 to listOf("jaune", "bleu", "vert", "rouge"),
            3 to listOf("vert", "jaune", "rouge", "bleu"),
        )
        for (format in SnapFormat.entries) for (turns in 0..3) {
            val edit = Edit(quarterTurns = turns, format = format)
            for (bitmap in listOf(processor.renderPreview(loaded, edit), processor.renderFinal(file, loaded.size, edit))) {
                assertEquals("$edit", expected[turns], corners(bitmap, 0.8f, 0.25f))
            }
        }
    }

    @Test
    fun `fond noir et fond flou entourent la photo entiere`() {
        val file = photo(1600, 900, Bitmap.CompressFormat.PNG)
        val size = processor.load(file).size
        val black = processor.renderFinal(file, size, Edit(format = SnapFormat.BLACK))
        assertEquals("noir", name(black.getPixel(black.width / 4, 20)))
        val blur = processor.renderFinal(file, size, Edit(format = SnapFormat.BLUR))
        val top = blur.getPixel(blur.width / 8, 20)
        assertTrue("fond teinté par la photo", Color.red(top) > 100 && Color.green(top) < 40)
    }

    @Test
    fun `un png transparent devient un fond noir`() {
        val file = temp.newFile()
        file.outputStream().use { Bitmap.createBitmap(500, 900, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val snap = processor.renderFinal(file, PxSize(500, 900), Edit())
        assertEquals(Color.BLACK, snap.getPixel(500, 900))
    }

    @Test
    fun `une photo de 50 megapixels passe`() {
        val file = photo(8160, 6120, Bitmap.CompressFormat.JPEG)
        val loaded = processor.load(file)
        assertTrue(loaded.working.width <= 2048)
        assertEquals(1440, processor.renderFinal(file, loaded.size, Edit()).width)
    }

    @Test
    fun `un fichier qui n'est pas une image est refuse proprement`() {
        val file = temp.newFile().apply { writeText("pas une image") }
        assertThrows(IOException::class.java) { processor.load(file) }
    }

    @Test
    fun `le fichier produit ne contient aucune metadonnee`() {
        val file = photo(2000, 1500, Bitmap.CompressFormat.JPEG, ExifInterface.ORIENTATION_NORMAL)
        val out = temp.newFile()
        processor.writeJpeg(processor.renderFinal(file, processor.load(file).size, Edit()), out)
        val exif = ExifInterface(out)
        assertNull(exif.latLong)
        assertNull(exif.getAttribute(ExifInterface.TAG_MODEL))
        assertNull(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
    }

    @Test
    fun `l'historique garde 12 photos et nettoie les fichiers`() {
        val dir = temp.newFolder()
        val store = HistoryStore(dir, processor)
        val source = photo(400, 300, Bitmap.CompressFormat.JPEG)
        val snap = processor.renderFinal(source, PxSize(400, 300), Edit())
        val edit = Edit(NormRect(0.1f, 0.2f, 0.8f, 0.9f), 3, SnapFormat.BLUR)
        val items = List(HistoryStore.MAX_ITEMS + 2) { store.add(snap, source, edit) }

        val reloaded = HistoryStore(dir, processor).load()
        assertEquals(items.takeLast(12).reversed(), reloaded)
        assertFalse(items.first().snap.exists())
        assertEquals(1080, BitmapFactory.decodeFile(reloaded.first().snap.path).width)

        store.markHandedOff(items.last().id, HandoffTarget.SNAPCHAT)
        assertEquals(HandoffTarget.SNAPCHAT, store.load().first().handoff)
        store.clear()
        assertTrue(store.load().isEmpty())
        assertTrue(File(dir, "history").listFiles().isNullOrEmpty())
    }

    @Test
    fun `un index d'historique corrompu ne bloque pas l'app`() {
        val dir = temp.newFolder()
        File(dir, "history.json").writeText("[{\"id\":")
        assertTrue(HistoryStore(dir, processor).load().isEmpty())
        assertEquals("com.redsnap.app", ApplicationProvider.getApplicationContext<RedSnapApplication>().packageName)
    }
}
