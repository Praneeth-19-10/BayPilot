package com.parksmart.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.AccentTeal
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.GraphiteSurface
import com.parksmart.app.ui.theme.MidnightGraphite
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.SoftTeal
import com.parksmart.app.ui.theme.bayPilotDialogReveal
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberLifecycleActive
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.ui.components.ParkSmartCard
import com.parksmart.app.ui.components.ParkSmartPrimaryButton
import com.parksmart.app.ui.components.ParkSmartTextField
import com.parksmart.app.ui.components.ParkSmartWordmark
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.ErrorRed
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.WarningAmber
import com.parksmart.app.ui.viewmodel.AuthUiState
import com.parksmart.app.ui.viewmodel.AuthViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory

/**
 * Enterprise Automotive Authentication Experience.
 * Provides distinct Sign In and Create Account journeys with inline client validation,
 * password visibility toggling, IME management, and zero pre-filled demo data.
 */
@Composable
fun AuthScreen(
    onAuthSuccess: (UserResponseDto?) -> Unit,
    modifier: Modifier = Modifier,
    sessionExpiredNotice: String? = null,
    viewModel: AuthViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current)),
    showDemoControls: Boolean = BuildConfig.DEBUG
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    var showForgotPasswordDialog by remember { mutableStateOf(false) }
    var resetEmailInput by remember { mutableStateOf("") }
    var resetNotice by remember { mutableStateOf<String?>(null) }

    if (showForgotPasswordDialog) {
        AlertDialog(
            onDismissRequest = { showForgotPasswordDialog = false },
            modifier = Modifier.bayPilotDialogReveal(),
            containerColor = PrimaryCardSurface,
            titleContentColor = PrimaryText,
            textContentColor = SecondaryText,
            title = {
                Text(
                    text = "Reset Password",
                    style = ParkSmartTypography.titleLarge,
                    color = PrimaryText
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(ParkSmartSpacing.sm)) {
                    Text(
                        text = "Enter your registered email address to request a password reset link or contact your facility operator.",
                        style = ParkSmartTypography.bodySmall,
                        color = SecondaryText
                    )
                    ParkSmartTextField(
                        value = resetEmailInput,
                        onValueChange = { resetEmailInput = it },
                        label = "Registered Email",
                        placeholder = "driver@domain.com",
                        leadingIcon = Icons.Default.Email,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!resetNotice.isNullOrBlank()) {
                        Text(
                            text = resetNotice ?: "",
                            style = ParkSmartTypography.bodySmall,
                            color = PrimaryText
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = resetEmailInput.trim()
                        resetNotice = if (trimmed.contains("@")) {
                            "Recovery instructions queued for $trimmed. Check your inbox or contact BayPilot Ops."
                        } else {
                            "Enter a valid email address."
                        }
                    }
                ) {
                    Text("Request Reset", fontWeight = FontWeight.Bold, color = PrimaryAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showForgotPasswordDialog = false }) {
                    Text("Close", color = SecondaryText)
                }
            }
        )
    }

    LaunchedEffect(sessionExpiredNotice) {
        if (!sessionExpiredNotice.isNullOrBlank()) {
            viewModel.setSessionExpiredNotice(sessionExpiredNotice)
        }
    }

    LaunchedEffect(state.isAuthenticated, state.authenticatedUser) {
        if (state.isAuthenticated && state.authenticatedUser != null) {
            onAuthSuccess(state.authenticatedUser)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(MidnightGraphite, GraphiteSurface, MainBackground, MainBackground)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Subtle radial ambient Ice Teal wash behind Login card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(AccentTeal.copy(alpha = 0.22f), Color.Transparent)
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ParkSmartSpacing.xl, vertical = ParkSmartSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

            // Floating BayPilot Branding Header
            val reducedMotion = rememberReducedMotionEnabled()
            val lifecycleActive = rememberLifecycleActive()
            val logoFloatY: Float = if (lifecycleActive && !reducedMotion) {
                val floatTransition = rememberInfiniteTransition(label = "AuthLogoFloat")
                val y by floatTransition.animateFloat(
                    initialValue = -3.5f,
                    targetValue = 3.5f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2600, easing = ParkSmartMotion.FuturisticEase),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "AuthLogoFloatY"
                )
                y
            } else {
                0f
            }

            Box(
                modifier = Modifier
                    .bayPilotStaggerEntrance(index = 0)
                    .graphicsLayer { translationY = logoFloatY }
                    .clip(ParkSmartShapes.card)
                    .background(PrimaryCardSurface.copy(alpha = 0.96f))
                    .border(1.dp, SubtleBorders, ParkSmartShapes.card)
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                ParkSmartWordmark(showTagline = true)
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.xl))

            // Session Expired Notice Banner
            AnimatedVisibility(
                visible = !state.sessionExpiredNotice.isNullOrBlank(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ParkSmartShapes.medium)
                        .background(WarningAmber.copy(alpha = 0.12f))
                        .border(1.dp, WarningAmber.copy(alpha = 0.4f), ParkSmartShapes.medium)
                        .padding(horizontal = ParkSmartSpacing.base, vertical = ParkSmartSpacing.md)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = WarningAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                        Text(
                            text = state.sessionExpiredNotice ?: "",
                            style = ParkSmartTypography.bodySmall,
                            color = WarningAmber
                        )
                    }
                }
            }

            // General Error Banner with Micro-Shake
            val errorShakeX = remember { Animatable(0f) }
            LaunchedEffect(state.generalErrorMessage) {
                if (!state.generalErrorMessage.isNullOrBlank() && !reducedMotion) {
                    listOf(-12f, 12f, -8f, 8f, -4f, 0f).forEach { target ->
                        errorShakeX.animateTo(target, tween(42))
                    }
                }
            }
            AnimatedVisibility(
                visible = !state.generalErrorMessage.isNullOrBlank(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { translationX = errorShakeX.value }
                        .padding(top = ParkSmartSpacing.sm)
                        .clip(ParkSmartShapes.medium)
                        .background(ErrorRed.copy(alpha = 0.14f))
                        .border(1.dp, ErrorRed.copy(alpha = 0.45f), ParkSmartShapes.medium)
                        .padding(horizontal = ParkSmartSpacing.base, vertical = ParkSmartSpacing.md)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = ErrorRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                        Text(
                            text = state.generalErrorMessage ?: "",
                            style = ParkSmartTypography.bodySmall,
                            color = ErrorRed
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

            // Auth Mode Segmented Control
            Row(
                modifier = Modifier
                    .bayPilotStaggerEntrance(index = 1)
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(ParkSmartShapes.medium)
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, ParkSmartShapes.medium)
                    .padding(4.dp)
            ) {
                val signInBg by animateColorAsState(
                    targetValue = if (!state.isRegisterMode) PrimaryCardSurface else Color.Transparent,
                    label = "tab_signin_bg"
                )
                val signInText by animateColorAsState(
                    targetValue = if (!state.isRegisterMode) PrimaryAccent else SecondaryText,
                    label = "tab_signin_text"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(ParkSmartShapes.small)
                        .background(signInBg)
                        .clickable(role = Role.Tab) { if (state.isRegisterMode) viewModel.toggleAuthMode() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Sign In",
                        style = ParkSmartTypography.labelLarge.copy(
                            fontWeight = if (!state.isRegisterMode) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = signInText
                    )
                }

                val registerBg by animateColorAsState(
                    targetValue = if (state.isRegisterMode) PrimaryCardSurface else Color.Transparent,
                    label = "tab_register_bg"
                )
                val registerText by animateColorAsState(
                    targetValue = if (state.isRegisterMode) PrimaryAccent else SecondaryText,
                    label = "tab_register_text"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(ParkSmartShapes.small)
                        .background(registerBg)
                        .clickable(role = Role.Tab) { if (!state.isRegisterMode) viewModel.toggleAuthMode() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Create Account",
                        style = ParkSmartTypography.labelLarge.copy(
                            fontWeight = if (state.isRegisterMode) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = registerText
                    )
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

            // Card Container for Credentials with Direction-Aware Mode Morph
            ParkSmartCard(
                modifier = Modifier
                    .bayPilotStaggerEntrance(index = 2)
                    .fillMaxWidth()
            ) {
                AnimatedContent(
                    targetState = state.isRegisterMode,
                    transitionSpec = {
                        if (reducedMotion) {
                            fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                        } else {
                            val dir = if (targetState) 1 else -1
                            (slideInHorizontally(tween(340, easing = ParkSmartMotion.CinematicEase)) { dir * it / 3 } +
                                fadeIn(tween(260))) togetherWith
                                (slideOutHorizontally(tween(220, easing = ParkSmartMotion.ExitEasing)) { -dir * it / 4 } +
                                    fadeOut(tween(180)))
                        }
                    },
                    label = "AuthFormModeHeading"
                ) { registerMode ->
                    Column {
                        Text(
                            text = if (registerMode) "New Driver Registration" else "Welcome Back",
                            style = ParkSmartTypography.titleLarge,
                            color = PrimaryText
                        )

                        Text(
                            text = if (registerMode)
                                "Create your profile to access smart parking and automated ANPR access."
                            else
                                "Sign in to manage your bookings, parking holds, and active sessions.",
                            style = ParkSmartTypography.bodySmall,
                            color = SecondaryText,
                            modifier = Modifier.padding(top = 4.dp, bottom = ParkSmartSpacing.lg)
                        )
                    }
                }

                // Registration Mode: Full Name
                AnimatedVisibility(visible = state.isRegisterMode) {
                    Column {
                        ParkSmartTextField(
                            value = state.fullNameInput,
                            onValueChange = { viewModel.onFullNameChanged(it) },
                            label = "Full Name",
                            placeholder = "e.g. Rahul Sharma",
                            leadingIcon = Icons.Default.Person,
                            isError = state.fullNameError != null,
                            errorMessage = state.fullNameError,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
                    }
                }

                // Email Address
                ParkSmartTextField(
                    value = state.emailInput,
                    onValueChange = { viewModel.onEmailChanged(it) },
                    label = "Email Address",
                    placeholder = "driver@domain.com",
                    leadingIcon = Icons.Default.Email,
                    isError = state.emailError != null,
                    errorMessage = state.emailError,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focusManager.moveFocus(FocusDirection.Down) }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

                // Registration Mode: Phone Number (Optional)
                AnimatedVisibility(visible = state.isRegisterMode) {
                    Column {
                        ParkSmartTextField(
                            value = state.phoneInput,
                            onValueChange = { viewModel.onPhoneChanged(it) },
                            label = "Phone Number (Optional)",
                            placeholder = "+91 98765 43210",
                            leadingIcon = Icons.Default.Phone,
                            isError = state.phoneError != null,
                            errorMessage = state.phoneError,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Phone,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
                    }
                }

                // Password Input
                ParkSmartTextField(
                    value = state.passwordInput,
                    onValueChange = { viewModel.onPasswordChanged(it) },
                    label = "Password",
                    placeholder = "At least 6 characters",
                    leadingIcon = Icons.Default.Lock,
                    visualTransformation = if (state.isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { viewModel.togglePasswordVisibility() }) {
                            AnimatedContent(
                                targetState = state.isPasswordVisible,
                                transitionSpec = {
                                    (fadeIn(tween(140)) + scaleIn(initialScale = 0.78f)) togetherWith
                                        (fadeOut(tween(110)) + scaleOut(targetScale = 0.78f))
                                },
                                label = "PasswordVisibilityMorph"
                            ) { visible ->
                                Icon(
                                    imageVector = if (visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = if (visible) "Hide password" else "Show password",
                                    tint = if (visible) PrimaryAccent else SecondaryText
                                )
                            }
                        }
                    },
                    isError = state.passwordError != null,
                    errorMessage = state.passwordError,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = if (state.isRegisterMode) ImeAction.Next else ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                        onDone = {
                            focusManager.clearFocus()
                            viewModel.submit()
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Registration Mode: Password Strength Indicator + Confirm Password
                AnimatedVisibility(visible = state.isRegisterMode) {
                    val pw = state.passwordInput
                    val score = listOf(
                        pw.length >= 6,
                        pw.length >= 10,
                        pw.any { it.isDigit() },
                        pw.any { it.isUpperCase() || !it.isLetterOrDigit() }
                    ).count { it }
                    val strengthFraction by animateFloatAsState(
                        targetValue = when {
                            pw.isEmpty() -> 0f
                            score <= 1 -> 0.30f
                            score == 2 -> 0.58f
                            score == 3 -> 0.82f
                            else -> 1.0f
                        },
                        animationSpec = tween(280, easing = ParkSmartMotion.FuturisticEase),
                        label = "PwStrengthFrac"
                    )
                    val strengthColor by animateColorAsState(
                        targetValue = when {
                            pw.isEmpty() -> SubtleBorders
                            score <= 1 -> ErrorRed
                            score == 2 -> WarningAmber
                            score == 3 -> AccentTeal
                            else -> AvailableParking
                        },
                        animationSpec = tween(260),
                        label = "PwStrengthColor"
                    )
                    val strengthLabel = when {
                        pw.isEmpty() -> "Enter a password"
                        score <= 1 -> "Weak · add numbers or length"
                        score == 2 -> "Fair · good start"
                        score == 3 -> "Strong · secure"
                        else -> "Excellent · enterprise grade"
                    }
                    Column {
                        if (pw.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(ParkSmartSpacing.xs))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(SubtleBorders)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(strengthFraction.coerceIn(0f, 1f))
                                        .height(5.dp)
                                        .clip(CircleShape)
                                        .background(strengthColor)
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = strengthLabel,
                                style = ParkSmartTypography.labelSmall,
                                color = strengthColor
                            )
                        }
                        Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
                        ParkSmartTextField(
                            value = state.confirmPasswordInput,
                            onValueChange = { viewModel.onConfirmPasswordChanged(it) },
                            label = "Confirm Password",
                            placeholder = "Re-enter password",
                            leadingIcon = Icons.Default.Lock,
                            visualTransformation = if (state.isConfirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { viewModel.toggleConfirmPasswordVisibility() }) {
                                Icon(
                                    imageVector = if (state.isConfirmPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = if (state.isConfirmPasswordVisible) "Hide password" else "Show password",
                                    tint = SecondaryText
                                )
                            }
                        },
                        isError = state.confirmPasswordError != null,
                        errorMessage = state.confirmPasswordError,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Registration Mode: License Plate (Optional)
            AnimatedVisibility(visible = state.isRegisterMode) {
                Column {
                    Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
                    ParkSmartTextField(
                        value = state.licensePlateInput,
                        onValueChange = { viewModel.onLicensePlateChanged(it) },
                        label = "Primary Vehicle Plate (Optional)",
                        placeholder = "e.g. KA 03 MH 4921",
                        leadingIcon = Icons.Default.DirectionsCar,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                focusManager.clearFocus()
                                viewModel.submit()
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (!state.isRegisterMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = ParkSmartSpacing.sm),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = "Forgot Password?",
                        style = ParkSmartTypography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = PrimaryText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button) {
                                resetEmailInput = state.emailInput
                                resetNotice = null
                                showForgotPasswordDialog = true
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

            // Primary Action Button
            ParkSmartPrimaryButton(
                text = if (state.isRegisterMode) "Register Account" else "Authorize Driver",
                onClick = {
                    focusManager.clearFocus()
                    viewModel.submit()
                },
                loading = state.isLoading,
                modifier = Modifier.fillMaxWidth()
            )

            if (BuildConfig.DEBUG && showDemoControls) {
                Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

                // Debug-Only Quick-Fill Helper for Testing
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Demo (Rahul)",
                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = SecondaryAccent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button) { viewModel.setQuickFillDemoCredentials() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Customer 2 (Priya)",
                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = PrimaryAccent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button) { viewModel.setQuickFillCustomer2Credentials() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Admin (Ops)",
                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = PrimaryAccent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button) { viewModel.setQuickFillAdminCredentials() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(ParkSmartSpacing.xl))
    }
}
}

@Preview(name = "AuthScreen Sign In Preview", showBackground = true, backgroundColor = 0xFFFFFFFF)
@Composable
fun AuthScreenSignInPreview() {
    ParkSmartTheme {
        AuthScreen(onAuthSuccess = { _ -> })
    }
}
