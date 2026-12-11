package com.ps3k.ui.trophies

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ps3k.GameInfo
import com.ps3k.PlayTime
import com.ps3k.TrophyData
import com.ps3k.TrophyEntry
import com.ps3k.TrophyGrade
import com.ps3k.TrophySet
import com.ps3k.Trophies
import com.ps3k.i18n.str
import com.ps3k.ui.common.ArmsBackdrop
import com.ps3k.ui.common.ArmsTopBar
import com.ps3k.ui.common.PadHint
import com.ps3k.ui.common.PadHintBar
import com.ps3k.ui.common.PadKey
import com.ps3k.ui.common.RoundAction
import com.ps3k.ui.home.HomeViewModel
import com.ps3k.ui.settings.ControllerAutoScroll
import com.ps3k.ui.settings.controllerFocusable
import com.ps3k.ui.theme.Ps3kPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Silver = Color(0xFFD8DEE9)
private val Bronze = Color(0xFFE0A878)

private fun gradeColor(g: TrophyGrade): Color = when (g) {
    TrophyGrade.Platinum -> Ps3kPalette.Halo
    TrophyGrade.Gold -> Ps3kPalette.Warning
    TrophyGrade.Silver -> Silver
    TrophyGrade.Bronze -> Bronze
}

private fun gradeName(g: TrophyGrade): String = com.ps3k.i18n.I18n.get(
    when (g) {
        TrophyGrade.Platinum -> "trophies.grade.platinum"
        TrophyGrade.Gold -> "trophies.grade.gold"
        TrophyGrade.Silver -> "trophies.grade.silver"
        TrophyGrade.Bronze -> "trophies.grade.bronze"
    },
)

private fun gradeLetter(g: TrophyGrade): String = when (g) {
    TrophyGrade.Platinum -> "P"
    TrophyGrade.Gold -> "G"
    TrophyGrade.Silver -> "S"
    TrophyGrade.Bronze -> "B"
}

private fun fmtDate(ms: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("ru")).format(Date(ms))

/** Without a game: the profile and the games that have trophies. With one: that game's trophy list. */
@Composable
fun TrophiesScreen(
    game: GameInfo?,
    onBack: () -> Unit,
    onOpenGame: (GameInfo) -> Unit,
    viewModel: HomeViewModel = viewModel(),
) {
    ArmsBackdrop {
        val scroll = rememberScrollState()
        ControllerAutoScroll(scroll)
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ArmsTopBar(
                    title = game?.title ?: str("trophies.title"),
                    leading = { RoundAction("←", str("action.back"), onBack) },
                    horizontalPadding = 0.dp,
                )
                if (game == null) {
                    ProfileAndGames(viewModel.state.value.allGames, onOpenGame)
                } else {
                    GameTrophies(game)
                }
            }
            PadHintBar(
                listOf(
                    PadHint(PadKey.Dpad, str("hint.select")),
                    PadHint(PadKey.A, str("hint.open")),
                    PadHint(PadKey.B, str("action.back")),
                    *(if (game == null) arrayOf(PadHint(PadKey.L1, str("games.section.library")), PadHint(PadKey.R1, str("group.settings"))) else emptyArray<PadHint>()),
                ),
            )
        }
    }
}

private data class GameSet(val game: GameInfo, val set: TrophySet)

