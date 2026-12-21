package io.github.explorew.firetvhome.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import io.github.explorew.firetvhome.core.BrowsePosition

enum class Screen { HOME, DISCOVERY, SEARCH, SETTINGS, PHONE_LOGIN, MANUAL_LOGIN, PUSH_SETUP, TMDB }

@Composable
fun AppRoot(vm: HomeViewModel, homeSignal: Int, position: BrowsePosition? = null) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = remember(vm) { ViewModelHomeActions(vm, context) }
    val searchVm: SearchViewModel = viewModel()
    var returnToDiscovery by remember(homeSignal) { mutableStateOf(false) }
    var restore by remember(homeSignal) { mutableStateOf(position.takeIf { homeSignal == 0 }) }
    val start = if (restore != null && restore?.row == null) Screen.DISCOVERY else Screen.HOME
    DetailHost(vm, state, actions, homeSignal) {
        AppPages(homeSignal, start) { current, go ->
            val navigate: (Screen) -> Unit = { target ->
                restore = null
                go(target)
            }
            if (current == Screen.HOME && !LocalDetails.current.visible) {
                DisposableEffect(vm) {
                    vm.homeVisible(true)
                    onDispose { vm.homeVisible(false) }
                }
            }
            when (current) {
                Screen.HOME -> HomeScreen(
                    state = state,
                    actions = actions,
                    onOpenSettings = {
                        returnToDiscovery = false
                        navigate(Screen.SETTINGS)
                    },
                    onOpenSearch = {
                        returnToDiscovery = false
                        navigate(Screen.SEARCH)
                    },
                    onOpenDiscovery = { navigate(Screen.DISCOVERY) },
                    restoreDiscovery = returnToDiscovery,
                    restore = restore,
                    onPhoneLogin = { navigate(Screen.PHONE_LOGIN) },
                    onManualLogin = { navigate(Screen.MANUAL_LOGIN) },
                )
                Screen.DISCOVERY -> DiscoveryRoute(vm, state, actions, restore) {
                    returnToDiscovery = true
                    navigate(Screen.HOME)
                }
                Screen.SEARCH -> SearchRoute(
                    vm = searchVm,
                    home = actions,
                    onBack = { navigate(Screen.HOME) },
                )
                Screen.SETTINGS -> SettingsRoute(
                    state = state,
                    vm = vm,
                    onBack = { navigate(Screen.HOME) },
                    onPhoneLogin = { navigate(Screen.PHONE_LOGIN) },
                    onManualLogin = { navigate(Screen.MANUAL_LOGIN) },
                    onOpenPush = { navigate(Screen.PUSH_SETUP) },
                    onOpenTmdb = { navigate(Screen.TMDB) },
                )
                Screen.PUSH_SETUP -> PushSetupRoute(
                    state = state,
                    vm = vm,
                    onBack = { navigate(Screen.SETTINGS) },
                )
                Screen.TMDB -> TmdbRoute(onBack = { navigate(Screen.SETTINGS) })
                Screen.PHONE_LOGIN -> PhoneLoginScreen(
                    loginCount = state.loginCount,
                    onSubmit = vm::loginBlocking,
                    onDone = { navigate(Screen.HOME) },
                    onBack = { navigate(if (state.loggedIn) Screen.SETTINGS else Screen.HOME) },
                )
                Screen.MANUAL_LOGIN -> ManualLoginScreen(
                    onSubmit = { server, user, password -> vm.login(server, user, password) },
                    onDone = { navigate(Screen.HOME) },
                    onBack = { navigate(if (state.loggedIn) Screen.SETTINGS else Screen.HOME) },
                )
            }
        }
    }
}

@Composable
internal fun AppPages(homeSignal: Int, initial: Screen = Screen.HOME, content: @Composable (Screen, (Screen) -> Unit) -> Unit) {
    // Reset navigation on Home in the same composition, before drawing a stale page.
    var screen by rememberSaveable(homeSignal) { mutableStateOf(if (homeSignal == 0) initial else Screen.HOME) }

    // No background here: every screen paints its own, so this would be one more full-screen
    // fill per frame for nothing.
    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = screen to homeSignal,
            contentKey = { it.first },
            transitionSpec = {
                if (initialState.second != targetState.second) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    fadeIn(tween(Motion.PAGE_IN_MS, delayMillis = Motion.PAGE_OUT_MS)) togetherWith
                        fadeOut(tween(Motion.PAGE_OUT_MS))
                }
            },
            label = "screen",
        ) { (current, _) ->
            content(current) { screen = it }
        }
    }
}
