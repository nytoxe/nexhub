package com.redsnap.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.redsnap.app.R
import com.redsnap.app.data.Edit
import com.redsnap.app.data.NormRect
import com.redsnap.app.data.SnapFormat
import com.redsnap.app.ui.components.PrimaryButton
import com.redsnap.app.ui.components.ScreenHeader
import com.redsnap.app.ui.components.Segments
import com.redsnap.app.ui.components.ToolButton
import com.redsnap.app.ui.theme.RedSnapColors
import com.redsnap.app.utils.Corner
import com.redsnap.app.utils.CropMath
import com.redsnap.app.utils.PxSize
import com.redsnap.app.utils.SnapGeometry
import com.redsnap.app.viewmodel.Session
import kotlin.math.min

/** Proportion du cadre, largeur/hauteur en pixels ; null = libre. */
private enum class CropRatio(val value: Float?) { SNAP(SnapGeometry.SNAP_RATIO), FREE(null), SQUARE(1f) }

@Composable
fun CropScreen(session: Session, edit: Edit, onBack: () -> Unit, onApply: (NormRect, Int) -> Unit) {
    val size = session.photo.size
    val startsAsSnap = edit.format == SnapFormat.FILL
    var turns by remember { mutableIntStateOf(edit.quarterTurns) }
    var ratio by remember { mutableStateOf(if (startsAsSnap) CropRatio.SNAP else CropRatio.FREE) }
    var crop by remember { mutableStateOf(SnapGeometry.visibleCrop(size, edit)) }

    fun frame(newRatio: CropRatio, quarterTurns: Int) = newRatio.value
        ?.let { SnapGeometry.centeredCrop(SnapGeometry.rotatedSize(size, quarterTurns), it) }

    val photo = remember(turns) { session.photo.working.rotated(turns) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.crop_title), onBack)
        CropArea(
            photo,
            crop,
            normalizedRatio = ratio.value?.let { it / SnapGeometry.rotatedSize(size, turns).ratio },
            onCrop = { crop = it },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        Column(
            Modifier.padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Segments(
                listOf(
                    CropRatio.SNAP to stringResource(R.string.crop_snap),
                    CropRatio.FREE to stringResource(R.string.crop_free),
                    CropRatio.SQUARE to stringResource(R.string.crop_square),
                ),
                ratio,
                { selected ->
                    ratio = selected
                    frame(selected, turns)?.let { crop = it }
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolButton(
                    R.drawable.ic_rotate,
                    stringResource(R.string.crop_rotate),
                    {
                        turns = (turns + 1) % 4
                        crop = frame(ratio, turns) ?: crop.rotatedClockwise()
                    },
                    Modifier.weight(1f),
                )
                ToolButton(
                    R.drawable.ic_reset,
                    stringResource(R.string.crop_reset),
                    {
                        turns = 0
                        crop = frame(ratio, 0) ?: NormRect.FULL
                    },
                    Modifier.weight(1f),
                )
            }
            PrimaryButton(stringResource(R.string.crop_apply), { onApply(crop, turns) })
        }
    }
}

@Composable
private fun CropArea(
    photo: Bitmap,
    crop: NormRect,
    normalizedRatio: Float?,
    onCrop: (NormRect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val image = remember(photo) { photo.asImageBitmap() }
    val description = stringResource(R.string.crop_area)
    // Marge : les poignées restent loin des bords, où HyperOS détecte le geste « retour ».
    BoxWithConstraints(modifier.padding(horizontal = 28.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val shown = with(density) {
            SnapGeometry.fitCentered(PxSize(photo.width, photo.height), PxSize(maxWidth.roundToPx(), maxHeight.roundToPx()))
        }
        val currentCrop by rememberUpdatedState(crop)
        val currentRatio by rememberUpdatedState(normalizedRatio)
        val currentOnCrop by rememberUpdatedState(onCrop)

        Canvas(
            with(density) { Modifier.size(shown.width.toDp(), shown.height.toDp()) }
                .semantics { contentDescription = description }
                .systemGestureExclusion()
                .pointerInput(shown) {
                    val touchRadius = 44.dp.toPx()
                    var corner: Corner? = null
                    var moving = false
                    // Geste cumulé depuis le début : le cadre suit le doigt même après une butée.
                    var start = currentCrop
                    var total = Offset.Zero
                    detectDragGestures(
                        onDragStart = { point ->
                            start = currentCrop
                            total = Offset.Zero
                            val rect = start.toRect(size.width.toFloat(), size.height.toFloat())
                            corner = Corner.entries
                                .minBy { (rect.point(it) - point).getDistance() }
                                .takeIf { (rect.point(it) - point).getDistance() <= touchRadius }
                            moving = corner == null && rect.contains(point)
                        },
                    ) { change, delta ->
                        change.consume()
                        total += delta
                        val dx = total.x / size.width
                        val dy = total.y / size.height
                        val grabbed = corner
                        if (grabbed != null) {
                            currentOnCrop(CropMath.resize(start, grabbed, dx, dy, currentRatio))
                        } else if (moving) {
                            currentOnCrop(CropMath.move(start, dx, dy))
                        }
                    }
                },
        ) {
            drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            drawCropFrame(crop.toRect(size.width, size.height))
        }
    }
}

private fun DrawScope.drawCropFrame(rect: Rect) {
    val shade = RedSnapColors.Black.copy(alpha = 0.72f)
    drawRect(shade, Offset.Zero, Size(size.width, rect.top))
    drawRect(shade, Offset(0f, rect.bottom), Size(size.width, size.height - rect.bottom))
    drawRect(shade, Offset(0f, rect.top), Size(rect.left, rect.height))
    drawRect(shade, Offset(rect.right, rect.top), Size(size.width - rect.right, rect.height))

    val thin = 1.dp.toPx()
    val grid = RedSnapColors.White.copy(alpha = 0.35f)
    for (i in 1..2) {
        val x = rect.left + rect.width * i / 3
        val y = rect.top + rect.height * i / 3
        drawLine(grid, Offset(x, rect.top), Offset(x, rect.bottom), thin)
        drawLine(grid, Offset(rect.left, y), Offset(rect.right, y), thin)
    }
    drawRect(RedSnapColors.White, rect.topLeft, rect.size, style = Stroke(1.5.dp.toPx()))

    val arm = min(22.dp.toPx(), min(rect.width, rect.height) / 3)
    val stroke = 5.dp.toPx()
    Corner.entries.forEach { corner ->
        val point = rect.point(corner)
        val dx = if (corner.isLeft) arm else -arm
        val dy = if (corner.isTop) arm else -arm
        drawLine(RedSnapColors.Red, point, point + Offset(dx, 0f), stroke, StrokeCap.Round)
        drawLine(RedSnapColors.Red, point, point + Offset(0f, dy), stroke, StrokeCap.Round)
    }
}

private fun NormRect.toRect(w: Float, h: Float) = Rect(left * w, top * h, right * w, bottom * h)

private fun Rect.point(corner: Corner) =
    Offset(if (corner.isLeft) left else right, if (corner.isTop) top else bottom)

private fun Bitmap.rotated(quarterTurns: Int): Bitmap =
    if (quarterTurns == 0) this
    else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(90f * quarterTurns) }, true)
