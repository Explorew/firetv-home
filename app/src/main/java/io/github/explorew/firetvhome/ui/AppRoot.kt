package io.github.explorew.firetvhome.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.SearchViewModel

enum class Screen { HOME, SEARCH, SETTINGS, PHONE_LOGIN, MANUAL_LOGIN, PUSH_SETUP, TMDB }

@Composable
fun AppRoot(vm: HomeViewModel, homeSignal: Int) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = remember(vm) { ViewModelHomeActions(vm, context) }
    val searchVm: SearchViewModel = viewModel()
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }

    // Pressing Home (or launching the app again) always lands on the home screen.
    LaunchedEffect(homeSignal) { if (homeSignal > 0) screen = Screen.HOME }

    // No background here: every screen paints its own, so this would be one more full-screen
    // fill per frame for nothing.
    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = screen,
            // Fade-through: the old screen is gone before the new one appears.
            transitionSpec = {
                fadeIn(tween(Motion.PAGE_IN_MS, delayMillis = Motion.PAGE_OUT_MS)) togetherWith
                    fadeOut(tween(Motion.PAGE_OUT_MS))
            },
            label = "screen",
        ) { current ->
            when (current) {
                Screen.HOME -> HomeScreen(
                    state = state,
                    actions = actions,
                    onOpenSettings = { screen = Screen.SETTINGS },
                    onOpenSearch = { screen = Screen.SEARCH },
                    onPhoneLogin = { screen = Screen.PHONE_LOGIN },
                    onManualLogin = { screen = Screen.MANUAL_LOGIN },
                )
                Screen.SEARCH -> SearchRoute(
                    vm = searchVm,
                    home = actions,
                    onBack = { screen = Screen.HOME },
                )
                Screen.SETTINGS -> SettingsRoute(
                    state = state,
                    vm = vm,
                    onBack = { screen = Screen.HOME },
                    onPhoneLogin = { screen = Screen.PHONE_LOGIN },
                    onManualLogin = { screen = Screen.MANUAL_LOGIN },
                    onOpenPush = { screen = Screen.PUSH_SETUP },
                    onOpenTmdb = { screen = Screen.TMDB },
                )
                Screen.PUSH_SETUP -> PushSetupRoute(
                    state = state,
                    vm = vm,
                    onBack = { screen = Screen.SETTINGS },
                )
                Screen.TMDB -> TmdbRoute(onBack = { screen = Screen.SETTINGS })
                Screen.PHONE_LOGIN -> PhoneLoginScreen(
                    loginCount = state.loginCount,
                    onSubmit = vm::loginBlocking,
                    onDone = { screen = Screen.HOME },
                    onBack = { screen = if (state.loggedIn) Screen.SETTINGS else Screen.HOME },
                )
                Screen.MANUAL_LOGIN -> ManualLoginScreen(
                    onSubmit = { server, user, password -> vm.login(server, user, password) },
                    onDone = { screen = Screen.HOME },
                    onBack = { screen = if (state.loggedIn) Screen.SETTINGS else Screen.HOME },
                )
            }
        }
    }
}
