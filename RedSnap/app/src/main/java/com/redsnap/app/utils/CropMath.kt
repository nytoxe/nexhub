package com.redsnap.app.utils

import com.redsnap.app.data.NormRect
import kotlin.math.max

enum class Corner(val isLeft: Boolean, val isTop: Boolean) {
    TOP_LEFT(true, true),
    TOP_RIGHT(false, true),
    BOTTOM_LEFT(true, false),
    BOTTOM_RIGHT(false, false),
}

/** Déplacement et redimensionnement du cadre de recadrage, en coordonnées normalisées. */
object CropMath {
    const val MIN_SIZE = 0.1f

    fun move(rect: NormRect, dx: Float, dy: Float): NormRect {
        val left = (rect.left + dx).coerceIn(0f, max(0f, 1f - rect.width))
        val top = (rect.top + dy).coerceIn(0f, max(0f, 1f - rect.height))
        return NormRect(left, top, left + rect.width, top + rect.height)
    }

    /**
     * Tire un coin ; le coin opposé reste fixe.
     * [ratio] : proportion largeur/hauteur **normalisée** à conserver, ou null si libre.
     */
    fun resize(rect: NormRect, corner: Corner, dx: Float, dy: Float, ratio: Float?): NormRect {
        val anchorX = if (corner.isLeft) rect.right else rect.left
        val anchorY = if (corner.isTop) rect.bottom else rect.top
        val maxW = if (corner.isLeft) anchorX else 1f - anchorX
        val maxH = if (corner.isTop) anchorY else 1f - anchorY

        var w = rect.width + if (corner.isLeft) -dx else dx
        var h = rect.height + if (corner.isTop) -dy else dy
        if (ratio == null) {
            w = clamp(w, maxW)
            h = clamp(h, maxH)
        } else {
            // La plus petite dimension respecte MIN_SIZE, la plus grande reste dans la photo.
            val limit = minOf(maxW, maxH * ratio)
            w = max(w, h * ratio).coerceAtLeast(max(MIN_SIZE, MIN_SIZE * ratio)).coerceAtMost(limit)
            h = w / ratio
        }
        val left = if (corner.isLeft) anchorX - w else anchorX
        val top = if (corner.isTop) anchorY - h else anchorY
        return NormRect(left, top, left + w, top + h)
    }

    private fun clamp(size: Float, max: Float) = size.coerceAtLeast(MIN_SIZE).coerceAtMost(max)
}
