package com.ps3k.ui.settings

import com.ps3k.bridge.core.PS3K
import com.ps3k.cache.clearRecompilerCache
import com.ps3k.cache.formatBytes
import com.ps3k.cache.recompilerCacheRoot
import com.ps3k.cache.titleCacheDir
import com.ps3k.config.SettingsScope
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ps3k.EmuState
import com.ps3k.config.Settings
import com.ps3k.i18n.I18n
import com.ps3k.i18n.str
import com.ps3k.runtime.MainActivityRuntime
import com.ps3k.ui.Colors
import com.ps3k.ui.InGameOverlay
import androidx.core.content.edit
import java.io.File
import kotlin.math.roundToInt

/**
 * Performance section of the in-game settings overlay.
 *
 * Mutates the live [Settings] state and routes the write through
 * [InGameOverlay.saveSettings], which picks the global or per-game
 * storage tier based on the overlay's current scope. Applies via
 * [Settings.applyTo] so toggles take effect immediately on a running
 * VM. Every visible setting maps 1-1 onto an EmuCore key (see Settings
 * field comments for the exact `<section>/<key>`).
 *
 * Column + verticalScroll instead of LazyColumn so the tab can sit
 * inside the wrap-content RootTabs container without needing a hard
 * height bound. List is short (~9 rows) so non-lazy is fine.
 */
