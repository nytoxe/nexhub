package com.redsnap.app

import com.redsnap.app.data.Edit
import com.redsnap.app.data.NormRect
import com.redsnap.app.data.SnapFormat
import com.redsnap.app.utils.Corner
import com.redsnap.app.utils.CropMath
import com.redsnap.app.utils.PxSize
import com.redsnap.app.utils.SnapGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapGeometryTest {
    private val landscape = PxSize(4000, 3000)

    private fun assertRect(expected: NormRect, actual: NormRect) {
        listOf(
            expected.left to actual.left, expected.top to actual.top,
            expected.right to actual.right, expected.bottom to actual.bottom,
        ).forEach { (e, a) -> assertEquals("$expected / $actual", e, a, 1e-4f) }
    }

    @Test
    fun `plein ecran garde un 9-16 centre`() {
        val crop = SnapGeometry.visibleCrop(landscape, Edit())
        assertEquals(9f / 16f, crop.width * 4000 / (crop.height * 3000), 1e-4f)
        assertEquals(0.5f, (crop.left + crop.right) / 2, 1e-4f)
        assertEquals(1f, crop.height, 1e-4f)
    }

    @Test
    fun `la sortie est toujours en 9-16 exact entre 1080 et 1440`() {
        for (size in listOf(PxSize(200, 100), PxSize(1200, 2133), landscape, PxSize(8160, 6120), PxSize(300, 9000))) {
            for (format in SnapFormat.entries) for (turns in 0..3) {
                val out = SnapGeometry.outputSize(size, Edit(format = format, quarterTurns = turns))
                assertEquals(out.width * 16, out.height * 9)
                assertTrue("$out", out.width in 1080..1440)
            }
        }
    }

    @Test
    fun `quatre rotations reviennent au depart`() {
        val rect = NormRect(0.1f, 0.2f, 0.5f, 0.9f)
        assertRect(NormRect(0.1f, 0.1f, 0.8f, 0.5f), rect.rotatedClockwise())
        assertRect(rect, rect.rotated(4))
        assertRect(rect, rect.rotated(1).rotated(-1))
    }

    @Test
    fun `le decodage reste sous la limite memoire et n'agrandit jamais`() {
        val huge = PxSize(16320, 12240) // 200 Mpx
        val zoomed = Edit(crop = NormRect(0.4f, 0.4f, 0.5f, 0.5f))
        val scale = SnapGeometry.decodeScale(huge, zoomed)
        assertTrue(huge.width * scale * huge.height * scale <= 24_100_000f)
        assertEquals(1f, SnapGeometry.decodeScale(PxSize(400, 300), Edit()), 0f)
    }

    @Test
    fun `le cadre ne sort jamais de la photo`() {
        val rect = NormRect(0.2f, 0.2f, 0.6f, 0.8f)
        assertRect(NormRect(0.6f, 0.4f, 1f, 1f), CropMath.move(rect, 5f, 5f))
        for (ratio in listOf(null, 0.42f, 1f, 2.4f)) for (corner in Corner.entries) {
            for (dx in listOf(-3f, -0.1f, 0.1f, 3f)) for (dy in listOf(-3f, 0.05f, 3f)) {
                val out = CropMath.resize(rect, corner, dx, dy, ratio)
                assertTrue("$out", out.left >= -1e-4f && out.top >= -1e-4f && out.right <= 1.0001f && out.bottom <= 1.0001f)
                assertTrue("$out", out.width > 0.03f && out.height > 0.03f)
                if (ratio != null) assertEquals(ratio, out.width / out.height, 1e-3f)
            }
        }
    }
}
