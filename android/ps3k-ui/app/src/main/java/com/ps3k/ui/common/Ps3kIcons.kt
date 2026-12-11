package com.ps3k.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * PS3K's own line-icon set. Every icon is drawn on a 24x24 grid with one round-capped stroke,
 * so they all share weight and colour (the tint) and nothing depends on an emoji font.
 */
enum class Ico {
    Library, Settings, Search, Menu, Back, Reset, Play, Close, Check, Download, Up, Folder,
    Gamepad, Graphics, Audio, System, Spark, Info, Save, Disc, Trash, Bolt, Eye, Package, Log, Store, Trophy,
    Heart, HeartFill, Star, Puzzle,
}

@Composable
fun Ps3kIcon(icon: Ico, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, size: Dp = 22.dp) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val st = Stroke(width = 1.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawIcon(icon, u, tint, st)
    }
}

private fun DrawScope.ln(u: Float, c: Color, st: Stroke, x1: Float, y1: Float, x2: Float, y2: Float) =
    drawLine(c, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), st.width, StrokeCap.Round)

private fun DrawScope.poly(u: Float, c: Color, st: Stroke, vararg p: Float, close: Boolean = false) {
    val path = Path()
    for (i in p.indices step 2) {
        if (i == 0) path.moveTo(p[i] * u, p[i + 1] * u) else path.lineTo(p[i] * u, p[i + 1] * u)
    }
    if (close) path.close()
    drawPath(path, c, style = st)
}

private fun DrawScope.circ(u: Float, c: Color, st: Stroke, cx: Float, cy: Float, r: Float) =
    drawCircle(c, r * u, Offset(cx * u, cy * u), style = st)

private fun DrawScope.dot(u: Float, c: Color, cx: Float, cy: Float, r: Float) =
    drawCircle(c, r * u, Offset(cx * u, cy * u))

private fun DrawScope.box(u: Float, c: Color, st: Stroke, x: Float, y: Float, w: Float, h: Float, r: Float) =
    drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u), style = st)

