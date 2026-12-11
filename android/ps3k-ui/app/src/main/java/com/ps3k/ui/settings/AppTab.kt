package com.ps3k.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.BorderStroke
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import com.ps3k.i18n.I18n
import com.ps3k.i18n.str
import com.ps3k.navigation.AppRoute
import com.ps3k.navigation.UiNavigator
import com.ps3k.packages.FrontendExport
import com.ps3k.runtime.MainActivityRuntime
import com.ps3k.ui.theme.BootLogoPreferences
import com.ps3k.ui.theme.ThemeMode
import com.ps3k.ui.theme.ThemePreferences
import com.ps3k.ui.theme.LauncherOrientationPreferences
import com.ps3k.ui.theme.ToolbarPositionPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.Brush
import com.ps3k.ui.theme.LibraryBackgroundColorPreferences
import com.ps3k.ui.theme.LibraryChromePreferences
import java.io.File

/**
 * Fetch RPCS3's per-title recommended settings.
 *
 * Lives here rather than under Performance because it is a one-off maintenance action like
 * the language and theme rows around it, not a tuning knob, and it was unfindable at the
 * bottom of a long tuning list.
 *
 * The core already applies these at boot through get_database_config; this only keeps the
 * on-disk copy current. Manual rather than automatic on launch, since it is a network call
 * to a third party and an emulator should not reach out unasked.
 */
