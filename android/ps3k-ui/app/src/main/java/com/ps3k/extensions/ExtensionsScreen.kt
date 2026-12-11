// SPDX-License-Identifier: GPL-3.0+
package com.ps3k.extensions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ps3k.i18n.str

/** Settings > Extensions: install a zip, see what is installed, remove. */
@Composable
fun ExtensionsScreen(onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val context = androidx.compose.ui.platform.LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<android.net.Uri?>(null) }
    var removing by remember { mutableStateOf<ExtensionManager.Entry?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> picked = uri }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("←") }
                Spacer(Modifier.width(8.dp))
                Text(str("ext.title"), style = MaterialTheme.typography.headlineSmall)
            }
            Text(str("ext.desc"), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) {
                Text(str("ext.install"))
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            if (ExtensionManager.entries.isEmpty()) {
                Text(str("ext.none"), style = MaterialTheme.typography.bodyMedium)
            }
            ExtensionManager.entries.toList().forEach { e ->
                Surface(
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${e.manifest.name} ${e.manifest.version}", style = MaterialTheme.typography.titleMedium)
                            Text(
                                e.error ?: str("ext.loaded"),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (e.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (e.manifest.id in ExtensionManager.pendingRestart) {
                                Text(str("ext.restart"), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        TextButton(onClick = { removing = e }) { Text(str("ext.remove")) }
                    }
                }
            }
        }
    }

    picked?.let { uri ->
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text(str("ext.warn.title")) },
            text = { Text(str("ext.warn.text")) },
            confirmButton = {
                TextButton(onClick = {
                    picked = null
                    message = ExtensionManager.install(context, uri) ?: str2("ext.installed")
                }) { Text(str("ext.warn.ok")) }
            },
            dismissButton = { TextButton(onClick = { picked = null }) { Text(str("ext.cancel")) } },
        )
    }
    removing?.let { e ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(e.manifest.name) },
            text = { Text(str("ext.remove.text")) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    val restart = ExtensionManager.remove(e.manifest.id, withData = false)
                    message = if (restart) str2("ext.removed.restart") else str2("ext.removed")
                }) { Text(str("ext.remove")) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(str("ext.cancel")) } },
        )
    }
}

private fun str2(key: String): String = com.ps3k.i18n.I18n.get(key)

/** Hosts an extension's own screen. */
@Composable
fun ExtensionHostScreen(id: String, onBack: () -> Unit) {
    val entry = ExtensionManager.entries.firstOrNull { it.manifest.id == id }
    val ext = entry?.ext
    if (ext == null) {
        onBack()
        return
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        ext.Screen(onBack)
    }
}
