package com.ps3k

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateOf

/**
 * Menu sounds are gone from PS3K. This is the no-op left so the remaining call sites compile
 * until the new interface replaces them; it plays nothing and is deleted with the old screens.
 */
object MenuSfx {
    enum class Event { NAV, SELECT, BACK, TOGGLE_ON, TOGGLE_OFF, POPUP_OPEN, POPUP_CLOSE, RESET, WAKE, SLEEP, SUBMENU, SLIDER, MENU_OPEN }

    val enabled = mutableStateOf(false)
    val volumePercent = mutableStateOf(0)
    val packName = mutableStateOf<String?>(null)

    fun play(event: Event) {}
    fun lastPlayedAt(): Long = 0L
    fun load(context: Context) {}
    fun set(context: Context, value: Boolean) {}
    fun setVolume(percent: Int) {}
    fun importFromTree(context: Context, treeUri: Uri): Int = 0
    fun clear(context: Context) {}
}
