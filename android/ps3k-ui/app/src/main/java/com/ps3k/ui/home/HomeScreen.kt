package com.ps3k.ui.home

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.ps3k.EnglishTitles
import com.ps3k.GameInfo
import com.ps3k.FirmwareCompile
import com.ps3k.i18n.str
import com.ps3k.navigation.AppRoute
import com.ps3k.navigation.UiNavigator
import com.ps3k.runtime.MainActivityRuntime
import com.ps3k.ui.common.CoverFallbackChain
import kotlin.math.abs

/**
 * The library: a grid of covers, a search field and a settings button. Tap launches, long press
 * opens the game's own settings. Everything else the old library carried (shelf and list
 * layouts, backgrounds, themes, categories, recents, context menus) is gone on purpose.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onOpenMenu: () -> Unit,
    onOpenGameSettings: (GameInfo) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(),
) {
    val state = viewModel.state.value
    val directories = MainActivityRuntime.romsDirs.value
    val nativeReady = MainActivityRuntime.nativeReady.value
    val context = LocalContext.current
    val gridState = rememberLazyGridState()
    val searchPlaceholder = str("games.search.placeholder")
    var actionGame by remember { mutableStateOf<GameInfo?>(null) }
    var deleteGame by remember { mutableStateOf<GameInfo?>(null) }

    actionGame?.let { g ->
        AlertDialog(
            onDismissRequest = { actionGame = null },
            title = { Text(g.displayTitle(EnglishTitles.enabled.value), maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                val played = remember(g) { com.ps3k.Trophies.playedRu(com.ps3k.PlayTime.playedSeconds(g.serial)) }
                val trophies = remember(g) { com.ps3k.Trophies.progress(g.serial) }
                Column {
                    Text(g.serial.orEmpty(), color = Color(0xFFA8A8B0))
                    Text("В игре: ${played.ifEmpty { "ещё не запускалась" }}")
                    Text("Достижения: " + (trophies?.let { "${it.unlocked} из ${it.total}" } ?: "нет данных"))
                    // Подготовка одной выбранной игры (сборка кэша без запуска): за раз только одна, чтобы не
                    // грузить телефон; можно заняться другим, ход в уведомлении.
                    val eboot = remember(g) { com.ps3k.BackgroundCompile.ebootFor(g) }
                    if (eboot != null) {
                        val busy = com.ps3k.BackgroundCompile.active.value != null
                        androidx.compose.material3.TextButton(
                            enabled = !busy,
                            onClick = {
                                actionGame = null
                                com.ps3k.CompileService.startCompileOnly(context, g.displayTitle(EnglishTitles.enabled.value), eboot)
                            },
                        ) { Text(if (busy) "Уже готовится другая игра" else "Подготовить игру") }
                        var auto by remember { mutableStateOf(com.ps3k.AutoPrepare.enabled(context)) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Switch(
                                checked = auto,
                                onCheckedChange = { auto = it; com.ps3k.AutoPrepare.setEnabled(context, it) },
                            )
                            Text("  Готовить новые игры сам после установки", fontSize = 13.sp)
                        }
                        var p3ls by remember { mutableStateOf(com.ps3k.p3ls.P3ls.enabled(context)) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Switch(
                                checked = p3ls,
                                onCheckedChange = { p3ls = it; com.ps3k.p3ls.P3ls.setEnabled(context, it) },
                            )
                            Text("  Локальный сервер сети (P3LS, опыт)", fontSize = 13.sp)
                        }
                        if (remember { com.ps3k.BackgroundCompile.batteryRestricted(context) }) {
                            Text("Чтобы подготовка не прерывалась при заблокированном экране, разреши приложению работу без ограничений батареи.", color = Color(0xFFA8A8B0), fontSize = 12.sp)
                            androidx.compose.material3.TextButton(onClick = { com.ps3k.BackgroundCompile.openBatterySettings(context) }) { Text("Настройки батареи") }
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { actionGame = null; onOpenGameSettings(g) }) { Text("Настройки игры") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { actionGame = null; deleteGame = g }) {
                    Text("Удалить", color = Color(0xFFFF8A8A))
                }
            },
        )
    }
    deleteGame?.let { g ->
        var related by remember(g) { mutableStateOf(true) }
        val usage by androidx.compose.runtime.produceState<Pair<Long, Int>?>(null, g) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { viewModel.diskUsage(g) }
        }
        AlertDialog(
            onDismissRequest = { deleteGame = null },
            title = { Text("Удалить игру?") },
            text = {
                Column {
                    Text("«${g.displayTitle(EnglishTitles.enabled.value)}» будет удалена из памяти эмулятора. Сохранения лежат отдельно и не затрагиваются.")
                    usage?.let { (bytes, dlc) ->
                        Spacer(Modifier.height(8.dp))
                        Text("Занимает ${"%.2f".format(bytes / 1024.0 / 1024.0 / 1024.0)} ГБ", color = Color(0xFFA8A8B0))
                        if (dlc > 0) {
                            Row(
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                modifier = Modifier.clickable { related = !related },
                            ) {
                                androidx.compose.material3.Checkbox(checked = related, onCheckedChange = { related = it })
                                Text("Удалить и связанное: DLC ($dlc)")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    deleteGame = null
                    viewModel.deleteInstalled(g, related) { ok ->
                        Toast.makeText(context, if (ok) "Игра удалена" else "Нечего удалять: это не установленная игра", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Удалить", color = Color(0xFFFF8A8A)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { deleteGame = null }) { Text("Отмена") }
            },
        )
    }
    LaunchedEffect(directories, nativeReady) { viewModel.load(directories, nativeReady) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.checkForChanges()
    }
    DisposableEffect(viewModel, onOpenMenu) {
        HomeInputController.bind(viewModel, onOpenMenu)
        onDispose { HomeInputController.unbind(viewModel) }
    }
    LaunchedEffect(state.error) {
        state.error?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(state.selectedIndex, HomeInputController.navigated.value) {
        if (HomeInputController.navigated.value && state.visibleGames.isNotEmpty()) {
            gridState.animateScrollToItem(state.selectedIndex.coerceIn(0, state.visibleGames.lastIndex))
        }
    }
    LaunchedEffect(HomeInputController.scrollVelocity.floatValue) {
        while (HomeInputController.scrollVelocity.floatValue != 0f) {
            gridState.dispatchRawDelta(HomeInputController.scrollVelocity.floatValue * 28f)
            kotlinx.coroutines.delay(16)
        }
    }

    Row(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
    NavRail()
    Column(Modifier.weight(1f).fillMaxHeight()) {
        Column(Modifier.padding(start = 16.dp, top = 8.dp)) {
            Text(str("library.title"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(str("library.subtitle"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable {
                        com.ps3k.ui.home.LibraryKeyboard.open(state.query, viewModel::setQuery, searchPlaceholder)
                    }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    state.query.ifEmpty { searchPlaceholder },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        var crashShown by remember { mutableStateOf(com.ps3k.log.Ps3kLog.unseenCrash() != null) }
        if (crashShown) {
            val savedText = str("crash.banner.saved")
            val failText = str("app.saveLogs.fail")
            var info by remember { mutableStateOf<String?>(null) }
            val crashScope = androidx.compose.runtime.rememberCoroutineScope()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    info ?: str("crash.banner"),
                    Modifier.weight(1f),
                    color = Color(0xFFFFD27A),
                    style = MaterialTheme.typography.bodyMedium,
                )
                androidx.compose.material3.TextButton(onClick = {
                    crashScope.launch {
                        val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.ps3k.log.Ps3kLog.exportArchive(context)
                        }
                        info = if (uri != null) savedText else failText
                        if (uri != null) com.ps3k.log.Ps3kLog.markCrashesSeen()
                    }
                }) { Text(str("crash.banner.save")) }
                androidx.compose.material3.TextButton(onClick = {
                    com.ps3k.log.Ps3kLog.markCrashesSeen(); crashShown = false
                }) { Text(str("crash.banner.dismiss")) }
            }
        }

        if (state.visibleGames.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        state.scanning || !state.initialized -> str("games.scanning")
                        directories.isEmpty() -> str("games.empty.noFolders")
                        else -> str("games.empty.noGames")
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(32.dp),
                )
            }
        } else {
            val columns = 1 // список: одна колонка, навигация вверх/вниз на одну игру
            HomeInputController.setColumnCount(columns)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = gridState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(state.visibleGames, key = { _, g -> g.uri.toString() }) { index, game ->
                    GameRow(
                        game = game,
                        selected = HomeInputController.navigated.value && index == state.selectedIndex,
                        onClick = { viewModel.setSelection(index); viewModel.launch(game) },
                        onLongClick = { actionGame = game },
                    )
                }
            }
        }
        com.ps3k.ui.common.PadHintBar(
            listOf(
                com.ps3k.ui.common.PadHint(com.ps3k.ui.common.PadKey.Dpad, str("hint.select")),
                com.ps3k.ui.common.PadHint(com.ps3k.ui.common.PadKey.A, str("hint.play")),
                com.ps3k.ui.common.PadHint(com.ps3k.ui.common.PadKey.X, str("hint.gameSettings")),
                com.ps3k.ui.common.PadHint(com.ps3k.ui.common.PadKey.B, str("hint.settings")),
                com.ps3k.ui.common.PadHint(com.ps3k.ui.common.PadKey.R1, str("trophies.title")),
            ),
        )
    }
    }

    com.ps3k.ui.onboarding.PermissionsGate()
    val appContext = LocalContext.current

    viewModel.pendingInstall.value?.let { game ->
        val running = viewModel.installing.value
        AlertDialog(
            onDismissRequest = { if (!running) viewModel.dismissInstall() },
            title = { Text(str("library.install.title")) },
            text = {
                Text(
                    viewModel.installMessage.value
                        ?: if (running) str("library.install.running")
                        else str("library.install.message").format(game.displayTitle(EnglishTitles.enabled.value)),
                )
            },
            confirmButton = {
                TextButton(enabled = !running, onClick = { viewModel.confirmInstall(game, false) }) {
                    Text(if (running) str("library.install.running.short") else str("packages.updates.installThis"))
                }
            },
            dismissButton = { TextButton(enabled = !running, onClick = { viewModel.dismissInstall() }) { Text(str("action.cancel")) } },
        )
    }

    FirmwareCompile.progress.value?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(str("games.compilingFirmware.title")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(str("games.compilingFirmware.body"))
                    val fraction = progress.fraction
                    if (fraction != null) androidx.compose.material3.LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    else androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    progress.countText()?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {},
        )
    }
}

/** Left rail: the whole navigation of the app. Library is where you are; Settings and the log
 *  export sit one tap away, so nothing has to be hunted for. */
