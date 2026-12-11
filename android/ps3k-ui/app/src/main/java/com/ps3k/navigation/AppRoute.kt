package com.ps3k.navigation

import androidx.compose.runtime.mutableStateOf
import com.ps3k.GameInfo

sealed interface AppRoute {
    data object Home : AppRoute
    data class Settings(
        val category: SettingsCategory = SettingsCategory.General,
        val game: GameInfo? = null,
        /** Where back should land. Null means the library, which is right for the long press
         *  that opens a game's settings from there. A screen that opens settings itself sets
         *  this so backing out returns to it instead of dumping the user at the library. */
        val returnTo: AppRoute? = null,
    ) : AppRoute
    // Carries an optional game so the per-game BIOS picker can key on it directly
    // (from the library long-press) without the game being loaded; null = global,
    // opened from the drawer (falls back to the currently loaded game if any).
    // No per-game firmware exists on PS3 -- one PS3UPDAT.PUP is installed for the whole
    // emulator -- so this route carries nothing. It used to take a GameInfo that
    // BiosManagerScreen accepted and ignored.
    data object BiosManager : AppRoute
    data object PackageInstaller : AppRoute
    // Installed extensions (zip) and the screen of one of them.
    data object Extensions : AppRoute
    data class ExtensionScreen(val id: String) : AppRoute
    data object CoreSettings : AppRoute
    // A game when opened from its long-press in the library: the list is that game's slots and
    // loading one boots straight into it. Null from the drawer, where it lists every game's.
    data class SaveManager(val game: GameInfo? = null) : AppRoute
    data object ControllerManager : AppRoute
    // PS3 trophies and play time, read from the emulator's own dev_hdd0 trophy folders.
    // Without a game it is the profile and the list of games; with one it is that game's trophies.
    data class Trophies(val game: GameInfo? = null) : AppRoute
    data object About : AppRoute
    // About > Open-source licenses. Back returns to About.
    data object Licenses : AppRoute
}

enum class SettingsCategory {
    General,
    Info,
    Performance,
    Graphics,
    Audio,
    Controls,
    Hotkeys,
    OnScreen,
    Skins,
    Advanced,
    Patches,
    About,
}

object UiNavigator {
    val route = mutableStateOf<AppRoute>(AppRoute.Home)

    fun navigate(destination: AppRoute) {
        val changed = route.value != destination
        route.value = destination
        // "Entering a settings menu / sub-screen" blip — but not for just returning Home.
        if (changed && destination != AppRoute.Home) {
            com.ps3k.MenuSfx.play(com.ps3k.MenuSfx.Event.SUBMENU)
        }
    }

    fun home() = navigate(AppRoute.Home)

    fun back(): Boolean {
        when (route.value) {
            AppRoute.About -> {
                route.value = AppRoute.Settings(SettingsCategory.General)
                return true
            }
            AppRoute.Licenses -> {
                route.value = AppRoute.About
                return true
            }
            // A settings screen opened from another screen goes back to that screen. Reached
            // by long-pressing a game in the library there is no origin to record, returnTo is
            // null, and the library is the right destination.
            is AppRoute.Settings -> {
                route.value = (route.value as AppRoute.Settings).returnTo ?: AppRoute.Home
                return true
            }
            is AppRoute.Trophies -> {
                route.value = if ((route.value as AppRoute.Trophies).game != null) AppRoute.Trophies() else AppRoute.Home
                return true
            }
            AppRoute.Home -> Unit
            else -> {
                route.value = AppRoute.Home
                return true
            }
        }
        return false
    }
}
