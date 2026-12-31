package com.redsnap.app.utils

import com.redsnap.app.data.Edit
import com.redsnap.app.data.NormRect
import com.redsnap.app.data.SnapFormat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class PxSize(val width: Int, val height: Int) {
    val ratio get() = width.toFloat() / height
}

/** Calculs purs (sans Android) de cadrage et de résolution. */
object SnapGeometry {
    /** Snapchat recommande le 9:16 pour les contenus plein écran. */
    const val SNAP_RATIO = 9f / 16f

    private const val MIN_WIDTH = 1080
    private const val MAX_WIDTH = 1440

    /** Au-delà, le décodage est réduit pour protéger la mémoire du téléphone. */
    private const val MAX_DECODE_PIXELS = 24_000_000f

    fun rotatedSize(source: PxSize, quarterTurns: Int) =
        if (quarterTurns % 2 == 0) source else PxSize(source.height, source.width)

    /** Plus grand rectangle de proportion [ratio] (largeur/hauteur en pixels) centré dans [within]. */
    fun centeredCrop(photo: PxSize, ratio: Float, within: NormRect = NormRect.FULL): NormRect {
        val w = within.width * photo.width
        val h = within.height * photo.height
        val cropW = min(w, h * ratio) / photo.width
        val cropH = min(h, w / ratio) / photo.height
        val left = within.left + (within.width - cropW) / 2
        val top = within.top + (within.height - cropH) / 2
        return NormRect(left, top, left + cropW, top + cropH)
    }

    /** Partie de la photo (déjà tournée) réellement visible dans le Snap. */
    fun visibleCrop(source: PxSize, edit: Edit): NormRect =
        if (edit.format == SnapFormat.FILL) {
            centeredCrop(rotatedSize(source, edit.quarterTurns), SNAP_RATIO, edit.crop)
        } else {
            edit.crop
        }

    /**
     * Taille finale, toujours en 9:16 exact. Elle suit la définition de la photo, entre
     * 1080×1920 et 1440×2560 : pas de détail perdu inutilement, pas de fichier démesuré.
     */
    fun outputSize(source: PxSize, edit: Edit): PxSize {
        val photo = rotatedSize(source, edit.quarterTurns)
        val crop = visibleCrop(source, edit)
        val native = max(crop.width * photo.width, crop.height * photo.height * SNAP_RATIO)
        val unit = native.roundToInt().coerceIn(MIN_WIDTH, MAX_WIDTH) / 9
        return PxSize(unit * 9, unit * 16)
    }

    /** Emplacement (en pixels) d'un contenu [content] centré et entièrement visible dans [canvas]. */
    fun fitCentered(content: PxSize, canvas: PxSize): PxSize {
        val scale = min(canvas.width.toFloat() / content.width, canvas.height.toFloat() / content.height)
        return PxSize(
            (content.width * scale).roundToInt().coerceIn(1, canvas.width),
            (content.height * scale).roundToInt().coerceIn(1, canvas.height),
        )
    }

    /** Réduction à appliquer au décodage : juste assez de pixels pour la sortie, jamais d'agrandissement. */
    fun decodeScale(source: PxSize, edit: Edit): Float {
        val photo = rotatedSize(source, edit.quarterTurns)
        val crop = visibleCrop(source, edit)
        val content = PxSize(
            (crop.width * photo.width).roundToInt().coerceAtLeast(1),
            (crop.height * photo.height).roundToInt().coerceAtLeast(1),
        )
        val drawn = fitCentered(content, outputSize(source, edit))
        val useful = drawn.width.toFloat() / content.width
        val memory = sqrt(MAX_DECODE_PIXELS / (source.width.toFloat() * source.height))
        return minOf(1f, useful, memory)
    }
}