@Composable
private fun NavRail() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val okText = str("app.saveLogs.done")
    val failText = str("app.saveLogs.fail")
    val outline = MaterialTheme.colorScheme.outline
    Column(
        Modifier.fillMaxHeight().width(88.dp).background(com.ps3k.ui.theme.Ps3kPalette.Black)
            .border(androidx.compose.foundation.BorderStroke(1.dp, outline.copy(alpha = 0.5f)), RectangleShape)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NeonLogo(Modifier.width(60.dp).padding(bottom = 14.dp).clickable { UiNavigator.navigate(AppRoute.Extensions) })
        RailItem(com.ps3k.ui.common.Ico.Library, str("games.section.library"), true) {}
        com.ps3k.extensions.ExtensionManager.screens().forEach { e ->
            RailItem(com.ps3k.ui.common.Ico.Puzzle, e.manifest.title, false) { UiNavigator.navigate(AppRoute.ExtensionScreen(e.manifest.id)) }
        }
        RailItem(com.ps3k.ui.common.Ico.Trophy, str("trophies.title"), false) { UiNavigator.navigate(AppRoute.Trophies()) }
        RailItem(com.ps3k.ui.common.Ico.Settings, str("group.settings"), false) { UiNavigator.navigate(AppRoute.Settings()) }
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        RailItem(com.ps3k.ui.common.Ico.Log, str("app.saveLogs.short"), false) {
            scope.launch {
                val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.ps3k.log.Ps3kLog.exportArchive(context)
                }
                Toast.makeText(context, if (uri != null) okText else failText, Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
private fun RailItem(icon: com.ps3k.ui.common.Ico, label: String, selected: Boolean, onClick: () -> Unit) {
    val neon = com.ps3k.ui.theme.Ps3kPalette.Neon
    val tint = if (selected) neon else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(RoundedCornerShape(14.dp))
            .then(if (selected) Modifier.border(1.5.dp, neon, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        com.ps3k.ui.common.Ps3kIcon(icon, tint = tint, size = 26.dp)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
    }
}

@Composable
private fun ToolbarButton(glyph: String, onClick: () -> Unit) {
    val neon = com.ps3k.ui.theme.Ps3kPalette.Neon
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(22.dp))
            .background(com.ps3k.ui.theme.Ps3kPalette.Black)
            .border(1.5.dp, neon, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { com.ps3k.ui.common.GlyphIcon(glyph, tint = neon, size = 22.dp) }
}

/** The PS logo with the three-layer neon glow from the design: sharp core, halo, aura. */
@Composable
private fun NeonLogo(modifier: Modifier = Modifier) {
    val ratio = 422f / 160f
    Box(modifier.aspectRatio(ratio)) {
        val painter = androidx.compose.ui.res.painterResource(com.ps3k.R.drawable.ps_logo)
        val halo = com.ps3k.ui.theme.Ps3kPalette.Halo
        androidx.compose.foundation.Image(
            painter, null, Modifier.fillMaxSize().androidx_blur(14.dp),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(halo.copy(alpha = 0.55f)),
        )
        androidx.compose.foundation.Image(
            painter, null, Modifier.fillMaxSize().androidx_blur(5.dp),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(halo.copy(alpha = 0.8f)),
        )
        androidx.compose.foundation.Image(painter, null, Modifier.fillMaxSize())
    }
}

private fun Modifier.androidx_blur(radius: androidx.compose.ui.unit.Dp): Modifier =
    this.blur(radius)

/** Строка списка библиотеки: название и серийный номер, без обложки. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun GameRow(game: GameInfo, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val title = game.displayTitle(EnglishTitles.enabled.value)
    val neon = com.ps3k.ui.theme.Ps3kPalette.Neon
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF131316))
            .border(if (selected) 1.5.dp else 1.dp, if (selected) neon else Color(0xFF2A2A2F), shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            color = if (selected) neon else Color(0xFFE6E6EA),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            game.serial.orEmpty(), style = MaterialTheme.typography.labelLarge, color = Color(0xFFA8A8B0),
            maxLines = 1,
        )
    }
}


@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun GameTile(game: GameInfo, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val title = game.displayTitle(EnglishTitles.enabled.value)
    val neon = com.ps3k.ui.theme.Ps3kPalette.Neon
    val halo = com.ps3k.ui.theme.Ps3kPalette.Halo
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(260f / 300f)
                .then(if (selected) Modifier.neonGlow(halo, 12.dp, shape) else Modifier)
                .clip(shape)
                .background(Color(0xFF131316))
                .border(if (selected) 1.5.dp else 1.dp, if (selected) neon else Color(0xFF2A2A2F), shape),
        ) {
            val context = LocalContext.current
            val model = game.coverModel
            val request = remember(model) {
                ImageRequest.Builder(context).data(model).size(360, 500).precision(Precision.INEXACT).allowHardware(true).crossfade(false).build()
            }
            if (model == null) {
                CoverPlaceholder(title)
            } else {
                SubcomposeAsyncImage(
                    model = request, contentDescription = title, modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                    loading = { CoverPlaceholder(title) },
                    error = {
                        CoverFallbackChain(
                            models = listOfNotNull(game.discIconFile),
                            contentDescription = title, contentScale = ContentScale.Fit,
                            placeholder = { CoverPlaceholder(title) },
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
            color = if (selected) neon else Color(0xFFE6E6EA),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp),
        )
        Text(
            game.serial.orEmpty(), style = MaterialTheme.typography.labelSmall, color = Color(0xFFA8A8B0),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/** Soft halo around a selected card (drawn behind it, no layout cost). */
private fun Modifier.neonGlow(color: Color, radius: androidx.compose.ui.unit.Dp, shape: RoundedCornerShape): Modifier =
    this.drawBehind {
        val r = radius.toPx()
        for (i in 1..3) {
            val grow = r * i / 3f
            drawRoundRect(
                color.copy(alpha = 0.16f), topLeft = androidx.compose.ui.geometry.Offset(-grow, -grow),
                size = androidx.compose.ui.geometry.Size(size.width + grow * 2, size.height + grow * 2),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx() + grow),
            )
        }
    }

@Composable
private fun CoverPlaceholder(title: String) {
    Box(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF131316), Color(0xFF0B0B0D)))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
            color = Color(0xFFA8A8B0), textAlign = TextAlign.Center,
            maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp),
        )
    }
}