@Composable
private fun ProfileAndGames(games: List<GameInfo>, onOpen: (GameInfo) -> Unit) {
    val loaded by produceState<List<GameSet>?>(null, games) {
        value = withContext(Dispatchers.IO) {
            games.mapNotNull { g -> TrophyData.load(g.serial)?.let { GameSet(g, it) } }
                .sortedByDescending { it.set.points }
        }
    }
    val list = loaded
    if (list == null) {
        Text(str("trophies.loading"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    if (list.isEmpty()) {
        Text(str("trophies.empty.noGames"), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        return
    }
    val all = list.flatMap { it.set.trophies }
    val got = all.filter { it.unlocked }
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, Ps3kPalette.Halo.copy(alpha = 0.25f))) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ProgressRing(if (all.isEmpty()) 0 else got.size * 100 / all.size, 84)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(str("trophies.profile.total"), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Text(str("trophies.of").format(got.size, all.size), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text(str("trophies.points").format(got.sumOf { it.grade.points }, all.sumOf { it.grade.points }), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            GradeCounts(got)
        }
    }
    Text(str("trophies.profile.games"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
    list.forEach { gt ->
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = Modifier.fillMaxWidth().controllerFocusable("trophy.game.${gt.game.serial}", onConfirm = { onOpen(gt.game) }).clickable { onOpen(gt.game) },
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProgressRing(gt.set.percent, 52)
                Column(Modifier.weight(1f)) {
                    Text(gt.game.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(
                        str("trophies.of").format(gt.set.unlocked, gt.set.total) + " · " + str("trophies.points").format(gt.set.points, gt.set.totalPoints),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val played = Trophies.playedRu(PlayTime.playedSeconds(gt.game.serial))
                    if (played.isNotEmpty()) {
                        Text(str("trophies.played").format(played), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun GameTrophies(game: GameInfo) {
    val set by produceState<TrophySet?>(null, game) { value = withContext(Dispatchers.IO) { TrophyData.load(game.serial) } }
    var filter by remember { mutableStateOf(0) } // 0 all, 1 unlocked, 2 locked
    val s = set
    if (s == null) {
        Text(str("trophies.empty.noData"), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        return
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    // Platinum reward: once per game, the first time the screen opens with it earned. One flash of the
    // frame and one tap of vibration; nothing keeps animating afterwards.
    val flash = remember { androidx.compose.animation.core.Animatable(0f) }
    val platinum = s.trophies.any { it.grade == TrophyGrade.Platinum && it.unlocked }
    androidx.compose.runtime.LaunchedEffect(platinum, game.serial) {
        val key = "trophy.platinum.seen.${game.serial}"
        val prefs = com.ps3k.runtime.MainActivityRuntime.prefs
        if (platinum && game.serial != null && !runCatching { prefs.getBoolean(key, false) }.getOrDefault(false)) {
            runCatching { prefs.edit().putBoolean(key, true).apply() }
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            flash.snapTo(1f)
            flash.animateTo(0f, tween(1400))
        }
    }
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp + 3.dp * flash.value, Ps3kPalette.Halo.copy(alpha = 0.25f + 0.75f * flash.value))) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ProgressRing(s.percent, 84)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(str("trophies.of").format(s.unlocked, s.total), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text(str("trophies.points").format(s.points, s.totalPoints), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val played = Trophies.playedRu(PlayTime.playedSeconds(game.serial))
                    if (played.isNotEmpty()) Text(str("trophies.played").format(played), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val last = PlayTime.lastPlayedMillis(game.serial)
                    if (last > 0L) Text(str("trophies.lastPlayed").format(fmtDate(last)), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            GradeCounts(s.trophies.filter { it.unlocked })
            var saved by remember { mutableStateOf<Boolean?>(null) }
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.Transparent,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                modifier = Modifier.controllerFocusable("trophy.share", shape = RoundedCornerShape(50), onConfirm = {
                    saved = com.ps3k.ui.trophies.TrophyShowcase.save(context, com.ps3k.ui.trophies.TrophyShowcase.render(game.title, s, Trophies.playedRu(PlayTime.playedSeconds(game.serial))), "trophies-${game.serial ?: "game"}")
                }).clickable {
                    saved = com.ps3k.ui.trophies.TrophyShowcase.save(context, com.ps3k.ui.trophies.TrophyShowcase.render(game.title, s, Trophies.playedRu(PlayTime.playedSeconds(game.serial))), "trophies-${game.serial ?: "game"}")
                },
            ) {
                Text(
                    when (saved) { true -> str("trophies.share.done"); false -> str("trophies.share.fail"); null -> str("trophies.share") },
                    fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("trophies.all", "trophies.filter.unlocked", "trophies.filter.locked").forEachIndexed { i, key ->
            val sel = filter == i
            Surface(
                shape = RoundedCornerShape(50),
                color = if (sel) Ps3kPalette.Halo.copy(alpha = 0.18f) else Color.Transparent,
                border = BorderStroke(1.dp, if (sel) Ps3kPalette.Halo else Color.White.copy(alpha = 0.18f)),
                modifier = Modifier.controllerFocusable("trophy.filter.$i", shape = RoundedCornerShape(50), onConfirm = { filter = i }).clickable { filter = i },
            ) { Text(str(key), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)) }
        }
    }
    val shown = s.trophies.filter { filter == 0 || (filter == 1) == it.unlocked }
        .sortedWith(compareByDescending<TrophyEntry> { it.unlocked }.thenBy { it.grade.ordinal }.thenBy { it.id })
    shown.forEach { TrophyRow(it) }
}

@Composable
private fun TrophyRow(t: TrophyEntry) {
    val color = gradeColor(t.grade)
    val dim = if (t.unlocked) 1f else 0.55f
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (t.unlocked) color.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth().controllerFocusable("trophy.${t.id}"),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.05f)), contentAlignment = Alignment.Center) {
                val bmp = remember(t.icon) { t.icon?.let { f -> runCatching { android.graphics.BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull() } }
                if (bmp != null && !t.spoilerHidden) {
                    Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = dim)
                } else {
                    Text("?", fontSize = 22.sp, color = color.copy(alpha = dim))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (t.spoilerHidden) str("trophies.hidden.name") else t.name,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = dim),
                )
                Text(
                    if (t.spoilerHidden) str("trophies.hidden.detail") else t.detail,
                    fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = dim),
                )
                t.unlockedAtMs?.takeIf { t.unlocked }?.let { Text(fmtDate(it), fontSize = 11.sp, color = color) }
            }
            GradeMark(t.grade, 30, t.unlocked)
        }
    }
}

@Composable
private fun GradeCounts(unlocked: List<TrophyEntry>) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        TrophyGrade.values().forEach { g ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GradeMark(g, 24, true)
                Text(unlocked.count { it.grade == g }.toString(), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun GradeMark(g: TrophyGrade, size: Int, active: Boolean) {
    val c = gradeColor(g)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(c.copy(alpha = if (active) 0.22f else 0.08f))
            .padding(1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(gradeLetter(g), color = c.copy(alpha = if (active) 1f else 0.5f), fontWeight = FontWeight.Black, fontSize = (size * 0.45f).sp)
    }
}

@Composable
private fun ProgressRing(percent: Int, size: Int) {
    val sweep by animateFloatAsState(percent.coerceIn(0, 100) * 3.6f, tween(700), label = "ring")
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.minDimension * 0.11f
            val inset = w / 2f
            val sz = Size(this.size.width - w, this.size.height - w)
            drawArc(Color.White.copy(alpha = 0.10f), 0f, 360f, false, Offset(inset, inset), sz, style = Stroke(w))
            // wide faint pass under the sharp one reads as a glow
            drawArc(Ps3kPalette.Halo.copy(alpha = 0.22f), -90f, sweep, false, Offset(inset, inset), sz, style = Stroke(w * 1.7f, cap = StrokeCap.Round))
            drawArc(Ps3kPalette.Halo, -90f, sweep, false, Offset(inset, inset), sz, style = Stroke(w, cap = StrokeCap.Round))
        }
        Text("$percent%", fontWeight = FontWeight.Bold, fontSize = (size * 0.24f).sp)
    }
}
