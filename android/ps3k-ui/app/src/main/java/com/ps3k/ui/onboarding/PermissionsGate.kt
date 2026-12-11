package com.ps3k.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.ps3k.i18n.str
import com.ps3k.ui.common.Ico
import com.ps3k.ui.common.Ps3kIcon
import com.ps3k.ui.theme.Ps3kPalette

/** What the app needs from the system so folders in Download, extension downloads and background work behave. */
private object Needs {
    fun files(c: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    fun notifications(c: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun battery(c: Context) =
        (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(c.packageName)
}

/** Postponed for this process only: the gate comes back on the next launch until all three are granted. */
private var postponed = false

/**
 * Full-screen request for the three permissions PS3K needs: all-files access (folders in Download),
 * notifications (download progress) and "no battery restrictions" (downloads in the background).
 * It disappears by itself once everything is granted.
 */
@Composable
fun PermissionsGate() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var hidden by remember { mutableStateOf(postponed) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { tick++ }

    @Suppress("UNUSED_EXPRESSION") tick
    val files = Needs.files(context)
    val notif = Needs.notifications(context)
    val battery = Needs.battery(context)
    if (hidden || (files && notif && battery)) return

    val pkg = Uri.parse("package:${context.packageName}")
    fun openSettings(primary: Intent, fallback: Intent) {
        runCatching { settingsLauncher.launch(primary) }.onFailure { runCatching { settingsLauncher.launch(fallback) } }
    }

    Box(
        Modifier.fillMaxSize().background(Ps3kPalette.Black.copy(alpha = 0.94f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(str("perm.title"), style = MaterialTheme.typography.headlineSmall, color = Ps3kPalette.Neon)
            Text(str("perm.subtitle"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PermRow(Ico.Folder, "perm.files", files) {
                openSettings(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                )
            }
            PermRow(Ico.Bolt, "perm.notifications", notif) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            PermRow(Ico.Download, "perm.battery", battery) {
                openSettings(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg),
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = { postponed = true; hidden = true }) { Text(str("perm.later")) }
            }
        }
    }
}

@Composable
private fun PermRow(icon: Ico, key: String, granted: Boolean, onGrant: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, if (granted) Ps3kPalette.Ready else MaterialTheme.colorScheme.outline),
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Ps3kIcon(icon, tint = if (granted) Ps3kPalette.Ready else Ps3kPalette.Neon, size = 28.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(str("$key.title"), style = MaterialTheme.typography.titleMedium)
                Text(str("$key.desc"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            if (granted) Ps3kIcon(Ico.Check, tint = Ps3kPalette.Ready, size = 26.dp)
            else Button(
                onClick = onGrant,
                colors = ButtonDefaults.buttonColors(containerColor = Ps3kPalette.Neon, contentColor = Ps3kPalette.Black),
            ) { Text(str("perm.allow")) }
        }
    }
}