/** Gamepad access to the library: the d-pad moves the highlighted cover, A launches, Y opens the game's settings. */
object HomeInputController {
    private var owner: HomeViewModel? = null
    private var openMenu: (() -> Unit)? = null
    private var columns = 3
    val scrollVelocity = mutableFloatStateOf(0f)
    val navigated = androidx.compose.runtime.mutableStateOf(false)

    fun bind(viewModel: HomeViewModel, onOpenMenu: () -> Unit) {
        owner = viewModel
        openMenu = onOpenMenu
        navigated.value = false
    }

    fun unbind(viewModel: HomeViewModel) {
        if (owner === viewModel) {
            owner = null
            openMenu = null
            scrollVelocity.floatValue = 0f
        }
    }

    fun setColumnCount(value: Int) { columns = value.coerceAtLeast(1) }

    fun active(): Boolean = owner != null

    fun move(dx: Int, dy: Int): Boolean {
        val viewModel = owner ?: return false
        navigated.value = true
        if (com.ps3k.ui.common.PadInput.justActivated) return true
        if (dx != 0) viewModel.moveSelection(dx)
        if (dy != 0) viewModel.moveSelection(dy * columns)
        return true
    }

    fun confirm(): Boolean {
        val viewModel = owner ?: return false
        if (com.ps3k.ui.common.PadInput.justActivated) return true
        val game = viewModel.selectedGame() ?: return false
        viewModel.launch(game)
        return true
    }

    fun openSelectedSettings(): Boolean {
        val game = owner?.selectedGame() ?: return false
        UiNavigator.navigate(AppRoute.Settings(game = game))
        return true
    }

    /** Triangle: the same per-game settings as Y; the old context menu is gone. */
    fun openSelectedMenu(): Boolean = openSelectedSettings()

    fun scroll(velocity: Float): Boolean {
        if (owner == null) return false
        scrollVelocity.floatValue = if (abs(velocity) > 0.08f) velocity.coerceIn(-1f, 1f) else 0f
        return true
    }

    fun back(): Boolean {
        openMenu?.invoke() ?: return false
        return true
    }

    /** R1 / L1 hop between the rail's sections: Trophies on the right. */
    fun cycleLayout(): Boolean {
        if (owner == null) return false
        UiNavigator.navigate(AppRoute.Trophies())
        return true
    }
    fun cycleSort(): Boolean = false
}
