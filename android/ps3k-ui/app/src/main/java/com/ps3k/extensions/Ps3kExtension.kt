// SPDX-License-Identifier: GPL-3.0+
package com.ps3k.extensions

import android.content.Context
import androidx.compose.runtime.Composable
import java.io.File

/**
 * What an installed extension looks like to the app (API version [ExtensionManager.API_VERSION]).
 *
 * An extension is a zip with `manifest.json` and a dex file whose `entry` class implements this
 * interface and has a public no-argument constructor. It is code the user chose to install; the
 * app runs it with its own permissions, so only install archives you trust.
 */
interface Ps3kExtension {
    /** Called once, right after the class is created. Keep it fast; no UI work here. */
    fun onLoad(host: ExtensionHost) {}

    /** True when the extension has a screen (a rail item opens it). */
    fun hasScreen(): Boolean = true

    /** The extension's screen. [onBack] returns to the library. */
    @Composable
    fun Screen(onBack: () -> Unit)

    /** A game was uninstalled from the library. [serial] is its title id, e.g. BLUS30443. */
    fun onGameDeleted(serial: String) {}

    /** The user pressed "Pause" in the extension's progress notification. */
    fun onPauseRequested() {}
}

/** What the app gives an extension. */
interface ExtensionHost {
    /** Application context. */
    val context: Context

    /** Persistent folder for the extension's own data; survives updates and re-installs. */
    val dataDir: File

    /** Where the extension was unpacked (read-only by convention). */
    val packageDir: File

    /** The `config` object of the manifest, flattened to strings. */
    val config: Map<String, String>

    /** Shows or updates the progress notification (starts the foreground service if needed). */
    fun showProgress(text: String, percent: Int = -1, pausable: Boolean = false)

    /** Stops the foreground service; leaves a "finished" notification if [doneText] is not null. */
    fun finishProgress(doneText: String?)

    /** A separate finished-style notification; [key] keeps several of them apart. */
    fun notifyDone(text: String, key: Int = 0)
}