@Composable
fun PerformanceTab(state: MutableState<Settings>) {
    val s = state.value
    val scroll = settingsScrollState()
    ControllerAutoScroll(scroll)

    fun apply(updated: Settings) = InGameOverlay.saveSettings(updated)

    Column(
        modifier = Modifier
            .fillMaxWidth(),
    ) {
        // Prominent latency preset: zero queued GS frames keeps the emulated CPU
        // from running ahead of presentation, and the Surface requests a matching
        // high-refresh display mode. Settings scope is supplied by InGameOverlay,
        // so the same switch naturally supports Global and Game overrides. Off
        // restores the small, smoother queue and Android's automatic refresh policy.
        // Removed: the PS2 emulator's GS vsync queue depth. RPCS3 has no equivalent knob.
        // Performance presets. Only levers that exist in the PS3 core and cost/gain something
        // measurable: SPU block size (Safe/Mega), savestate-compatible mode (slows SPUs while on),
        // and the blending path (hardware = cheaper, shader = more exact). A state that matches
        // none of them reads as "Custom" (no segment highlighted).
        run {
            fun preset(spuBlock: Int, savestate: Boolean, blending: Int) =
                s.copy(ps3 = s.ps3.copy(spuBlockSize = spuBlock, savestateCompatibleMode = savestate, blendingMode = blending))
            val presets = listOf(preset(1, false, 2), preset(0, true, 0), preset(0, true, 1))
            val idx = presets.indexOfFirst { it.ps3 == s.ps3 || (it.ps3.spuBlockSize == s.ps3.spuBlockSize &&
                it.ps3.savestateCompatibleMode == s.ps3.savestateCompatibleMode &&
                it.ps3.blendingMode == s.ps3.blendingMode) }
            SegmentedRow(
                label = str("perf.preset.label"),
                options = listOf(str("perf.preset.fast"), str("perf.preset.balanced"), str("perf.preset.quality")),
                selectedIndex = idx,
                description = str("perf.preset.description"),
                onChange = { apply(presets[it]) },
            )
        }
        HelpText(str("perf.preset.help"))
        SettingsDivider()
        // ---- Display Resolution (HW scaler), the PS2 original-style ----------------
        // Shrinks the game's OUTPUT surface (hardware-composer upscales to the
        // screen) to cut GPU present cost, heat and battery. Global pref (not a
        // Settings field) applied live to the active output surface.
        run {
            // Per-game scoped (Duda, 2026-07-28): this used to write MainActivityRuntime.prefs
            // directly, so changing it in Game scope silently moved the Global value too —
            // there was no per-game copy to write. Now it routes through the same
            // saveSettings() path as every other row in this tab.
            SegmentedRow(
                label = str("perf.displayResolution.label"),
                // Short-side render heights, not PS2 multiples. This scales the Android
                // surface, so it works regardless of core -- but 448*n was the PS2's
                // native height and meant nothing for a 720p console.
                options = listOf(str("perf.displayResolution.screen"), "1080p", "720p", "540p"),
                // Pixels, matching what onChange writes and what EmulationSurface reads. These
                // were 1/2/3 back when the value was a multiple of the PS2's 448-line height;
                // the read half was left behind when it became a short side in pixels, so every
                // pick scored no match, fell to else, and snapped the control back to Screen.
                selectedIndex = when (s.hwScaler) { 1080 -> 1; 720 -> 2; 540 -> 3; else -> 0 },
                description = str("perf.displayResolution.description"),
                onChange = {
                    apply(s.copy(hwScaler = when (it) { 1 -> 1080; 2 -> 720; 3 -> 540; else -> 0 }))
                    com.ps3k.runtime.MainActivityRuntime.surface.value?.applyOutputScale()
                },
                notDefault = s.notDefault { it.hwScaler },
            )
        }
        SettingsDivider()
        // ---- Screen resolution override (#398) ------------------------------
        // Forces the game's OUTPUT surface to a fixed 16:9 resolution instead of the
        // detected panel size — fixes 16:10 / mis-detected panels (e.g. reported 1920x1200
        // on a 1080p screen) that squish 16:9 games and widescreen patches. Global pref,
        // live-applied to the output surface; composes with the HW scaler above.
        run {
            // Per-game scoped for the same reason as the HW scaler above.
            val presets = listOf("auto", "2560x1440", "1920x1080", "1280x720")
            SegmentedRow(
                label = str("perf.screenRes.label"),
                options = listOf(str("perf.screenRes.auto"), "1440p", "1080p", "720p"),
                selectedIndex = presets.indexOf(s.screenResOverride).let { if (it >= 0) it else 0 },
                description = str("perf.screenRes.description"),
                onChange = { idx ->
                    apply(s.copy(screenResOverride = presets[idx]))
                    com.ps3k.runtime.MainActivityRuntime.surface.value?.applyOutputScale()
                },
                notDefault = s.notDefault { it.screenResOverride },
            )
        }
        // ---- Sustained Performance (#128) ---------------------------------------
        // Asks Android to hold a steady, thermally-sustainable clock instead of
        // boost-then-throttle. Better for long sessions on handhelds, but it CAPS the
        // peak clock so peak-hungry games can lose fps — a user choice, default Off.
        // Global pref, applied at launch (MainActivityRuntime.onCreate) and live here via the window.
        run {
            val sustained = remember { androidx.compose.runtime.mutableStateOf(com.ps3k.runtime.MainActivityRuntime.prefs.getBoolean("ui.sustainedPerf", false)) }
            SegmentedRow(
                label = str("perf.sustainedPerformance.label"),
                options = listOf(str("common.off"), str("common.on")),
                selectedIndex = if (sustained.value) 1 else 0,
                description = str("perf.sustainedPerformance.description"),
                onChange = {
                    val on = it == 1
                    sustained.value = on
                    com.ps3k.runtime.MainActivityRuntime.prefs.edit {
                        putBoolean(
                            "ui.sustainedPerf",
                            on
                        )
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                        runCatching {
                            (com.ps3k.runtime.MainActivityRuntime.surface.value?.context as? android.app.Activity)
                                ?.window?.setSustainedPerformanceMode(on)
                        }
                    }
                },
                notDefault = sustained.value,
            )
        }
        // ---- CPU clock hint (ADPF) ---------------------------------------------
        // PerformanceHintManager: reports the per-frame CPU work to the OS scheduler so it can
        // raise the EE/GS/MTVU threads' CPU frequency toward the frame deadline, countering the
        // DVFS governor under-clocking emulation's bursty load. EXPERIMENTAL, default OFF.
        // No-op below API 33. Applied at launch (MainActivityRuntime) + live here.
        run {
            val adpf = remember { androidx.compose.runtime.mutableStateOf(com.ps3k.runtime.MainActivityRuntime.prefs.getBoolean("ui.adpf", false)) }
            SegmentedRow(
                label = str("perf.adpf.label"),
                options = listOf(str("common.off"), str("common.on")),
                selectedIndex = if (adpf.value) 1 else 0,
                description = str("perf.adpf.description"),
                onChange = {
                    val on = it == 1
                    adpf.value = on
                    com.ps3k.runtime.MainActivityRuntime.prefs.edit { putBoolean("ui.adpf", on) }
                    runCatching { com.ps3k.bridge.NativeApp.setAdpfEnabled(on) }
                },
                notDefault = adpf.value,
            )
        }
        SettingsDivider()
        // ---- Silence all logs ---------------------------------------------------
        // A genuine performance lever, not a debug knob: a few games log thousands of lines a
        // second and every one costs a write. Measured at 5-7 FPS on LittleBigPlanet 2, which
        // can be the difference between unplayable and playable.
        //
        // Default OFF, deliberately. A bug report without a log is usually unfixable, and the
        // description says so in as many words -- the setting is here for people who already
        // know the trade and want the frames.
        SegmentedRow(
            label = str("perf.silenceLogs.label"),
            options = listOf(str("common.off"), str("common.on")),
            selectedIndex = if (s.ps3.silenceAllLogs) 1 else 0,
            description = str("perf.silenceLogs.description"),
            onChange = { apply(s.copy(ps3 = s.ps3.copy(silenceAllLogs = it == 1))) },
            notDefault = s.notDefault { it.ps3.silenceAllLogs },
        )
        SettingsDivider()
        // Affinity Control Mode — opt-in CPU pinning for the EE/VU/GS threads. Android normally
        // leaves them unpinned on purpose (EAS puts the busiest thread on the prime core, and
        // pinning VU to a mid-tier big core measured ~1.4x slower), so this is EXPERIMENTAL and
        // default Disabled. It exists because the tradeoff is workload-dependent: GS-bound titles
        // benefited from an explicitly placed GS thread. Applies on the next boot.
        // The PS3 has no EE/VU/GS -- those are PS2 silicon. RPCS3's analogue is
        // Thread Scheduler Mode, which is three modes, not six orderings. The old
        // picker offered eight options that all collapsed onto these three, so
        // five of them silently did the same thing.
        SegmentedGridRow(
            label = str("perf.scheduler.label"),
            options = listOf(
                str("perf.scheduler.os"),
                str("perf.scheduler.rpcs3"),
                str("perf.scheduler.rpcs3Alt"),
            ),
            selectedIndex = s.affinityMode.coerceIn(0, 2),
            columns = 1,
            description = str("perf.scheduler.description"),
            onChange = { apply(s.copy(affinityMode = it)) },
            notDefault = s.notDefault { it.affinityMode },
        )
        SettingsDivider()
        // PS3 CPU. The PS2 speedhacks that were here (EE cycle rate/skip, VU
        // clamping, FPU round modes) describe silicon the PS3 does not have --
        // none of them had anywhere to go in the RPCS3 config.
        CollapsibleSection(str("perf.ps3cpu.title"), initiallyExpanded = true) {
            SegmentedGridRow(
                label = str("perf.ppuDecoder.label"),
                options = listOf(str("perf.decoder.interpreter"), str("perf.decoder.llvm")),
                selectedIndex = s.ps3.ppuDecoder.coerceIn(0, 1),
                columns = 2,
                description = str("perf.ppuDecoder.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(ppuDecoder = it))) },
                notDefault = s.notDefault { it.ps3.ppuDecoder },
            )
            SettingsDivider()
            SegmentedGridRow(
                label = str("perf.spuDecoder.label"),
                options = listOf(
                    str("perf.decoder.interpreter"),
                    str("perf.decoder.interpreterDyn"),
                    str("perf.decoder.asmjit"),
                    str("perf.decoder.llvm"),
                ),
                selectedIndex = s.ps3.spuDecoder.coerceIn(0, 3),
                columns = 2,
                description = str("perf.spuDecoder.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(spuDecoder = it))) },
                notDefault = s.notDefault { it.ps3.spuDecoder },
            )
            SettingsDivider()
            SegmentedGridRow(
                label = str("perf.spuBlockSize.label"),
                options = listOf("Safe", "Mega", "Giga"),
                selectedIndex = s.ps3.spuBlockSize.coerceIn(0, 2),
                columns = 3,
                description = str("perf.spuBlockSize.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(spuBlockSize = it))) },
                notDefault = s.notDefault { it.ps3.spuBlockSize },
            )
            SettingsDivider()
            // str() is @Composable, so it cannot be called from inside the
            // (non-composable) valueFormatter lambda -- resolve it up front.
            val autoLabel = str("common.auto")
            IntSliderRow(
                label = str("perf.preferredSpuThreads.label"),
                value = s.ps3.preferredSpuThreads.coerceIn(0, 6),
                min = 0,
                max = 6,
                description = str("perf.preferredSpuThreads.description"),
                valueFormatter = { if (it == 0) autoLabel else "$it" },
                onChange = { apply(s.copy(ps3 = s.ps3.copy(preferredSpuThreads = it))) },
                notDefault = s.notDefault { it.ps3.preferredSpuThreads },
            )
            SettingsDivider()
            IntSliderRow(
                label = str("perf.llvmThreads.label"),
                value = s.ps3.llvmThreads.coerceIn(0, 8),
                min = 0,
                max = 8,
                description = str("perf.llvmThreads.description"),
                valueFormatter = { if (it == 0) autoLabel else "$it" },
                onChange = { apply(s.copy(ps3 = s.ps3.copy(llvmThreads = it))) },
                notDefault = s.notDefault { it.ps3.llvmThreads },
            )
            SettingsDivider()
            IntSliderRow(
                label = str("perf.maxSpursThreads.label"),
                value = s.ps3.maxSpursThreads.coerceIn(1, 6),
                min = 1,
                max = 6,
                description = str("perf.maxSpursThreads.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(maxSpursThreads = it))) },
                notDefault = s.notDefault { it.ps3.maxSpursThreads },
            )
            SettingsDivider()
            IntSliderRow(
                label = str("perf.clocksScale.label"),
                value = s.ps3.clocksScale.coerceIn(10, 300),
                min = 10,
                max = 300,
                description = str("perf.clocksScale.description"),
                valueFormatter = { "$it%" },
                onChange = { apply(s.copy(ps3 = s.ps3.copy(clocksScale = it))) },
                notDefault = s.notDefault { it.ps3.clocksScale },
            )
            SettingsDivider()
            ToggleRow(
                label = str("perf.spuCache.label"),
                value = s.ps3.spuCache,
                description = str("perf.spuCache.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(spuCache = it))) },
                notDefault = s.notDefault { it.ps3.spuCache },
            )
            SettingsDivider()
            ToggleRow(
                label = str("perf.llvmPrecompile.label"),
                value = s.ps3.llvmPrecompile,
                description = str("perf.llvmPrecompile.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(llvmPrecompile = it))) },
                notDefault = s.notDefault { it.ps3.llvmPrecompile },
            )
            SettingsDivider()
            ToggleRow(
                label = str("perf.spuLoopDetection.label"),
                value = s.ps3.spuLoopDetection,
                description = str("perf.spuLoopDetection.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(spuLoopDetection = it))) },
                notDefault = s.notDefault { it.ps3.spuLoopDetection },
            )
            SettingsDivider()
            ToggleRow(
                label = str("perf.accurateSpuDma.label"),
                value = s.ps3.accurateSpuDma,
                description = str("perf.accurateSpuDma.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(accurateSpuDma = it))) },
                notDefault = s.notDefault { it.ps3.accurateSpuDma },
            )
            SettingsDivider()
            // Sits with the SPU rows because that is what it costs, not under a savestate
            // heading where it would read as free.
            ToggleRow(
                label = str("perf.savestateCompatible.label"),
                value = s.ps3.savestateCompatibleMode,
                description = str("perf.savestateCompatible.description"),
                onChange = { apply(s.copy(ps3 = s.ps3.copy(savestateCompatibleMode = it))) },
                notDefault = s.notDefault { it.ps3.savestateCompatibleMode },
            )
        }
        // Accuracy knobs (SPU reservation, cache line, xfloat) live in the Fixes tab only.
        SettingsDivider()
        // Compiled-code caches. Separate from the shader cache on the Renderer tab:
        // these hold recompiled PPU/SPU code, not GPU pipelines.
        CollapsibleSection(str("perf.caches.title")) {
            ClearCacheRow(spuOnly = true)
            SettingsDivider()
            ClearCacheRow(spuOnly = false)
        }
    }
}


@Composable
private fun ClearCacheRow(spuOnly: Boolean) {
    val context = LocalContext.current
    val status = remember { mutableStateOf("") }
    val confirming = remember { mutableStateOf(false) }
    // Settings opened for one game (from the library or in game) clear only that game's caches.
    // This used to clear every game's from either place, which a tester lost all of theirs to.
    val gameSerial = InGameOverlay.currentSerial.value
        ?.takeIf { InGameOverlay.settingsScope.value == SettingsScope.Game && it.isNotBlank() }
    val forGame = gameSerial != null
    val labelKey = if (spuOnly) "perf.clearSpuCache.label" else "perf.clearPpuCache.label"
    val descKey = when {
        spuOnly && forGame -> "perf.clearSpuCache.descriptionGame"
        spuOnly -> "perf.clearSpuCache.description"
        forGame -> "perf.clearPpuCache.descriptionGame"
        else -> "perf.clearPpuCache.description"
    }
    val confirmKey = when {
        spuOnly && forGame -> "perf.clearSpuCache.confirmGame"
        spuOnly -> "perf.clearSpuCache.confirm"
        forGame -> "perf.clearPpuCache.confirmGame"
        else -> "perf.clearPpuCache.confirm"
    }

    if (confirming.value) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirming.value = false },
            title = { Text(str(labelKey)) },
            text = { Text(str(confirmKey)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirming.value = false
                    status.value = clearCompiledCode(context, spuOnly, gameSerial)
                    Toast.makeText(context, status.value, Toast.LENGTH_SHORT).show()
                }) { Text(str("action.delete")) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirming.value = false }) {
                    Text(str("action.cancel"))
                }
            },
        )
    }

    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(rowAura())
            .clickable {
                // Refuse while a game is loaded: the running VM holds these files open and
                // is still writing to them, so deleting underneath it achieves nothing useful
                // and risks a half-written cache on the next boot.
                if (MainActivityRuntime.eState.value != EmuState.STOPPED) {
                    status.value = I18n.get("perf.clearCache.stopFirst")
                    Toast.makeText(context, status.value, Toast.LENGTH_SHORT).show()
                } else {
                    confirming.value = true
                }
            }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column {
            Text(
                str(labelKey),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                status.value.ifEmpty { I18n.get(descKey) },
                color = Colors.accentBlue,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Clears the compiled code of every game, or of [serial] only, and returns the message to show. */
private fun clearCompiledCode(context: Context, spuOnly: Boolean, serial: String?): String {
    // Again at confirm time, in case a game started while the dialog was open.
    if (MainActivityRuntime.eState.value != EmuState.STOPPED) return I18n.get("perf.clearCache.stopFirst")

    // One game's caches all sit under its title directory; the firmware modules' PPU caches at
    // the top level are shared by every game, so a per-game clear leaves them alone.
    val root = if (serial != null) titleCacheDir(context, serial) else recompilerCacheRoot(context)
    if (root == null || !root.isDirectory) return I18n.get("perf.clearCache.alreadyEmpty")

    val (count, bytes) = clearRecompilerCache(root, spuOnly)
    return if (count > 0) I18n.get("perf.clearCache.done").format(count, formatBytes(bytes))
    else I18n.get("perf.clearCache.alreadyEmpty")
}


