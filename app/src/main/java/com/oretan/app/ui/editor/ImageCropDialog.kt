package com.oretan.app.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.oretan.app.data.NoteImageItem
import com.oretan.app.ui.theme.OretanColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class CropHandle {
    NONE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    LEFT,
    RIGHT,
    TOP,
    BOTTOM,
    MOVE,
}

/**
 * Minimalist, zero-dependency full-screen non-destructive image cropper.
 * Supports dragging all 4 corners, all 4 edges, or the interior box with generous touch slop.
 */
@Composable
fun ImageCropDialog(
    imageItem: NoteImageItem,
    onDismiss: () -> Unit,
    onApplyCrop: (
        cropLeft: Float,
        cropTop: Float,
        cropRight: Float,
        cropBottom: Float,
        pixelWidth: Int,
        pixelHeight: Int,
    ) -> Unit,
) {
    var loadedBitmap by remember(imageItem.filePath) { mutableStateOf<Bitmap?>(null) }
    var loadFailed by remember(imageItem.filePath) { mutableStateOf(false) }

    LaunchedEffect(imageItem.filePath) {
        val bmp = withContext(Dispatchers.IO) {
            val file = File(imageItem.filePath)
            if (!file.exists()) return@withContext null
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = if (file.extension.equals("png", ignoreCase = true)) {
                    Bitmap.Config.ARGB_8888
                } else {
                    Bitmap.Config.RGB_565
                }
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }
        if (bmp != null) {
            loadedBitmap = bmp
        } else {
            loadFailed = true
        }
    }

    DisposableEffect(loadedBitmap) {
        val bmp = loadedBitmap
        onDispose {
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }

    var cropLeft by remember(imageItem.id) { mutableFloatStateOf(imageItem.cropLeft.coerceIn(0f, 0.92f)) }
    var cropTop by remember(imageItem.id) { mutableFloatStateOf(imageItem.cropTop.coerceIn(0f, 0.92f)) }
    var cropRight by remember(imageItem.id) { mutableFloatStateOf(imageItem.cropRight.coerceIn(0.08f, 1f)) }
    var cropBottom by remember(imageItem.id) { mutableFloatStateOf(imageItem.cropBottom.coerceIn(0.08f, 1f)) }

    val isModified = cropLeft > 0.005f || cropTop > 0.005f || cropRight < 0.995f || cropBottom < 0.995f

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF141517))
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Minimalist dark top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Batal potong",
                        tint = OretanColors.TextPrimary,
                    )
                }

                Text(
                    text = "Potong gambar",
                    color = OretanColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 4.dp),
                )

                if (isModified) {
                    TextButton(
                        onClick = {
                            cropLeft = 0f
                            cropTop = 0f
                            cropRight = 1f
                            cropBottom = 1f
                        },
                    ) {
                        Text(
                            text = "Reset",
                            color = OretanColors.TextSecondary,
                            fontSize = 14.sp,
                        )
                    }
                }

                Surface(
                    onClick = {
                        val bmp = loadedBitmap
                        if (bmp != null && !bmp.isRecycled) {
                            onApplyCrop(
                                cropLeft,
                                cropTop,
                                cropRight,
                                cropBottom,
                                bmp.width,
                                bmp.height,
                            )
                        } else {
                            onDismiss()
                        }
                    },
                    enabled = loadedBitmap != null,
                    color = OretanColors.PillLight,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.padding(end = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Terapkan potongan",
                            tint = OretanColors.PillLightText,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Terapkan",
                            color = OretanColors.PillLightText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Interactive crop canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = loadedBitmap
                when {
                    loadFailed -> {
                        Text(
                            text = "Gambar tidak dapat dimuat",
                            color = OretanColors.TextSecondary,
                            fontSize = 14.sp,
                        )
                    }
                    bmp == null || bmp.isRecycled -> {
                        CircularProgressIndicator(color = OretanColors.PillLight)
                    }
                    else -> {
                        val composeImage = remember(bmp) { bmp.asImageBitmap() }
                        val density = LocalDensity.current
                        val cornerHitPx = with(density) { 38.dp.toPx() }
                        val edgeHitPx = with(density) { 30.dp.toPx() }
                        val bracketLenPx = with(density) { 22.dp.toPx() }
                        val bracketStrokePx = with(density) { 3.5.dp.toPx() }
                        val edgeBarLenPx = with(density) { 24.dp.toPx() }
                        val borderStrokePx = with(density) { 1.5.dp.toPx() }

                        var canvasSize by remember { mutableStateOf(IntSize.Zero) }

                        // Compute exact fitted image rectangle inside canvasSize
                        fun fittedRect(containerW: Float, containerH: Float): FloatArray {
                            if (containerW <= 0f || containerH <= 0f) return floatArrayOf(0f, 0f, 1f, 1f)
                            val scale = minOf(
                                containerW / bmp.width.coerceAtLeast(1),
                                containerH / bmp.height.coerceAtLeast(1),
                            )
                            val drawW = bmp.width * scale
                            val drawH = bmp.height * scale
                            val left = (containerW - drawW) * 0.5f
                            val top = (containerH - drawH) * 0.5f
                            return floatArrayOf(left, top, drawW, drawH)
                        }

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .onSizeChanged { canvasSize = it }
                                .pointerInput(bmp) {
                                    awaitEachGesture {
                                        var activeHandle = CropHandle.NONE
                                        var startTouch = Offset.Zero
                                        var startL = 0f
                                        var startT = 0f
                                        var startR = 1f
                                        var startB = 1f
                                        val minSpan = 0.06f

                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Main)
                                            val pressed = event.changes.filter { it.pressed }
                                            if (pressed.isEmpty()) break
                                            val change = pressed.first()

                                            val rect = fittedRect(
                                                canvasSize.width.toFloat(),
                                                canvasSize.height.toFloat(),
                                            )
                                            val imgL = rect[0]
                                            val imgT = rect[1]
                                            val imgW = rect[2].coerceAtLeast(1f)
                                            val imgH = rect[3].coerceAtLeast(1f)

                                            if (activeHandle == CropHandle.NONE) {
                                                val px = change.position.x
                                                val py = change.position.y
                                                val cL = imgL + cropLeft * imgW
                                                val cT = imgT + cropTop * imgH
                                                val cR = imgL + cropRight * imgW
                                                val cB = imgT + cropBottom * imgH

                                                activeHandle = when {
                                                    hypot(px - cL, py - cT) <= cornerHitPx -> CropHandle.TOP_LEFT
                                                    hypot(px - cR, py - cT) <= cornerHitPx -> CropHandle.TOP_RIGHT
                                                    hypot(px - cL, py - cB) <= cornerHitPx -> CropHandle.BOTTOM_LEFT
                                                    hypot(px - cR, py - cB) <= cornerHitPx -> CropHandle.BOTTOM_RIGHT
                                                    abs(py - cT) <= edgeHitPx && px in (cL - edgeHitPx)..(cR + edgeHitPx) ->
                                                        CropHandle.TOP
                                                    abs(py - cB) <= edgeHitPx && px in (cL - edgeHitPx)..(cR + edgeHitPx) ->
                                                        CropHandle.BOTTOM
                                                    abs(px - cL) <= edgeHitPx && py in (cT - edgeHitPx)..(cB + edgeHitPx) ->
                                                        CropHandle.LEFT
                                                    abs(px - cR) <= edgeHitPx && py in (cT - edgeHitPx)..(cB + edgeHitPx) ->
                                                        CropHandle.RIGHT
                                                    px in cL..cR && py in cT..cB -> CropHandle.MOVE
                                                    else -> CropHandle.NONE
                                                }
                                                startTouch = change.position
                                                startL = cropLeft
                                                startT = cropTop
                                                startR = cropRight
                                                startB = cropBottom
                                                if (activeHandle == CropHandle.NONE) {
                                                    break
                                                }
                                                change.consume()
                                            } else {
                                                val dxNorm = (change.position.x - startTouch.x) / imgW
                                                val dyNorm = (change.position.y - startTouch.y) / imgH

                                                when (activeHandle) {
                                                    CropHandle.TOP_LEFT -> {
                                                        cropLeft = (startL + dxNorm).coerceIn(0f, startR - minSpan)
                                                        cropTop = (startT + dyNorm).coerceIn(0f, startB - minSpan)
                                                    }
                                                    CropHandle.TOP_RIGHT -> {
                                                        cropRight = (startR + dxNorm).coerceIn(startL + minSpan, 1f)
                                                        cropTop = (startT + dyNorm).coerceIn(0f, startB - minSpan)
                                                    }
                                                    CropHandle.BOTTOM_LEFT -> {
                                                        cropLeft = (startL + dxNorm).coerceIn(0f, startR - minSpan)
                                                        cropBottom = (startB + dyNorm).coerceIn(startT + minSpan, 1f)
                                                    }
                                                    CropHandle.BOTTOM_RIGHT -> {
                                                        cropRight = (startR + dxNorm).coerceIn(startL + minSpan, 1f)
                                                        cropBottom = (startB + dyNorm).coerceIn(startT + minSpan, 1f)
                                                    }
                                                    CropHandle.LEFT -> {
                                                        cropLeft = (startL + dxNorm).coerceIn(0f, startR - minSpan)
                                                    }
                                                    CropHandle.RIGHT -> {
                                                        cropRight = (startR + dxNorm).coerceIn(startL + minSpan, 1f)
                                                    }
                                                    CropHandle.TOP -> {
                                                        cropTop = (startT + dyNorm).coerceIn(0f, startB - minSpan)
                                                    }
                                                    CropHandle.BOTTOM -> {
                                                        cropBottom = (startB + dyNorm).coerceIn(startT + minSpan, 1f)
                                                    }
                                                    CropHandle.MOVE -> {
                                                        val boxW = startR - startL
                                                        val boxH = startB - startT
                                                        val newL = (startL + dxNorm).coerceIn(0f, 1f - boxW)
                                                        val newT = (startT + dyNorm).coerceIn(0f, 1f - boxH)
                                                        cropLeft = newL
                                                        cropTop = newT
                                                        cropRight = newL + boxW
                                                        cropBottom = newT + boxH
                                                    }
                                                    CropHandle.NONE -> Unit
                                                }
                                                change.consume()
                                            }
                                        }
                                    }
                                },
                        ) {
                            val rect = fittedRect(size.width, size.height)
                            val imgL = rect[0]
                            val imgT = rect[1]
                            val imgW = rect[2]
                            val imgH = rect[3]

                            // 1. Full source image
                            drawImage(
                                image = composeImage,
                                dstOffset = IntOffset(imgL.roundToInt(), imgT.roundToInt()),
                                dstSize = IntSize(imgW.roundToInt().coerceAtLeast(1), imgH.roundToInt().coerceAtLeast(1)),
                            )

                            val cL = imgL + cropLeft * imgW
                            val cT = imgT + cropTop * imgH
                            val cR = imgL + cropRight * imgW
                            val cB = imgT + cropBottom * imgH
                            val scrim = Color.Black.copy(alpha = 0.62f)

                            // 2. Darkened scrim outside crop region (4 non-overlapping rectangles)
                            if (cT > imgT) {
                                drawRect(scrim, Offset(imgL, imgT), Size(imgW, cT - imgT))
                            }
                            if (cB < imgT + imgH) {
                                drawRect(scrim, Offset(imgL, cB), Size(imgW, (imgT + imgH) - cB))
                            }
                            if (cL > imgL) {
                                drawRect(scrim, Offset(imgL, cT), Size(cL - imgL, cB - cT))
                            }
                            if (cR < imgL + imgW) {
                                drawRect(scrim, Offset(cR, cT), Size((imgL + imgW) - cR, cB - cT))
                            }

                            // 3. Subtle 3x3 rule-of-thirds guides
                            val guideColor = Color.White.copy(alpha = 0.32f)
                            val thirdW = (cR - cL) / 3f
                            val thirdH = (cB - cT) / 3f
                            for (i in 1..2) {
                                drawLine(
                                    color = guideColor,
                                    start = Offset(cL + thirdW * i, cT),
                                    end = Offset(cL + thirdW * i, cB),
                                    strokeWidth = 1f,
                                )
                                drawLine(
                                    color = guideColor,
                                    start = Offset(cL, cT + thirdH * i),
                                    end = Offset(cR, cT + thirdH * i),
                                    strokeWidth = 1f,
                                )
                            }

                            // 4. Crisp white crop border
                            drawRect(
                                color = Color.White,
                                topLeft = Offset(cL, cT),
                                size = Size(cR - cL, cB - cT),
                                style = Stroke(width = borderStrokePx),
                            )

                            // 5. Bold white L-shaped corner brackets
                            val arm = minOf(bracketLenPx, (cR - cL) * 0.35f, (cB - cT) * 0.35f)
                            // Top-Left
                            drawLine(Color.White, Offset(cL, cT), Offset(cL + arm, cT), bracketStrokePx, StrokeCap.Square)
                            drawLine(Color.White, Offset(cL, cT), Offset(cL, cT + arm), bracketStrokePx, StrokeCap.Square)
                            // Top-Right
                            drawLine(Color.White, Offset(cR, cT), Offset(cR - arm, cT), bracketStrokePx, StrokeCap.Square)
                            drawLine(Color.White, Offset(cR, cT), Offset(cR, cT + arm), bracketStrokePx, StrokeCap.Square)
                            // Bottom-Left
                            drawLine(Color.White, Offset(cL, cB), Offset(cL + arm, cB), bracketStrokePx, StrokeCap.Square)
                            drawLine(Color.White, Offset(cL, cB), Offset(cL, cB - arm), bracketStrokePx, StrokeCap.Square)
                            // Bottom-Right
                            drawLine(Color.White, Offset(cR, cB), Offset(cR - arm, cB), bracketStrokePx, StrokeCap.Square)
                            drawLine(Color.White, Offset(cR, cB), Offset(cR, cB - arm), bracketStrokePx, StrokeCap.Square)

                            // 6. Subtle center edge grab bars (top, bottom, left, right)
                            val midX = (cL + cR) * 0.5f
                            val midY = (cT + cB) * 0.5f
                            val halfEdgeH = minOf(edgeBarLenPx * 0.5f, (cR - cL) * 0.22f)
                            val halfEdgeV = minOf(edgeBarLenPx * 0.5f, (cB - cT) * 0.22f)
                            drawLine(Color.White, Offset(midX - halfEdgeH, cT), Offset(midX + halfEdgeH, cT), bracketStrokePx, StrokeCap.Round)
                            drawLine(Color.White, Offset(midX - halfEdgeH, cB), Offset(midX + halfEdgeH, cB), bracketStrokePx, StrokeCap.Round)
                            drawLine(Color.White, Offset(cL, midY - halfEdgeV), Offset(cL, midY + halfEdgeV), bracketStrokePx, StrokeCap.Round)
                            drawLine(Color.White, Offset(cR, midY - halfEdgeV), Offset(cR, midY + halfEdgeV), bracketStrokePx, StrokeCap.Round)
                        }
                    }
                }
            }

            // Minimal bottom helper caption
            Text(
                text = "Tarik sudut atau sisi untuk memotong bagian soal",
                color = OretanColors.TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 16.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
