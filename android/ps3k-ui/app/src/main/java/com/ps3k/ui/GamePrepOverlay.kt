package com.ps3k.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ps3k.EmuState
import com.ps3k.bridge.core.PS3K
import com.ps3k.runtime.MainActivityRuntime
import com.ps3k.ui.theme.Ps3kPalette
import kotlinx.coroutines.delay

/**
 * «Подготовка игры»: пока игра не вывела первые кадры (холодный кэш шейдеров, компиляция PPU,
 * загрузка модулей), вместо чёрного экрана показываем название, обложку, время и ход компиляции.
 * Данные берутся из ядра: число показанных кадров и состояние компиляции PPU-модулей.
 */
@Composable
fun GamePrepOverlay(scope: BoxScope) {
    val game = MainActivityRuntime.currentGame.value
    val running = MainActivityRuntime.eState.value == EmuState.RUNNING
    if (game == null || !running) return

    var dismissed by remember(game.uri) { mutableStateOf(false) }
    var ready by remember(game.uri) {
        mutableStateOf(runCatching { PS3K.instance.getBootFrames() }.getOrDefault(1000) >= 5)
    }
    var seconds by remember(game.uri) { mutableIntStateOf(0) }
    var compile by remember(game.uri) { mutableIntStateOf(0) }

    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(game.uri) {
        // Пока игра готовится, служба держит процесс и показывает ход в уведомлении.
        if (!ready) com.ps3k.CompileService.start(appCtx, game.title)
        var ticks = 0
        while (!ready) {
            delay(300)
            ticks++
            if (ticks % 3 == 0) seconds++
            val frames = runCatching { PS3K.instance.getBootFrames() }.getOrDefault(1000)
            compile = runCatching { PS3K.instance.getPlayCompileState() }.getOrDefault(0)
            // Первые кадры могут быть заставкой с чёрным фоном: ждём несколько штук подряд.
            if (frames >= 5) ready = true
        }
    }
    if (ready || dismissed) return

    val neon = Ps3kPalette.Neon
    val done = (compile and 0xffff) - 1
    val total = (compile ushr 16) and 0x7fff
    with(scope) {
        Column(
            Modifier.fillMaxSize().background(Ps3kPalette.Black).clickable(enabled = true) {}.padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                val model = game.coverModel
                if (model != null) {
                    AsyncImage(
                        model = model, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 150.dp, height = 172.dp).clip(RoundedCornerShape(12.dp))
                            .border(1.dp, neon.copy(alpha = 0.6f), RoundedCornerShape(12.dp)),
                    )
                }
                Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Подготовка игры", color = Ps3kPalette.Halo, style = MaterialTheme.typography.labelLarge)
                    Text(game.title, color = neon, style = MaterialTheme.typography.titleLarge, maxLines = 2)
                    Spacer(Modifier.height(4.dp))
                    if (total > 0) {
                        LinearProgressIndicator(
                            progress = { (done.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(), color = Ps3kPalette.Ready,
                        )
                        Text("Компиляция модулей: $done из $total", color = Color(0xFF9A9AA3), style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Ps3kPalette.Ready)
                        Text(
                            if (compile > 0) "Компиляция модулей: $done" else "Запуск и сборка кэша…",
                            color = Color(0xFF9A9AA3), style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        "Прошло: ${seconds / 60}:${"%02d".format(seconds % 60)}",
                        color = Color(0xFF9A9AA3), style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Первый запуск игры дольше обычного: собирается кэш. Следующие будут быстрее.",
                        color = Color(0xFF9A9AA3), style = MaterialTheme.typography.bodySmall,
                    )
                    if (seconds >= 45) {
                        Text("Скрыть экран", color = Ps3kPalette.Halo, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clickable { dismissed = true }.padding(vertical = 6.dp))
                    }
                }
            }
        }
    }
}
