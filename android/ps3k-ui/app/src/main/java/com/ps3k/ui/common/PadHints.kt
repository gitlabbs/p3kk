package com.ps3k.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ps3k.ui.theme.Ps3kPalette

/** A gamepad control a hint can point at. */
enum class PadKey(val glyph: String) {
    A("A"), B("B"), X("X"), Y("Y"),
    L1("L1"), R1("R1"), L2("L2"), R2("R2"),
    Start("START"), Select("SELECT"),
    Dpad(""),
}

data class PadHint(val key: PadKey, val label: String)

/**
 * The bottom strip that tells what each pad button does on the screen it sits on, like the PS3's own menus.
 * It exists only while the pad is the one driving the menus ([PadInput.active]) and goes away at the first touch,
 * so a phone held in the hands shows no strip at all.
 *
 * The keys are drawn, not typed: a circled letter for the face buttons, a pill for shoulders and the menu keys,
 * a plus for the D-pad, all in the neon of the rest of the app.
 */
@Composable
fun PadHintBar(hints: List<PadHint>, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible = PadInput.active.value && hints.isNotEmpty(), modifier = modifier) {
        Row(
            Modifier.fillMaxWidth().background(Ps3kPalette.Black).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            hints.forEach { hint ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PadKeyGlyph(hint.key)
                    Text(
                        hint.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun PadKeyGlyph(key: PadKey, modifier: Modifier = Modifier) {
    val neon = Ps3kPalette.Neon
    val stroke = BorderStroke(1.5.dp, neon)
    when (key) {
        PadKey.A, PadKey.B, PadKey.X, PadKey.Y -> Box(
            modifier.size(24.dp).clip(CircleShape).border(stroke, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(key.glyph, color = neon, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        PadKey.Dpad -> Canvas(modifier.size(24.dp)) {
            val s = size.minDimension
            val w = s * 0.34f
            drawLine(neon, Offset(s / 2f, s * 0.14f), Offset(s / 2f, s * 0.86f), strokeWidth = w, cap = StrokeCap.Round)
            drawLine(neon, Offset(s * 0.14f, s / 2f), Offset(s * 0.86f, s / 2f), strokeWidth = w, cap = StrokeCap.Round)
        }
        else -> Box(
            modifier.height(22.dp).widthIn(min = 32.dp).clip(RoundedCornerShape(11.dp)).border(stroke, RoundedCornerShape(11.dp))
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(key.glyph, color = neon, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
