package com.oretan.app.ink

import androidx.compose.ui.graphics.Color
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.compose.createWithComposeColor

enum class ToolMode {
    PEN,
    HIGHLIGHTER,
    ERASER,
}

data class ToolConfig(
    val activeTool: ToolMode = ToolMode.PEN,
    val penColor: Color = BrushPalette.DefaultPenColor,
    val penSize: Float = BrushPalette.DefaultPenSize,
    val highlighterColor: Color = BrushPalette.DefaultHighlighterColor,
    val highlighterSize: Float = BrushPalette.DefaultHighlighterSize,
    val eraserRadius: Float = BrushPalette.DefaultEraserRadius,
) {
    fun buildActiveBrush(): Brush = when (activeTool) {
        ToolMode.PEN -> BrushPalette.createPenBrush(penColor, penSize)
        ToolMode.HIGHLIGHTER -> BrushPalette.createHighlighterBrush(highlighterColor, highlighterSize)
        ToolMode.ERASER -> BrushPalette.createPenBrush(penColor, penSize)
    }
}

object BrushPalette {
    // Matches the Google Drive reference screenshot (red pen + yellow highlighter)
    val DefaultPenColor = Color(0xFFF25252)
    val DefaultHighlighterColor = Color(0xFFFBC02D)

    // Logical units on a 1000f-wide canonical A4 page
    const val DefaultPenSize = 6.0f
    const val DefaultHighlighterSize = 38.0f
    const val DefaultEraserRadius = 26.0f

    const val HIGHLIGHTER_ALPHA = 0.32f
    private const val STROKE_EPSILON = 0.2f

    val PenColors = listOf(
        Color(0xFF1F1F1F), // Hitam pekat
        Color(0xFFF25252), // Merah (default Google Drive)
        Color(0xFF1A73E8), // Biru
        Color(0xFF1E8E3E), // Hijau
        Color(0xFFF29900), // Oranye
        Color(0xFF8E24AA), // Ungu
    )

    val HighlighterColors = listOf(
        Color(0xFFFBC02D), // Kuning (default Google Drive)
        Color(0xFF66BB6A), // Hijau stabilo
        Color(0xFF4FC3F7), // Biru muda
        Color(0xFFF48FB1), // Merah muda
        Color(0xFFFFB74D), // Oranye lembut
    )

    val PenSizes = listOf(3.5f, 6.0f, 9.5f, 14.0f)
    val HighlighterSizes = listOf(26.0f, 38.0f, 52.0f, 68.0f)
    val EraserRadii = listOf(18.0f, 26.0f, 42.0f)

    fun createPenBrush(color: Color, size: Float): Brush {
        val clampedSize = size.coerceIn(2.0f, 36.0f)
        return Brush.createWithComposeColor(
            family = StockBrushes.pressurePen(),
            color = color.copy(alpha = 1f),
            size = clampedSize,
            epsilon = STROKE_EPSILON.coerceAtMost(clampedSize * 0.5f),
        )
    }

    fun createHighlighterBrush(color: Color, size: Float): Brush {
        val clampedSize = size.coerceIn(12.0f, 96.0f)
        return Brush.createWithComposeColor(
            family = StockBrushes.highlighter(),
            color = color.copy(alpha = HIGHLIGHTER_ALPHA),
            size = clampedSize,
            epsilon = STROKE_EPSILON.coerceAtMost(clampedSize * 0.5f),
        )
    }
}
