package com.redsnap.app.data

/** Façon d'adapter la photo au cadre 9:16 d'un Snap. */
enum class SnapFormat {
    /** La photo remplit tout l'écran ; ce qui dépasse du 9:16 est coupé. */
    FILL,

    /** La photo entière, posée sur une version floue d'elle-même. */
    BLUR,

    /** La photo entière, sur fond noir. */
    BLACK,
}

/**
 * Rectangle en coordonnées normalisées (0..1), exprimé dans la photo telle que
 * l'utilisateur la voit, c'est-à-dire après rotation.
 */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top

    /** Le même contenu après un quart de tour horaire de la photo. */
    fun rotatedClockwise() = NormRect(1f - bottom, left, 1f - top, right)

    fun rotated(quarterTurns: Int): NormRect =
        (0 until Math.floorMod(quarterTurns, 4)).fold(this) { rect, _ -> rect.rotatedClockwise() }

    companion object {
        val FULL = NormRect(0f, 0f, 1f, 1f)
    }
}

/** Réglages choisis par l'utilisateur. La photo d'origine n'est jamais modifiée. */
data class Edit(
    val crop: NormRect = NormRect.FULL,
    val quarterTurns: Int = 0,
    val format: SnapFormat = SnapFormat.FILL,
)
