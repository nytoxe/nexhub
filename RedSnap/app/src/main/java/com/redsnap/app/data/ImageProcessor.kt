package com.redsnap.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.redsnap.app.utils.PxSize
import com.redsnap.app.utils.SnapGeometry
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Photo ouverte : dimensions d'origine et version allégée pour l'affichage. */
class LoadedPhoto(val size: PxSize, val working: Bitmap)

/**
 * Décodage et rendu des images. [ImageDecoder] applique lui-même l'orientation EXIF, donc
 * toutes les tailles sont celles de la photo « à l'endroit ».
 *
 * Aucune métadonnée n'est écrite dans le fichier produit : ni fausse origine, ni position GPS.
 *
 * [open] n'est remplacé que dans les tests, dont le simulateur ne sait pas lire un fichier directement.
 */
class ImageProcessor(private val open: (File) -> ImageDecoder.Source = ImageDecoder::createSource) {

    @Throws(IOException::class)
    fun load(file: File): LoadedPhoto {
        var size = PxSize(1, 1)
        val bitmap = ImageDecoder.decodeBitmap(open(file)) { decoder, info, _ ->
            size = PxSize(info.size.width, info.size.height)
            decoder.configure()
            val scale = min(1f, WORKING_MAX_SIDE / max(size.width, size.height).toFloat())
            decoder.setTargetSize(scaled(size.width, scale), scaled(size.height, scale))
        }
        return LoadedPhoto(size, bitmap)
    }

    /** Aperçu fidèle : même rendu que le fichier final, en plus petit. */
    fun renderPreview(photo: LoadedPhoto, edit: Edit): Bitmap {
        val source = sourceCrop(photo.size, edit)
        val w = photo.working.width
        val h = photo.working.height
        return compose(photo.working, source.toPixels(w, h), edit, PxSize(PREVIEW_WIDTH, PREVIEW_WIDTH / 9 * 16))
    }

    /** Rendu final à partir du fichier d'origine, en pleine qualité. */
    @Throws(IOException::class)
    fun renderFinal(file: File, size: PxSize, edit: Edit): Bitmap {
        val scale = SnapGeometry.decodeScale(size, edit)
        val target = PxSize(scaled(size.width, scale), scaled(size.height, scale))
        val crop = sourceCrop(size, edit).toPixels(target.width, target.height)
        val decoded = ImageDecoder.decodeBitmap(open(file)) { decoder, _, _ ->
            decoder.configure()
            decoder.setTargetSize(target.width, target.height)
            decoder.crop = crop
        }
        return try {
            compose(decoded, Rect(0, 0, decoded.width, decoded.height), edit, SnapGeometry.outputSize(size, edit))
        } finally {
            decoded.recycle()
        }
    }

