package com.ps3k.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.ps3k.ui.bios.BiosManagerScreen
import com.ps3k.ui.controls.ControllerManagerScreen
import com.ps3k.ui.about.AboutScreen
import com.ps3k.ui.about.LicensesScreen
import com.ps3k.ui.home.HomeScreen
import com.ps3k.ui.saves.SaveManagerScreen
import com.ps3k.ui.settingshub.SettingsScreen

@Composable
fun AppNavigation() {
    val route = UiNavigator.route.value

    // Enabled only off the library so the system's predictive back animation works there.
    BackHandler(enabled = route != AppRoute.Home) { UiNavigator.back() }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AnimatedContent(
            targetState = route,
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            transitionSpec = {
                val enter = fadeIn(
                    animationSpec = tween(
                        durationMillis = 260,
                        delayMillis = 70,
                        easing = EaseOut,
                    ),
                ) + scaleIn(
                    initialScale = 0.96f,
                    animationSpec = tween(
                        durationMillis = 260,
                        delayMillis = 70,
                        easing = EaseOut,
                    ),
                )
                val isReturning = targetState is AppRoute.Home ||
                    ((initialState is AppRoute.About) &&
                        targetState is AppRoute.Settings) ||
                    (initialState is AppRoute.Licenses && targetState is AppRoute.About)
                val exit = if (isReturning) {
                    fadeOut(
                        animationSpec = tween(
                            durationMillis = 110,
                            easing = EaseIn,
                        ),
                    ) + scaleOut(
                        targetScale = 1.0f,
                        animationSpec = tween(
                            durationMillis = 110,
                            easing = EaseIn,
                        ),
                    )
                } else {
                    ExitTransition.None
                }
                (enter togetherWith exit).using(SizeTransform(clip = false))
            },
            label = "app-route",
        ) { destination ->
            when (destination) {
                AppRoute.Home -> HomeScreen(
                    onOpenMenu = { UiNavigator.navigate(AppRoute.Settings()) },
                    onOpenGameSettings = { UiNavigator.navigate(AppRoute.Settings(game = it)) },
                )
                is AppRoute.Settings -> SettingsScreen(
                    initialCategory = destination.category,
                    game = destination.game,
                    // Not UiNavigator::home: the arrow and the system back gesture must land in
                    // the same place, and that place is wherever this screen was opened from.
                    onBack = { UiNavigator.navigate(destination.returnTo ?: AppRoute.Home) },
                    onOpenAbout = { UiNavigator.navigate(AppRoute.About) },
                )
                AppRoute.Extensions -> com.ps3k.extensions.ExtensionsScreen(onBack = { UiNavigator.navigate(AppRoute.Settings()) })
                is AppRoute.ExtensionScreen -> com.ps3k.extensions.ExtensionHostScreen(destination.id, onBack = UiNavigator::home)
                AppRoute.BiosManager -> BiosManagerScreen(onBack = UiNavigator::home)
                AppRoute.PackageInstaller ->
                    com.ps3k.ui.packages.PackageInstallerScreen(onBack = UiNavigator::home)
                // The drawer route is the global one: it is opened from the library, where no
                // title is selected, so an edit here is meant for every game. The in-game menu
                // opens the same screen in the running title's scope (see WindowImpl).
                AppRoute.CoreSettings ->
                    com.ps3k.ui.settings.CoreSettingsScreen(
                        onBack = UiNavigator::home,
                        scope = com.ps3k.config.SettingsScope.Global,
                        serial = null,
                    )
                is AppRoute.SaveManager -> SaveManagerScreen(onBack = UiNavigator::home, game = destination.game)
                AppRoute.ControllerManager -> ControllerManagerScreen(onBack = UiNavigator::home)
                // Back goes to the library, like every other drawer destination (Memory Cards,
                // Controls, Patches...). It used to return to the Settings tab, which was already
                // odd and became simply wrong once About moved out of the settings tab strip and
                // into the drawer — you were sent to a screen you had not come from.
                AppRoute.About -> AboutScreen(
                    onBack = UiNavigator::home,
                    onOpenLicenses = { UiNavigator.navigate(AppRoute.Licenses) },
                )
                is AppRoute.Trophies -> com.ps3k.ui.trophies.TrophiesScreen(
                    game = destination.game,
                    onBack = { UiNavigator.back() },
                    onOpenGame = { UiNavigator.navigate(AppRoute.Trophies(it)) },
                )
                AppRoute.Licenses -> LicensesScreen(onBack = { UiNavigator.navigate(AppRoute.About) })
            }
        }
    }
}
