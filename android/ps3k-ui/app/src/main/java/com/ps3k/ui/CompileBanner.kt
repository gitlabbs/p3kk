package com.ps3k.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ps3k.EmuState
import com.ps3k.i18n.I18n
import com.ps3k.runtime.MainActivityRuntime
import kotlinx.coroutines.delay
import com.ps3k.bridge.core.PS3K

/** The core's play-compile state as last polled (_ps3k_getPlayCompileState); 0 when there is none. */
object PlayCompile {
    val state = mutableIntStateOf(0)
}

/**
 * "Compiling PPU modules" while a game compiles PPU code during play.
 *
 * The boot-time compile has its own progress popup, but code a game loads later only had the
 * core's small corner notice, which on a loading screen reads as a hang. Castlevania: Harmony of
 * Despair compiles its DLC modules after a save is loaded, 61 of them in 15 minutes on the first
 * load. The core bridges the gaps between such modules (_ps3k_getPlayCompileState), so this
 * stays up for the whole stretch instead of flashing once per module.
 *
 * The core reports a stretch only once compiling has gone on for ten seconds without a break, the
 * kind that holds the game up; short compiles during play never show it. Polled twice a second,
 * only while a game is running; the app pauses the game when it goes to the background, which
 * stops the polling too.
 */
@Composable
fun CompileBannerOverlay(scope: BoxScope) {
    val running = MainActivityRuntime.eState.value == EmuState.RUNNING

    LaunchedEffect(running) {
        PlayCompile.state.intValue = 0
        if (!running) return@LaunchedEffect

        while (true) {
            delay(500)
            PlayCompile.state.intValue = runCatching { PS3K.instance.getPlayCompileState() }.getOrDefault(0)
        }
    }

    // 0 = nothing to show. Otherwise the low 16 bits are 1 + the modules done, and bits 16 to 30
    // how many there are when the core knows (_ps3k_getPlayCompileState).
    val state = PlayCompile.state.intValue
    if (state <= 0) return
    val done = (state and 0xffff) - 1
    val total = (state ushr 16) and 0x7fff

    // Estimated time left from the pace so far: the first run of a big game takes many minutes
    // and a bare counter does not say whether it is worth waiting. Starts counting at the first
    // finished module, so the estimate does not include the analysis before it.
    val startedAt = remember { mutableLongStateOf(0L) }
    val firstDone = remember { mutableIntStateOf(0) }
    val now = System.currentTimeMillis()
    if (startedAt.longValue == 0L || done < firstDone.intValue) {
        startedAt.longValue = now
        firstDone.intValue = done
    }
    val finishedHere = done - firstDone.intValue
    val minutesLeft = if (total > done && finishedHere >= 3) {
        val msPerModule = (now - startedAt.longValue).toDouble() / finishedHere
        kotlin.math.ceil(msPerModule * (total - done) / 60000.0).toInt().coerceAtLeast(1)
    } else null

    with(scope) {
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 12.dp)
                .widthIn(max = 420.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(
                    text = I18n.get("ingame.compiling.title"),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                if (total > 0) {
                    LinearProgressIndicator(
                        progress = { done.toFloat() / total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (total > 0 && minutesLeft != null) {
                        I18n.get("ingame.compiling.detailOfEta").format(done, total, minutesLeft)
                    } else if (total > 0) {
                        I18n.get("ingame.compiling.detailOf").format(done, total)
                    } else {
                        I18n.get("ingame.compiling.detail").format(done)
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }
        }
    }
}