    @Throws(IOException::class)
    fun writeJpeg(bitmap: Bitmap, file: File, quality: Int = JPEG_QUALITY) {
        FileOutputStream(file).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                throw IOException("Compression JPEG impossible")
            }
            out.fd.sync()
        }
    }

    /** Cadrage visible, ramené dans le repère de la photo avant la rotation de l'utilisateur. */
    private fun sourceCrop(size: PxSize, edit: Edit): NormRect =
        SnapGeometry.visibleCrop(size, edit).rotated(-edit.quarterTurns)

    private fun compose(source: Bitmap, from: Rect, edit: Edit, output: PxSize): Bitmap {
        val content = SnapGeometry.rotatedSize(PxSize(from.width(), from.height()), edit.quarterTurns)
        val drawn = if (edit.format == SnapFormat.FILL) output else SnapGeometry.fitCentered(content, output)
        val left = (output.width - drawn.width) / 2f
        val top = (output.height - drawn.height) / 2f

        val result = Bitmap.createBitmap(output.width, output.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.BLACK)
        if (edit.format == SnapFormat.BLUR) drawBlurredBackground(canvas, source, from, edit, output)
        drawPart(canvas, source, from, edit.quarterTurns, RectF(left, top, left + drawn.width, top + drawn.height))
        return result
    }

    /** Dessine la zone [from] de [source], tournée de [quarterTurns], exactement dans [to]. */
    private fun drawPart(canvas: Canvas, source: Bitmap, from: Rect, quarterTurns: Int, to: RectF) {
        val matrix = Matrix().apply {
            postTranslate(-from.exactCenterX(), -from.exactCenterY())
            postRotate(90f * quarterTurns)
            val sideways = quarterTurns % 2 != 0
            val w = if (sideways) from.height() else from.width()
            val h = if (sideways) from.width() else from.height()
            postScale(to.width() / w, to.height() / h)
            postTranslate(to.centerX(), to.centerY())
        }
        canvas.save()
        canvas.clipRect(to)
        canvas.drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        canvas.restore()
    }

    /**
     * Fond flou : la photo est réduite, floutée puis agrandie. Peu coûteux, et identique
     * sur toutes les versions d'Android (RenderEffect n'existe qu'à partir d'Android 12).
     */
    private fun drawBlurredBackground(canvas: Canvas, source: Bitmap, from: Rect, edit: Edit, output: PxSize) {
        val small = Bitmap.createBitmap(BLUR_WIDTH, BLUR_WIDTH / 9 * 16, Bitmap.Config.ARGB_8888)
        val content = SnapGeometry.rotatedSize(PxSize(from.width(), from.height()), edit.quarterTurns)
        val scale = max(small.width.toFloat() / content.width, small.height.toFloat() / content.height)
        val w = content.width * scale
        val h = content.height * scale
        val x = (small.width - w) / 2
        val y = (small.height - h) / 2
        Canvas(small).apply {
            drawColor(Color.BLACK)
            drawPart(this, source, from, edit.quarterTurns, RectF(x, y, x + w, y + h))
        }
        repeat(3) { boxBlur(small, radius = 6) }
        canvas.drawBitmap(
            small,
            null,
            RectF(0f, 0f, output.width.toFloat(), output.height.toFloat()),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        canvas.drawColor(Color.argb(90, 0, 0, 0))
        small.recycle()
    }

    private fun boxBlur(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        val pass = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        blurLines(pixels, pass, lines = h, length = w, lineStep = w, step = 1, radius)
        blurLines(pass, pixels, lines = w, length = h, lineStep = 1, step = w, radius)
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun blurLines(src: IntArray, dst: IntArray, lines: Int, length: Int, lineStep: Int, step: Int, radius: Int) {
        val count = 2 * radius + 1
        for (line in 0 until lines) {
            val start = line * lineStep
            for (i in 0 until length) {
                var r = 0
                var g = 0
                var b = 0
                for (k in -radius..radius) {
                    val color = src[start + (i + k).coerceIn(0, length - 1) * step]
                    r += Color.red(color)
                    g += Color.green(color)
                    b += Color.blue(color)
                }
                dst[start + i * step] = Color.rgb(r / count, g / count, b / count)
            }
        }
    }

    private fun ImageDecoder.configure() {
        // Mémoire logicielle : nécessaire pour redessiner l'image. sRGB : couleurs justes partout.
        allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }

    private fun scaled(value: Int, scale: Float) = (value * scale).roundToInt().coerceAtLeast(1)

    private fun NormRect.toPixels(w: Int, h: Int): Rect {
        val l = (left * w).roundToInt().coerceIn(0, w - 1)
        val t = (top * h).roundToInt().coerceIn(0, h - 1)
        return Rect(
            l,
            t,
            (right * w).roundToInt().coerceIn(l + 1, w),
            (bottom * h).roundToInt().coerceIn(t + 1, h),
        )
    }

    companion object {
        const val JPEG_QUALITY = 95
        private const val WORKING_MAX_SIDE = 2048f
        private const val PREVIEW_WIDTH = 720
        private const val BLUR_WIDTH = 72
    }
}