@Composable
private fun ConfigDatabaseRow() {
    val status = remember { mutableStateOf("") }
    val busy = remember { mutableStateOf(false) }
    // Mirrored into state so the toggle and the remove row recompose on change; both read
    // through to SharedPreferences, which Compose cannot observe on its own.
    val stored = remember { mutableStateOf(com.ps3k.config.ConfigDatabase.titleCount()) }
    val applying = remember { mutableStateOf(com.ps3k.config.ConfigDatabase.isEnabled()) }
    val confirmRemove = remember { mutableStateOf(false) }

    val summary = status.value.ifEmpty {
        val count = stored.value
        if (count > 0) I18n.get("perf.configDb.have").format(count)
        else I18n.get("perf.configDb.description")
    }

    // In the XMB: download (or update), apply, and remove, each an item, with the outcome in the
    // XMB's own dialog.

    if (confirmRemove.value) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemove.value = false },
            title = { Text(str("perf.configDb.remove")) },
            text = { Text(I18n.get("perf.configDb.removeConfirm").format(stored.value)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmRemove.value = false
                    com.ps3k.config.ConfigDatabase.remove()
                    stored.value = 0
                    applying.value = true
                    status.value = I18n.get("perf.configDb.removed")
                }) { Text(str("perf.configDb.remove")) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmRemove.value = false }) {
                    Text(str("action.cancel"))
                }
            },
        )
    }

    Surface(
        onClick = {
            if (busy.value) return@Surface
            busy.value = true
            status.value = I18n.get("perf.configDb.downloading")
            MainActivityRuntime.invoke {
                val written = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.ps3k.config.ConfigDatabase.refresh()
                }
                busy.value = false
                // Status text only, no Toast. MainActivityRuntime.invoke resumes on a pool
                // thread, and Toast.makeText there throws "Can't toast on a thread that has
                // not called Looper.prepare()", which crashed the app on every download.
                // Compose state is safe to write from any thread.
                status.value = if (written >= 0) {
                    stored.value = written
                    I18n.get("perf.configDb.done").format(written)
                } else {
                    I18n.get("perf.configDb.failed")
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                str("perf.configDb.label"),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                summary,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
            )
        }
    }

    // Only meaningful once something has been downloaded, so they stay hidden until then
    // rather than offering to toggle and delete nothing.
    if (stored.value > 0) {
        ToggleRow(
            label = str("perf.configDb.apply"),
            value = applying.value,
            description = str(
                if (applying.value) "perf.configDb.applyOn" else "perf.configDb.applyOff",
            ),
            onChange = {
                com.ps3k.config.ConfigDatabase.setEnabled(it)
                applying.value = it
                status.value = ""
            },
        )

        Surface(
            onClick = { confirmRemove.value = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(
                    str("perf.configDb.remove"),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    str("perf.configDb.removeSummary"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

@Composable
fun AppTab() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SaveLogsRow()
        VerboseLogsRow()
        AutoConfigRow()
        NavLinkRow("📦", "packages.title", AppRoute.PackageInstaller)
        NavLinkRow("🧩", "ext.title", AppRoute.Extensions)
        NavLinkRow("💾", "savestate.title.loadManage", AppRoute.SaveManager())
        NavLinkRow("📀", "setup.step.bios.title", AppRoute.BiosManager)
        NavLinkRow("ⓘ", "about.title", AppRoute.About)
        GameFoldersRow()
        BackupRestoreRows()
        ConfigDatabaseRow()
        ClearCacheRow()
        ResetAllSettingsRow()
    }
}



/** Clear cached, regenerable data: compiled shader/pipeline caches (Vulkan + GL) and
 *  the cover-art image cache. All of it rebuilds automatically, so this only frees space
 *  and forces a clean rebuild — handy after a driver change or if a cache looks corrupt. */
@Composable
private fun ClearCacheRow() {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    Surface(
        onClick = { status = clearAppCaches(context) },
        modifier = Modifier.fillMaxWidth()
            .controllerFocusable("app.clearCache", RoundedCornerShape(20.dp), onConfirm = { status = clearAppCaches(context) }),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.46f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(46.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    com.ps3k.ui.common.GlyphIcon("🧹", tint = MaterialTheme.colorScheme.onPrimaryContainer, size = 22.dp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(str("app.clearCache"), style = MaterialTheme.typography.titleMedium)
                Text(
                    status.ifEmpty { str("app.clearCache.desc") },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A row that opens another screen (PKG manager, saves, firmware, about). */
@Composable
private fun NavLinkRow(glyph: String, titleKey: String, route: AppRoute) {
    val open = { UiNavigator.navigate(route) }
    Surface(
        onClick = open,
        modifier = Modifier.fillMaxWidth().controllerFocusable("app.nav.$titleKey", RoundedCornerShape(20.dp), onConfirm = open),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.46f)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.ps3k.ui.common.GlyphIcon(glyph, tint = MaterialTheme.colorScheme.primary, size = 24.dp)
            Spacer(Modifier.width(14.dp))
            Text(str(titleKey), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
    }
}

/** Zip all PS3K logs (app/emu/game/ext/crash) into Download/PS3K. */
@Composable
private fun SaveLogsRow() {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val busyText = str("app.saveLogs.busy")
    val doneText = str("app.saveLogs.done")
    val failText = str("app.saveLogs.fail")
    val run: () -> Unit = {
        status = busyText
        scope.launch {
            val uri = withContext(Dispatchers.IO) { com.ps3k.log.Ps3kLog.exportArchive(context) }
            status = if (uri != null) doneText else failText
        }
    }
    Surface(
        onClick = run,
        modifier = Modifier.fillMaxWidth()
            .controllerFocusable("app.saveLogs", RoundedCornerShape(20.dp), onConfirm = run),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.46f)),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(str("app.saveLogs"), style = MaterialTheme.typography.titleMedium)
            Text(
                status.ifEmpty { str("app.saveLogs.desc") },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Put every global setting back to its default in one go.
 *
 *  The per-tab Reset in the top bar only covers the page you are looking at, which is right for
 *  undoing one experiment but tedious when a config has drifted across half a dozen tabs. This is
 *  the "start clean" button. Per-game overrides are deliberately left alone: they belong to
 *  individual games, are invisible from here, and wiping them from a global page would be a
 *  surprise. Controller binds live in ControllerMappings and keep their own reset. */
@Composable
private fun GameFoldersRow() {
    val context = LocalContext.current
    val dirs = MainActivityRuntime.romsDirs.value

    // The picker, the list and the remove action all go through setRomsDirs, which is the
    // same entry point first-run setup uses. Nothing here is new plumbing: romsDirs has
    // always been a List<String> persisted as a JSON array, and HomeScreen re-scans on
    // LaunchedEffect(directories, ...), so adding a folder refreshes the library by itself.
    // The only thing that was missing was a way to reach it once setup had completed.
    // Falls back to our own browser where the device has no system folder picker (issue #186);
    // a folder chosen there is stored as a plain path.
    val picker = com.ps3k.ui.common.rememberFolderPicker(
        title = str("app.gameFolders.add"),
        onTree = { uri ->
            // Persist the grant before storing the path. A SAF uri that outlives its permission
            // reads as an empty folder rather than an error, which looks like the folder was
            // added and silently contains nothing.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            MainActivityRuntime.setRomsDirs((dirs + uri.toString()).distinct())
        },
        onPath = { MainActivityRuntime.setRomsDirs((dirs + it.absolutePath).distinct()) },
    )

    // In the XMB: a list of its own, each folder (Triangle removes it) and Add Folder.

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.46f)),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(str("app.gameFolders"), style = MaterialTheme.typography.titleMedium)
            Text(
                if (dirs.isEmpty()) str("app.gameFolders.none")
                else I18n.get("app.gameFolders.count").format(dirs.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            dirs.forEach { raw ->
                // Reachability is per folder, not global. romsAccessible() answers "can we
                // start at all" with .any{}, which is the wrong question here: with two
                // locations a revoked grant (an unmounted card, typically) would otherwise
                // just show half a library with no explanation.
                val ok = remember(raw) {
                    if (raw.startsWith("/")) {
                        // A folder from our own browser: a path, read through All files access.
                        com.ps3k.ui.common.canBrowse() && java.io.File(raw).isDirectory
                    } else {
                        runCatching {
                            context.contentResolver.persistedUriPermissions.any {
                                it.uri.toString() == raw && it.isReadPermission
                            }
                        }.getOrDefault(false)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            com.ps3k.storage.StorageLabel.forFolder(context, raw),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!ok) {
                            Text(
                                str("app.gameFolders.unavailable"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    TextButton(onClick = { MainActivityRuntime.setRomsDirs(dirs - raw) }) {
                        Text(str("app.gameFolders.remove"))
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = picker, modifier = Modifier.fillMaxWidth()) {
                Text(str("app.gameFolders.add"))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                str("app.gameFolders.hint"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}


@Composable
private fun ResetAllSettingsRow() {
    var confirming by remember { mutableStateOf(false) }

    Surface(
        onClick = { confirming = true },
        modifier = Modifier.fillMaxWidth()
            .controllerFocusable("app.resetAll", RoundedCornerShape(20.dp), onConfirm = { confirming = true }),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.46f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(46.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    com.ps3k.ui.common.GlyphIcon("↺", tint = MaterialTheme.colorScheme.onPrimaryContainer, size = 22.dp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(str("app.resetAll"), style = MaterialTheme.typography.titleMedium)
                Text(
                    str("app.resetAll.desc"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirming) {
        com.ps3k.ui.common.ConfirmOverlay(
            title = str("app.resetAll"),
            message = str("app.resetAll.confirm"),
            confirmLabel = str("action.reset"),
            destructive = true,
            idPrefix = "settings-reset-all",
            onConfirm = {
                val defaults = com.ps3k.config.Settings()
                com.ps3k.ui.InGameOverlay.settingsState.value = defaults
                com.ps3k.config.ConfigStore.saveGlobal(defaults)
                // Two stores this reset used to miss, and either can decide how a game runs. A
                // tester pressed it for stock settings and still booted Killzone 3 on the PPU
                // interpreter with Vblank Rate 1. A decoder can sit in a game's own settings, and
                // a vblank rate only in All Core Settings.
                com.ps3k.config.ConfigStore.forgetPerGameDecoders()
                runCatching { com.ps3k.config.CoreSettingOverrides.forgetAll() }

                // Push straight to the core when a game is live, the same way the per-tab reset
                // does. Without this the UI shows defaults while the running VM keeps the old
                // values until the next boot.
                if (MainActivityRuntime.nativeReady.value &&
                    MainActivityRuntime.eState.value != com.ps3k.EmuState.STOPPED) {
                    runCatching { defaults.applyTo() }
                }

                confirming = false
            },
            onDismiss = { confirming = false },
        )
    }
}


/** Export / import everything a reinstall would destroy: save states, memory cards, artwork,
 *  per-game settings, controller profiles, patches and every preference. ROMs and BIOS are left
 *  out — those live outside the app and survive on their own. See [com.ps3k.BackupManager]. */
@Composable
private fun BackupRestoreRows() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    // Both directions run on IO: a full data root is tens to hundreds of MB and would jank (or ANR)
    // on the main thread. `busy` blocks a second tap while one is in flight.
    val importer = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        status = I18n.get("app.backup.working")
        scope.launch(Dispatchers.IO) {
            val r = runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    com.ps3k.BackupManager.restore(context, it)
                } ?: com.ps3k.BackupManager.BackupResult(false, "could not open file")
            }.getOrElse { com.ps3k.BackupManager.BackupResult(false, it.message ?: "failed") }
            withContext(Dispatchers.Main) {
                busy = false
                status = if (r.ok) I18n.get("app.backup.imported").replace("%s", r.detail)
                         else I18n.get("app.backup.failed").replace("%s", r.detail)
                Toast.makeText(context, status, Toast.LENGTH_LONG).show()
                // Preferences are read once at startup, so this process would keep serving the old
                // values and then overwrite the restored XML on its next write. Restart to adopt.
                if (r.ok) MainActivityRuntime.restartApp(context)
            }
        }
    }

    val doExport = {
        if (!busy) {
            busy = true
            status = I18n.get("app.backup.working")
            scope.launch(Dispatchers.IO) {
                val r = com.ps3k.BackupManager.exportToDownloads(context)
                withContext(Dispatchers.Main) {
                    busy = false
                    status = if (r.ok) "Профиль сохранён: ${r.detail}" else I18n.get("app.backup.failed").replace("%s", r.detail)
                    Toast.makeText(context, status, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    val doImport = {
        if (!busy) importer.launch(arrayOf("application/zip", "application/octet-stream"))
    }

    BackupActionRow("💾", "app.backup.export", "app.backup.export.desc", status, busy, doExport)
    BackupActionRow("📥", "app.backup.import", "app.backup.import.desc", "", busy, doImport)

    // Save-data import. Sits here rather than in a library screen because it is the same act as
    // Restore -- bringing files the app cannot otherwise receive into its own data folder.
    //
    // It exists because of a platform rule: Android 11 stopped third-party file managers from
    // writing into Android/data, so dropping a downloaded roster into savedata/ now fails with
    // EACCES no matter which file manager is used. We are the only process that can still write
    // there. Reported against All Pro Football 2K8.
    //
    // Two rows because the two pickers are different intents and a user has whichever they have:
    // an archive straight from a download, or an already-unzipped folder.
    val onImported = { r: com.ps3k.SaveDataImporter.Outcome ->
        busy = false
        val names = r.saves.joinToString(", ") { s -> s.title?.takeIf { it.isNotBlank() } ?: s.dirName }
        status = when {
            // Copy-protected saves import perfectly and then crash the game, because we hand
            // it ciphertext where its save structure should be. Say so at import, since after
            // this point the only symptom is a segfault in recompiled code.
            r.ok && r.merged.isNotEmpty() -> {
                val m = r.merged.first()
                I18n.get("app.savedata.merged")
                    .replace("%1", m.second.joinToString(", "))
                    .replace("%2", m.first)
            }
            r.ok && r.encrypted.isNotEmpty() ->
                I18n.get("app.savedata.encrypted").replace("%s", r.encrypted.joinToString(", "))
            r.ok && r.saves.any { it.replaced } -> I18n.get("app.savedata.replaced").replace("%s", names)
            r.ok -> I18n.get("app.savedata.done").replace("%s", names)
            // A cancelled picker reports no error; saying "failed" at someone who backed out
            // themselves is noise.
            r.error == null -> ""
            else -> I18n.get("app.savedata.failed").replace("%s", r.error)
        }
        if (status.isNotEmpty()) Toast.makeText(context, status, Toast.LENGTH_LONG).show()
    }
    val saveArchivePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        status = I18n.get("app.savedata.working")
        scope.launch(Dispatchers.IO) {
            val r = com.ps3k.SaveDataImporter.importArchive(context, uri)
            withContext(Dispatchers.Main) { onImported(r) }
        }
    }
    val saveFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        status = I18n.get("app.savedata.working")
        scope.launch(Dispatchers.IO) {
            val r = com.ps3k.SaveDataImporter.importFolder(context, uri)
            withContext(Dispatchers.Main) { onImported(r) }
        }
    }
    val doSaveImport = {
        if (!busy) saveArchivePicker.launch(arrayOf("application/zip", "application/octet-stream"))
    }
    val doSaveFolderImport = { if (!busy) saveFolderPicker.launch(null) }

    BackupActionRow("🎮", "app.savedata.import", "app.savedata.import.desc", "", busy, doSaveImport)
    BackupActionRow(
        "📂", "app.savedata.importFolder", "app.savedata.importFolder.desc", "", busy,
        doSaveFolderImport,
    )
    // Under both imports because it is the usual reason one fails: a save copied off a console is
    // still encrypted with that console's keys, and a game handed one can crash rather than refuse.
    Text(
        str("app.savedata.apolloNote"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp),
    )

    // Deleting saves. The app is the ONLY thing that can: Android 11 blocks file managers from
    // Android/data, and adb can remove the files but not the directory (rmdir returns EPERM, and
    // run-as is refused for a release build). A save folder left without a PARAM.SFO hung Sonic
    // '06 in cellSaveDataFixedLoad with no error on screen, and there was no way to clear it from
    // inside the app -- short of a reinstall, which takes everything else with it.
    //
    // Damaged saves are listed rather than hidden. They are the ones worth removing.
    var saveList by remember { mutableStateOf(emptyList<com.ps3k.SaveDataManager.Entry>()) }
    var savesShown by remember { mutableStateOf(false) }

    val refreshSaves = {
        scope.launch(Dispatchers.IO) {
            val items = com.ps3k.SaveDataManager.list()
            withContext(Dispatchers.Main) { saveList = items }
        }
        Unit
    }

    BackupActionRow("💾", "app.savedata.manage", "app.savedata.manage.desc", "", busy) {
        savesShown = !savesShown
        if (savesShown) refreshSaves()
    }

    if (savesShown) {
        if (saveList.isEmpty()) {
            Text(
                str("app.savedata.manage.empty"),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 48.dp, top = 4.dp, bottom = 8.dp),
            )
        } else {
            saveList.forEach { entry ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 48.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (entry.malformed) str("app.savedata.manage.malformed")
                            else "${entry.dirName} · ${com.ps3k.SaveDataManager.formatSize(entry.bytes)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = {
                        com.ps3k.ui.common.GlobalConfirm.ask(
                            title = I18n.get("app.savedata.manage.remove.title"),
                            message = I18n.get("app.savedata.manage.remove.body")
                                .replace("%s", entry.label),
                            confirmLabel = I18n.get("packages.licence.remove"),
                            destructive = true,
                        ) {
                            scope.launch(Dispatchers.IO) {
                                val ok = com.ps3k.SaveDataManager.delete(entry)
                                val items = com.ps3k.SaveDataManager.list()
                                withContext(Dispatchers.Main) {
                                    saveList = items
                                    Toast.makeText(
                                        context,
                                        I18n.get(
                                            if (ok) "app.savedata.manage.removed"
                                            else "app.savedata.manage.remove.failed"
                                        ),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    }) { Text(str("packages.licence.remove")) }
                }
            }
        }
    }

    // Factory reset. Sits with Backup/Restore because Export is the thing to do first — the
    // prompt says so. Routed through GlobalConfirm rather than a local overlay: this row is
    // inside a scrolling tab, so a scrim drawn here would clip to the row's bounds.
    val doReset = {
        if (!busy) {
            com.ps3k.ui.common.GlobalConfirm.ask(
                title = I18n.get("app.reset.title"),
                message = I18n.get("app.reset.message"),
                confirmLabel = I18n.get("app.reset.confirm"),
                destructive = true,
            ) { MainActivityRuntime.resetAppToDefaults(context) }
        }
    }
    BackupActionRow("♻️", "app.reset", "app.reset.desc", "", busy, doReset)
}

@Composable
private fun BackupActionRow(
    emoji: String,
    labelKey: String,
    descKey: String,
    status: String,
    busy: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth()
            .controllerFocusable(labelKey, RoundedCornerShape(20.dp), onConfirm = onClick),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.46f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(46.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    com.ps3k.ui.common.GlyphIcon(emoji, tint = MaterialTheme.colorScheme.onPrimaryContainer, size = 22.dp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(str(labelKey), style = MaterialTheme.typography.titleMedium)
                Text(
                    status.ifEmpty { str(descKey) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Delete shader/pipeline caches (assetCopyRoot/cache) + the OS cache dir (Coil image
 *  cache, temp files). Returns a human-readable summary for the row + a toast. */
private fun clearAppCaches(context: android.content.Context): String {
    var removed = 0
    var bytes = 0L
    fun wipe(dir: File?) {
        val entries = dir?.listFiles() ?: return
        for (f in entries) {
            val size = if (f.isFile) f.length() else 0L
            val ok = if (f.isDirectory) f.deleteRecursively() else runCatching { f.delete() }.getOrDefault(false)
            if (ok) { removed++; bytes += size }
        }
    }
    // Compiled shader / pipeline caches live under the app-private asset-copy root.
    wipe(File(MainActivityRuntime.assetCopyRoot(context), "cache"))
    // Coil cover-art cache + any transient files in the OS-managed cache dir.
    wipe(context.cacheDir)
    val summary = if (removed > 0) {
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 0.1) I18n.get("app.clearCache.done").replace("%s", String.format("%.1f MB", mb))
        else I18n.get("app.clearCache.doneSmall")
    } else {
        I18n.get("app.clearCache.empty")
    }
    Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
    return summary
}


/** Two-line row with a trailing control; shared by the small app-level actions below. */
@Composable
private fun InfoRow(titleKey: String, descKey: String, status: String, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().controllerFocusable("app.$titleKey", RoundedCornerShape(20.dp), onConfirm = onClick),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.46f)),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(str(titleKey), style = MaterialTheme.typography.titleMedium)
                Text(
                    status.ifEmpty { str(descKey) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            trailing()
        }
    }
}

/** Verbose app log: useful for a bug report, off by default because it grows the log fast. */
@Composable
private fun VerboseLogsRow() {
    var on by remember { mutableStateOf(MainActivityRuntime.prefs.getBoolean("verboseLogs", true)) }
    val toggle = {
        on = !on
        MainActivityRuntime.prefs.edit().putBoolean("verboseLogs", on).apply()
        com.ps3k.log.Ps3kLog.setVerbose(on)
    }
    InfoRow("app.verboseLogs", "app.verboseLogs.desc", "", toggle) {
        androidx.compose.material3.Switch(checked = on, onCheckedChange = { toggle() })
    }
}

/** Re-runs the first-launch tuning for this phone. Overwrites the global PS3 core settings it touches. */
@Composable
private fun AutoConfigRow() {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    val doneFmt = str("app.autoConfig.done")
    InfoRow("app.autoConfig", "app.autoConfig.desc", status, {
        val p = com.ps3k.AutoConfig.reapply(context)
        status = doneFmt.replace("%s", p.tier)
    })
}
