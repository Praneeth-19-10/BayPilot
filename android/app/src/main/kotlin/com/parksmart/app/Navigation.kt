package com.parksmart.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import com.parksmart.app.ui.theme.LocalBayPilotSharedTransitionScope
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.bayPilotRouteTransition
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import com.parksmart.app.ui.theme.LocalBayPilotAnimatedVisibilityScope
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.UserAccountRole
import com.parksmart.app.data.model.resolvedRole
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.components.ParkSmartBottomBar
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import com.parksmart.app.ui.screens.ActiveSessionScreen
import com.parksmart.app.ui.screens.AdminRestrictedScreen
import com.parksmart.app.ui.screens.AuthScreen
import com.parksmart.app.ui.screens.BookingsScreen
import com.parksmart.app.ui.screens.CheckoutSummaryScreen
import com.parksmart.app.ui.screens.EntranceSimulationScreen
import com.parksmart.app.ui.screens.HomeScreen
import com.parksmart.app.ui.screens.MallDetailScreen
import com.parksmart.app.ui.screens.NotificationScreen
import com.parksmart.app.ui.screens.ParkingLayoutScreen
import com.parksmart.app.ui.screens.PaymentHistoryScreen
import com.parksmart.app.ui.screens.ProfileScreen
import com.parksmart.app.ui.screens.SettingsScreen
import com.parksmart.app.ui.screens.SplashScreen
import com.parksmart.app.ui.screens.VehicleManagementScreen
import com.parksmart.app.ui.theme.MainBackground

internal fun currentCustomerTab(key: NavKey?): String = when (key) {
    is BookingsKey -> "bookings"
    is ProfileKey -> "profile"
    else -> "home"
}

/**
 * Switches between top-level customer tabs without stacking duplicate Bookings/Profile/Home entries.
 * HomeKey stays anchored at index 0 whenever an authenticated root exists so Home state and
 * Back-button exit behavior stay predictable across arbitrary tab switches.
 */
