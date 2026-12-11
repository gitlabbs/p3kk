// SPDX-License-Identifier: GPL-3.0+
package com.ps3k.i18n

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * UI strings. PS3K ships Russian only: the text is in code ([RU], Ru.kt), with no JSON asset, no
 * English fallback and no language picker. A key that is missing shows as the raw key.
 */
data class AppLanguage(
    val code: String,
    val englishName: String,
    val nativeName: String,
    val rtl: Boolean = false,
)

object I18n {
    const val SYSTEM_CODE = "system"
    private const val CODE = "ru"

    val languages: List<AppLanguage> = listOf(AppLanguage(CODE, "Russian", "Русский"))

    /** Always Russian. Kept as Compose state so [str] call sites stay subscribed as before. */
    var current by mutableStateOf(CODE)
        private set

    /** Always Russian. */
    var selected by mutableStateOf(CODE)
        private set

    /** Call once at startup. Nothing to load: the strings are compiled in. Kept for the caller. */
    fun init(context: Context) = Unit

    /** Kept for the callers that existed before; there is nothing to switch. */
    fun refreshSystemLanguage(context: Context) = Unit

    /** A key's string, or null when there is no such key. */
    fun find(key: String): String? = RU[key]

    /** Look up a key; the key itself when it has no text. */
    fun get(key: String): String = RU[key]?.takeIf { it.isNotEmpty() } ?: key

    val isRtl: Boolean get() = languages.firstOrNull { it.code == current }?.rtl == true
}

/**
 * Composable string lookup: `Text(str("tab.audio"))`.
 *
 * Reading [I18n.current] (a snapshot State) subscribes THIS composition to language changes, so
 * [I18n.setLanguage] live-recomposes every str() call site — no CompositionLocal/provider wiring
 * anywhere. Non-composable call sites (Toasts, dialogs built outside composition) use
 * [I18n.get] directly instead.
 */
@Composable
fun str(key: String): String {
    I18n.current // subscribe: any language switch recomposes this call site
    return I18n.get(key)
}