private fun DrawScope.drawIcon(icon: Ico, u: Float, c: Color, st: Stroke) {
    when (icon) {
        Ico.Library -> {
            box(u, c, st, 4f, 4f, 6.5f, 6.5f, 1.8f); box(u, c, st, 13.5f, 4f, 6.5f, 6.5f, 1.8f)
            box(u, c, st, 4f, 13.5f, 6.5f, 6.5f, 1.8f); box(u, c, st, 13.5f, 13.5f, 6.5f, 6.5f, 1.8f)
        }
        Ico.Settings -> {
            ln(u, c, st, 4f, 8f, 20f, 8f); circ(u, c, st, 9f, 8f, 2.4f)
            ln(u, c, st, 4f, 16f, 20f, 16f); circ(u, c, st, 15f, 16f, 2.4f)
        }
        Ico.Search -> { circ(u, c, st, 10.5f, 10.5f, 6f); ln(u, c, st, 15f, 15f, 20f, 20f) }
        Ico.Menu -> { ln(u, c, st, 4f, 6f, 20f, 6f); ln(u, c, st, 4f, 12f, 20f, 12f); ln(u, c, st, 4f, 18f, 20f, 18f) }
        Ico.Back -> { ln(u, c, st, 19f, 12f, 5f, 12f); poly(u, c, st, 11f, 6f, 5f, 12f, 11f, 18f) }
        Ico.Reset -> {
            drawArc(c, -50f, 290f, false, Offset(5f * u, 5f * u), Size(14f * u, 14f * u), style = st)
            poly(u, c, st, 14.5f, 3.5f, 17.5f, 6.5f, 14f, 8.5f)
        }
        Ico.Play -> poly(u, c, st, 8f, 5f, 19f, 12f, 8f, 19f, close = true)
        Ico.Close -> { ln(u, c, st, 6f, 6f, 18f, 18f); ln(u, c, st, 18f, 6f, 6f, 18f) }
        Ico.Check -> poly(u, c, st, 5f, 12.5f, 10f, 17.5f, 19f, 7f)
        Ico.Download -> {
            ln(u, c, st, 12f, 4f, 12f, 15f); poly(u, c, st, 7f, 10.5f, 12f, 15.5f, 17f, 10.5f); ln(u, c, st, 5f, 20f, 19f, 20f)
        }
        Ico.Up -> { ln(u, c, st, 12f, 20f, 12f, 5f); poly(u, c, st, 6f, 11f, 12f, 5f, 18f, 11f) }
        Ico.Folder -> poly(u, c, st, 3.5f, 7f, 3.5f, 18f, 20.5f, 18f, 20.5f, 8.5f, 11f, 8.5f, 9.5f, 6f, 3.5f, 6f, close = true)
        Ico.Gamepad -> {
            box(u, c, st, 3f, 7.5f, 18f, 10f, 5f)
            ln(u, c, st, 8f, 10.5f, 8f, 14.5f); ln(u, c, st, 6f, 12.5f, 10f, 12.5f)
            dot(u, c, 15.5f, 11.5f, 1f); dot(u, c, 18f, 13.5f, 1f)
        }
        Ico.Graphics -> { box(u, c, st, 3f, 4.5f, 18f, 12f, 2.2f); ln(u, c, st, 9f, 20f, 15f, 20f); ln(u, c, st, 12f, 16.5f, 12f, 20f) }
        Ico.Audio -> {
            poly(u, c, st, 4f, 9.5f, 8f, 9.5f, 13f, 5.5f, 13f, 18.5f, 8f, 14.5f, 4f, 14.5f, close = true)
            drawArc(c, -45f, 90f, false, Offset(8f * u, 7f * u), Size(10f * u, 10f * u), style = st)
        }
        Ico.System -> {
            box(u, c, st, 7f, 7f, 10f, 10f, 2f)
            for (t in listOf(10f, 14f)) {
                ln(u, c, st, t, 3.5f, t, 7f); ln(u, c, st, t, 17f, t, 20.5f)
                ln(u, c, st, 3.5f, t, 7f, t); ln(u, c, st, 17f, t, 20.5f, t)
            }
        }
        Ico.Spark -> poly(u, c, st, 12f, 3.5f, 14f, 10f, 20.5f, 12f, 14f, 14f, 12f, 20.5f, 10f, 14f, 3.5f, 12f, 10f, 10f, close = true)
        Ico.Info -> { circ(u, c, st, 12f, 12f, 8.5f); ln(u, c, st, 12f, 11f, 12f, 16f); dot(u, c, 12f, 7.8f, 1.1f) }
        Ico.Save -> {
            poly(u, c, st, 5f, 4f, 16f, 4f, 19f, 7f, 19f, 20f, 5f, 20f, close = true)
            box(u, c, st, 8f, 4f, 7f, 5f, 0.8f); box(u, c, st, 8f, 13f, 8f, 7f, 0.8f)
        }
        Ico.Disc -> { circ(u, c, st, 12f, 12f, 8.5f); circ(u, c, st, 12f, 12f, 2.2f) }
        Ico.Trash -> {
            ln(u, c, st, 4.5f, 7f, 19.5f, 7f); poly(u, c, st, 9f, 7f, 9f, 4.5f, 15f, 4.5f, 15f, 7f)
            poly(u, c, st, 6.5f, 7f, 7.5f, 20f, 16.5f, 20f, 17.5f, 7f)
        }
        Ico.Bolt -> poly(u, c, st, 13.5f, 3.5f, 6f, 13.5f, 12f, 13.5f, 10.5f, 20.5f, 18f, 10.5f, 12f, 10.5f, close = true)
        Ico.Eye -> {
            poly(u, c, st, 2.5f, 12f, 7f, 6.8f, 12f, 5.5f, 17f, 6.8f, 21.5f, 12f, 17f, 17.2f, 12f, 18.5f, 7f, 17.2f, close = true)
            circ(u, c, st, 12f, 12f, 2.8f)
        }
        Ico.Package -> {
            poly(u, c, st, 12f, 3.5f, 20f, 7.5f, 20f, 16.5f, 12f, 20.5f, 4f, 16.5f, 4f, 7.5f, close = true)
            poly(u, c, st, 4f, 7.5f, 12f, 11.5f, 20f, 7.5f); ln(u, c, st, 12f, 11.5f, 12f, 20.5f)
        }
        Ico.Log -> {
            poly(u, c, st, 6f, 3.5f, 14f, 3.5f, 18f, 7.5f, 18f, 20.5f, 6f, 20.5f, close = true)
            ln(u, c, st, 9f, 12f, 15f, 12f); ln(u, c, st, 9f, 16f, 15f, 16f)
        }
        Ico.Trophy -> {
            poly(u, c, st, 7f, 4f, 17f, 4f, 16f, 10.5f, 13f, 13.5f, 11f, 13.5f, 8f, 10.5f, close = true)
            drawArc(c, 90f, 180f, false, Offset(3.5f * u, 5f * u), Size(5f * u, 5f * u), style = st)
            drawArc(c, -90f, 180f, false, Offset(15.5f * u, 5f * u), Size(5f * u, 5f * u), style = st)
            ln(u, c, st, 12f, 13.5f, 12f, 18f); ln(u, c, st, 8f, 20f, 16f, 20f)
        }
        Ico.Heart, Ico.HeartFill -> {
            val path = Path().apply {
                moveTo(12f * u, 20f * u)
                cubicTo(5f * u, 14.5f * u, 3f * u, 10.5f * u, 5.5f * u, 7f * u)
                cubicTo(7.5f * u, 4.5f * u, 11f * u, 5f * u, 12f * u, 8f * u)
                cubicTo(13f * u, 5f * u, 16.5f * u, 4.5f * u, 18.5f * u, 7f * u)
                cubicTo(21f * u, 10.5f * u, 19f * u, 14.5f * u, 12f * u, 20f * u)
                close()
            }
            if (icon == Ico.HeartFill) drawPath(path, c)
            drawPath(path, c, style = st)
        }
        Ico.Star -> poly(u, c, st, 12f, 3.5f, 14.6f, 9.2f, 20.8f, 9.8f, 16.1f, 13.9f, 17.6f, 20f, 12f, 16.8f, 6.4f, 20f, 7.9f, 13.9f, 3.2f, 9.8f, 9.4f, 9.2f, close = true)
        Ico.Puzzle -> {
            box(u, c, st, 4f, 8f, 13f, 12f, 2.2f)
            circ(u, c, st, 10.5f, 5.8f, 2.2f); circ(u, c, st, 19f, 14f, 2.2f)
        }
        Ico.Store -> {
            poly(u, c, st, 5f, 8f, 19f, 8f, 18f, 20f, 6f, 20f, close = true)
            drawArc(c, 180f, 180f, false, Offset(8.5f * u, 3.5f * u), Size(7f * u, 9f * u), style = st)
        }
    }
}