internal fun navigateToCustomerTab(backStack: MutableList<NavKey>, tab: String) {
    val targetKey: NavKey = when (tab) {
        "home" -> HomeKey
        "bookings" -> BookingsKey
        "profile" -> ProfileKey
        else -> return
    }
    if (backStack.lastOrNull() == targetKey) return

    if (targetKey == HomeKey) {
        val homeIndex = backStack.indexOf(HomeKey)
        if (homeIndex >= 0) {
            while (backStack.size > homeIndex + 1) {
                backStack.removeAt(backStack.lastIndex)
            }
        } else {
            backStack.clear()
            backStack.add(HomeKey)
        }
        return
    }

    val homeIndex = backStack.indexOf(HomeKey)
    if (homeIndex >= 0) {
        while (backStack.size > homeIndex + 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    } else {
        backStack.clear()
        backStack.add(HomeKey)
    }
    backStack.add(targetKey)
}

internal fun pushSingleTop(backStack: MutableList<NavKey>, key: NavKey) {
    if (backStack.lastOrNull() != key) {
        backStack.add(key)
    }
}

/**
 * Resolves the post-authentication destination strictly from the server-provided account role.
 * Unrecognized or missing roles fail closed back to [AuthKey].
 */
internal fun resolvePostAuthDestination(user: UserResponseDto?): NavKey {
    return when (user.resolvedRole()) {
        UserAccountRole.ADMIN -> AdminRestrictedKey
        UserAccountRole.CUSTOMER -> HomeKey
        UserAccountRole.UNKNOWN -> AuthKey
    }
}

/**
 * Replaces the navigation stack after authentication so no prior account or customer/admin
 * history survives login or account switch.
 */
internal fun applyAuthenticatedDestination(backStack: MutableList<NavKey>, user: UserResponseDto?) {
    val destination = resolvePostAuthDestination(user)
    backStack.clear()
    backStack.add(destination)
}

/**
 * Enforces role-based backstack isolation across reactive session/user updates.
 * - Unauthenticated users on protected routes return to [AuthKey].
 * - Server-verified admins are locked strictly to `[AdminRestrictedKey]` (never customer Home).
 * - Non-admin customers cannot stay on [AdminRestrictedKey].
 * - Unknown roles fail closed to [AuthKey].
 */
internal fun enforceRoleBackStackGuard(
    backStack: MutableList<NavKey>,
    token: String?,
    user: UserResponseDto?
): Boolean {
    val currentKey = backStack.lastOrNull() ?: SplashKey
    if (currentKey is SplashKey || currentKey is AuthKey) return false

    if (token.isNullOrBlank() || user == null) {
        backStack.clear()
        backStack.add(AuthKey)
        return true
    }

    return when (user.resolvedRole()) {
        UserAccountRole.ADMIN -> {
            if (backStack.size != 1 || backStack.firstOrNull() != AdminRestrictedKey) {
                backStack.clear()
                backStack.add(AdminRestrictedKey)
                true
            } else {
                false
            }
        }
        UserAccountRole.CUSTOMER -> {
            if (currentKey is AdminRestrictedKey || backStack.any { it is AdminRestrictedKey }) {
                backStack.clear()
                backStack.add(HomeKey)
                true
            } else {
                false
            }
        }
        UserAccountRole.UNKNOWN -> {
            backStack.clear()
            backStack.add(AuthKey)
            true
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MainNavigation() {
    val context = LocalContext.current
    val tokenManager = remember { AuthTokenManager.getInstance(context) }
    val appRepository = remember { ViewModelFactory.getInstance(context).repository }
    val currentToken by tokenManager.tokenState.collectAsState()
    val currentUser by tokenManager.currentUser.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    val backStack = rememberNavBackStack(SplashKey)
    val currentKey = backStack.lastOrNull() ?: SplashKey
    var sessionNotice by remember { mutableStateOf<String?>(null) }
    var transitionPair by remember { mutableStateOf<Pair<NavKey?, NavKey?>>(null to SplashKey) }
    if (transitionPair.second != currentKey) {
        transitionPair = transitionPair.second to currentKey
    }

    // Single app-level foreground/background WebSocket lifecycle coordination
    DisposableEffect(lifecycleOwner, appRepository) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (tokenManager.currentUser.value.resolvedRole() == UserAccountRole.CUSTOMER) {
                        appRepository.onAppForeground()
                    }
                }
                Lifecycle.Event.ON_STOP -> appRepository.onAppBackground()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Reactive session invalidation, server role enforcement, and customer-only WebSocket activation
    LaunchedEffect(currentToken, currentUser, currentKey) {
        if (currentToken.isNullOrBlank() && currentKey !is SplashKey && currentKey !is AuthKey) {
            appRepository.webSocketSessionManager.onSessionCleared(currentUser?.id)
            sessionNotice = "Session ended. Please sign in again."
            backStack.clear()
            backStack.add(AuthKey)
        } else if (!currentToken.isNullOrBlank() && currentKey !is SplashKey && currentKey !is AuthKey) {
            val activeUser = currentUser
            if (activeUser == null || activeUser.resolvedRole() == UserAccountRole.UNKNOWN) {
                appRepository.logout()
                sessionNotice = "Unable to verify account role. Please sign in again."
                backStack.clear()
                backStack.add(AuthKey)
            } else {
                enforceRoleBackStackGuard(backStack, currentToken, activeUser)
                if (activeUser.resolvedRole() == UserAccountRole.CUSTOMER) {
                    appRepository.ensureWebSocketConnected()
                } else {
                    appRepository.webSocketClient.disconnect()
                }
            }
        }
    }

    val showBottomBar = currentUser.resolvedRole() == UserAccountRole.CUSTOMER &&
        (currentKey is HomeKey || currentKey is BookingsKey || currentKey is ProfileKey)
    val currentTab = currentCustomerTab(currentKey)

    SharedTransitionLayout {
        CompositionLocalProvider(LocalBayPilotSharedTransitionScope provides this) {
            Scaffold(
                containerColor = MainBackground,
                bottomBar = {
                    AnimatedVisibility(
                        visible = showBottomBar,
                        enter = slideInVertically(
                            tween(ParkSmartMotion.DurationMedium, easing = ParkSmartMotion.FuturisticEase)
                        ) { it } + scaleIn(
                            initialScale = 0.94f,
                            animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ParkSmartMotion.FuturisticEase)
                        ) + fadeIn(tween(ParkSmartMotion.DurationNormal)),
                        exit = slideOutVertically(
                            tween(ParkSmartMotion.DurationFast, easing = ParkSmartMotion.ExitEasing)
                        ) { it } + fadeOut(tween(ParkSmartMotion.DurationFast))
                    ) {
                        ParkSmartBottomBar(
                            currentTab = currentTab,
                            onTabSelected = { tab -> navigateToCustomerTab(backStack, tab) }
                        )
                    }
                }
            ) { innerPadding ->
                val consumedBottom = PaddingValues(bottom = innerPadding.calculateBottomPadding())
                val reducedMotion = rememberReducedMotionEnabled()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(consumedBottom)
                        .consumeWindowInsets(consumedBottom)
                ) {
                    NavDisplay(
                        backStack = backStack,
                        onBack = {
                            val top = backStack.lastOrNull()
                            if (top is AdminRestrictedKey) {
                                // Never allow back navigation from Admin portal into any customer destination
                            } else if (backStack.size > 1) {
                                backStack.removeLastOrNull()
                            }
                        },
                        transitionSpec = {
                            bayPilotRouteTransition(
                                fromKey = transitionPair.first,
                                toKey = transitionPair.second,
                                isPop = false,
                                reducedMotion = reducedMotion
                            )
                        },
                        popTransitionSpec = {
                            bayPilotRouteTransition(
                                fromKey = transitionPair.first,
                                toKey = transitionPair.second,
                                isPop = true,
                                reducedMotion = reducedMotion
                            )
                        },
                entryProvider = entryProvider {
                    entry<SplashKey> {
                        CompositionLocalProvider(
                            LocalBayPilotAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current
                        ) {
                            SplashScreen(
                                onNavigateToAuthenticated = { verifiedUser ->
                                    if (verifiedUser.resolvedRole() == UserAccountRole.UNKNOWN) {
                                        appRepository.logout()
                                        sessionNotice = "Unsupported account role '${verifiedUser.role}'."
                                        backStack.clear()
                                        backStack.add(AuthKey)
                                    } else {
                                        applyAuthenticatedDestination(backStack, verifiedUser)
                                    }
                                },
                                onNavigateToAuth = { reason ->
                                    sessionNotice = reason
                                    backStack.clear()
                                    backStack.add(AuthKey)
                                }
                            )
                        }
                    }

                    entry<AuthKey> {
                        CompositionLocalProvider(
                            LocalBayPilotAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current
                        ) {
                            AuthScreen(
                                sessionExpiredNotice = sessionNotice,
                                onAuthSuccess = { verifiedUser ->
                                    val resolvedUser = verifiedUser ?: tokenManager.currentUser.value
                                    if (resolvedUser.resolvedRole() == UserAccountRole.UNKNOWN) {
                                        appRepository.logout()
                                        sessionNotice = "Unsupported account role."
                                        backStack.clear()
                                        backStack.add(AuthKey)
                                    } else {
                                        sessionNotice = null
                                        applyAuthenticatedDestination(backStack, resolvedUser)
                                    }
                                }
                            )
                        }
                    }

                    entry<AdminRestrictedKey> {
                        CompositionLocalProvider(
                            LocalBayPilotAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current
                        ) {
                            AdminRestrictedScreen(
                                onRoleRevalidated = { updatedUser ->
                                    applyAuthenticatedDestination(backStack, updatedUser)
                                },
                                onSignOut = {
                                    appRepository.logout()
                                    sessionNotice = null
                                    backStack.clear()
                                    backStack.add(AuthKey)
                                }
                            )
                        }
                    }

                    entry<HomeKey> {
                        CompositionLocalProvider(
                            LocalBayPilotAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current
                        ) {
                            HomeScreen(
                                onMallSelected = { mallId ->
                                    pushSingleTop(backStack, MallDetailKey(mallId))
                                },
                                onViewActivePass = { _ ->
                                    navigateToCustomerTab(backStack, "bookings")
                                },
                                onViewActiveSession = { _ ->
                                    pushSingleTop(backStack, ActiveSessionKey)
                                },
                                onProfileClick = {
                                    navigateToCustomerTab(backStack, "profile")
                                },
                                onNotificationClick = {
                                    pushSingleTop(backStack, NotificationsKey)
                                }
                            )
                        }
                    }

                    entry<MallDetailKey> { key ->
                        CompositionLocalProvider(
                            LocalBayPilotAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current
                        ) {
                            MallDetailScreen(
                                mallId = key.mallId,
                                onBack = { backStack.removeLastOrNull() },
                                onFloorSelected = { mallId, floorId ->
                                    pushSingleTop(backStack, ParkingLayoutKey(mallId, floorId))
                                }
                            )
                        }
                    }

                    entry<ParkingLayoutKey> { key ->
                        CompositionLocalProvider(
                            LocalBayPilotAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current
                        ) {
                            ParkingLayoutScreen(
                                mallId = key.mallId,
                                initialFloorId = key.floorId,
                                onBack = { backStack.removeLastOrNull() },
                                onManageVehicles = { pushSingleTop(backStack, VehicleManagementKey) },
                                onViewFastPass = { qrToken ->
                                    pushSingleTop(backStack, EntranceSimulationKey(qrToken))
                                },
                                onConfirmSlot = { _, _ ->
                                    backStack.removeLastOrNull() // pop layout
                                    backStack.removeLastOrNull() // pop mall detail
                                    navigateToCustomerTab(backStack, "bookings")
                                }
                            )
                        }
                    }

                    entry<BookingsKey> {
                        BookingsScreen(
                            onNavigateToHome = {
                                navigateToCustomerTab(backStack, "home")
                            },
                            onNavigateToActiveSession = {
                                pushSingleTop(backStack, ActiveSessionKey)
                            },
                            onNavigateToEntranceSimulation = { qrToken ->
                                pushSingleTop(backStack, EntranceSimulationKey(qrToken))
                            },
                            onNotificationClick = {
                                pushSingleTop(backStack, NotificationsKey)
                            },
                            onNavigateToPaymentHistory = {
                                pushSingleTop(backStack, PaymentHistoryKey)
                            }
                        )
                    }

                    entry<EntranceSimulationKey> { key ->
                        EntranceSimulationScreen(
                            initialQrToken = key.qrToken,
                            onBack = { backStack.removeLastOrNull() },
                            onNavigateToActiveSession = { pushSingleTop(backStack, ActiveSessionKey) }
                        )
                    }

                    entry<ActiveSessionKey> {
                        ActiveSessionScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onViewCheckoutSummary = { pushSingleTop(backStack, CheckoutSummaryKey) },
                            onNavigateToBookings = {
                                backStack.removeLastOrNull()
                                navigateToCustomerTab(backStack, "bookings")
                            },
                            onNavigateToHome = {
                                navigateToCustomerTab(backStack, "home")
                            }
                        )
                    }

                    entry<CheckoutSummaryKey> {
                        CheckoutSummaryScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onNavigateToBookings = {
                                backStack.removeLastOrNull()
                                navigateToCustomerTab(backStack, "bookings")
                            },
                            onNavigateToHome = {
                                navigateToCustomerTab(backStack, "home")
                            }
                        )
                    }

                    entry<PaymentHistoryKey> {
                        PaymentHistoryScreen(
                            onBack = { backStack.removeLastOrNull() }
                        )
                    }

                    val handleSignOut: () -> Unit = {
                        val outgoingUserId = tokenManager.currentUser.value?.id
                        if (outgoingUserId != null) {
                            NotificationScheduler.getInstance(context).onUserLogout(outgoingUserId)
                        }
                        tokenManager.clearSession()
                        backStack.clear()
                        backStack.add(AuthKey)
                    }

                    entry<ProfileKey> {
                        ProfileScreen(
                            onNavigateToSettings = {
                                pushSingleTop(backStack, SettingsKey)
                            },
                            onNavigateToVehicles = {
                                pushSingleTop(backStack, VehicleManagementKey)
                            },
                            onNavigateToNotifications = {
                                pushSingleTop(backStack, NotificationsKey)
                            },
                            onNavigateToPaymentHistory = {
                                pushSingleTop(backStack, PaymentHistoryKey)
                            },
                            onSignOut = handleSignOut
                        )
                    }

                    entry<SettingsKey> {
                        SettingsScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onSignOut = handleSignOut
                        )
                    }

                    entry<NotificationsKey> {
                        NotificationScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onNavigateToBookings = {
                                backStack.removeLastOrNull()
                                navigateToCustomerTab(backStack, "bookings")
                            },
                            onNavigateToActiveSession = {
                                backStack.removeLastOrNull()
                                pushSingleTop(backStack, ActiveSessionKey)
                            }
                        )
                    }

                    entry<VehicleManagementKey> {
                        VehicleManagementScreen(
                            onBack = { backStack.removeLastOrNull() }
                        )
                    }
                }
            )
                }
            }
        }
    }
}
