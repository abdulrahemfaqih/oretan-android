package com.oretan.app.ink

import androidx.compose.ui.graphics.Color
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.compose.createWithComposeColor

enum class ToolMode {
    PEN,
    HIGHLIGHTER,
    TEXT,
    ERASER,
}

data class ToolConfig(
    val activeTool: ToolMode = ToolMode.PEN,
    val penColor: Color = BrushPalette.DefaultPenColor,
    val penSize: Float = BrushPalette.DefaultPenSize,
    val highlighterColor: Color = BrushPalette.DefaultHighlighterColor,
    val highlighterSize: Float = BrushPalette.DefaultHighlighterSize,
    val textColor: Color = BrushPalette.DefaultTextColor,
    val textSize: Float = BrushPalette.DefaultTextSize,
    val textBold: Boolean = false,
    val eraserRadius: Float = BrushPalette.DefaultEraserRadius,
) {
    fun buildActiveBrush(): Brush = when (activeTool) {
        ToolMode.PEN -> BrushPalette.createPenBrush(penColor, penSize)
        ToolMode.HIGHLIGHTER -> BrushPalette.createHighlighterBrush(highlighterColor, highlighterSize)
        ToolMode.TEXT, ToolMode.ERASER -> BrushPalette.createPenBrush(penColor, penSize)
    }
}

object BrushPalette {
    // Matches the Google Drive reference screenshot (red pen + yellow highlighter)
    val DefaultPenColor = Color(0xFFF25252)
    val DefaultHighlighterColor = Color(0xFFFBC02D)
    val DefaultTextColor = Color(0xFF1F1F1F)

    // Logical units on a 1000f-wide canonical A4 page
    const val MinPenSize = 0.6f
    const val MaxPenSize = 16.0f
    const val DefaultPenSize = 2.5f

    const val MinHighlighterSize = 14.0f
    const val MaxHighlighterSize = 72.0f
    const val DefaultHighlighterSize = 32.0f

    const val MinTextSize = 16.0f
    const val MaxTextSize = 72.0f
    const val DefaultTextSize = 30.0f

    const val DefaultEraserRadius = 26.0f

    const val HIGHLIGHTER_ALPHA = 0.32f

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

    val PenSizes = listOf(0.8f, 1.5f, 2.5f, 4.5f, 8.0f)
    val HighlighterSizes = listOf(20.0f, 32.0f, 46.0f, 64.0f)
    val TextSizes = listOf(20.0f, 28.0f, 38.0f, 52.0f)
    val EraserRadii = listOf(18.0f, 26.0f, 42.0f)

    fun createPenBrush(color: Color, size: Float): Brush {
        val clampedSize = size.coerceIn(MinPenSize, MaxPenSize)
        val epsilon = (clampedSize * 0.05f).coerceIn(0.015f, 0.12f).coerceAtMost(clampedSize * 0.5f)
        return Brush.createWithComposeColor(
            family = StockBrushes.pressurePen(),
            color = color.copy(alpha = 1f),
            size = clampedSize,
            epsilon = epsilon,
        )
    }

    fun createHighlighterBrush(color: Color, size: Float): Brush {
        val clampedSize = size.coerceIn(MinHighlighterSize, MaxHighlighterSize)
        val epsilon = (clampedSize * 0.02f).coerceIn(0.05f, 0.25f).coerceAtMost(clampedSize * 0.5f)
        return Brush.createWithComposeColor(
            family = StockBrushes.highlighter(),
            color = color.copy(alpha = HIGHLIGHTER_ALPHA),
            size = clampedSize,
            epsilon = epsilon,
        )
    }
}