/** Glyph strings still passed around the UI (emoji and arrows) mapped to the line set. */
fun glyphIcon(glyph: String): Ico? = when (glyph.trim().removeSuffix("️")) {
    "←" -> Ico.Back
    "↺", "↻", "♻", "🧹" -> Ico.Reset
    "⌕" -> Ico.Search
    "☰" -> Ico.Menu
    "⚙", "🔧", "⌘", "✥" -> Ico.Settings
    "✕" -> Ico.Close
    "✓" -> Ico.Check
    "▶" -> Ico.Play
    "↑", "↥" -> Ico.Up
    "↧", "📥" -> Ico.Download
    "🎮", "⌁" -> Ico.Gamepad
    "📂", "📁" -> Ico.Folder
    "💾" -> Ico.Save
    "📦" -> Ico.Package
    "📀", "⏏" -> Ico.Disc
    "🗑" -> Ico.Trash
    "🖥", "◫", "▣" -> Ico.Graphics
    "⚡", "↯" -> Ico.Bolt
    "👁" -> Ico.Eye
    "ⓘ" -> Ico.Info
    "♫" -> Ico.Audio
    "⌂" -> Ico.System
    "◈", "⊕", "✦" -> Ico.Spark
    "⇄", "⇅" -> Ico.Reset
    "‹" -> Ico.Back
    "☑", "✔" -> Ico.Check
    "≡" -> Ico.Menu
    "⤓", "↓" -> Ico.Download
    "⇧" -> Ico.Up
    "⏻" -> Ico.Close
    "▦", "▩" -> Ico.Graphics
    "ℹ" -> Ico.Info
    "📄" -> Ico.Log
    "♥" -> Ico.HeartFill
    "♡" -> Ico.Heart
    "★" -> Ico.Star
    "🧩" -> Ico.Puzzle
    "⧉" -> Ico.Library
    else -> null
}

/** Draws the line icon for [glyph], or the glyph itself as text when there is no match. */
@Composable
fun GlyphIcon(glyph: String, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, size: Dp = 22.dp) {
    val ico = glyphIcon(glyph)
    if (ico != null) Ps3kIcon(ico, modifier, tint, size)
    else Text(glyph, color = tint, fontSize = (size.value * 0.8f).sp, modifier = modifier)
}
