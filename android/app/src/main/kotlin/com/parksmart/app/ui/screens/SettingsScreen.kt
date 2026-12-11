package com.parksmart.app.ui.screens

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.UserAccountRole
import com.parksmart.app.data.model.resolvedRole
import com.parksmart.app.data.remote.DebugEndpointProfile
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.notifications.NotificationHelper
import com.parksmart.app.notifications.NotificationPreferences
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartSecondaryButton
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onSignOut: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val prefs = remember { NotificationPreferences.getInstance(context) }
    val tokenManager = remember { AuthTokenManager.getInstance(context) }
    val activeUser by tokenManager.currentUser.collectAsState()
    val currentUserId = activeUser?.id

    // Account-scoped notification preferences re-bind cleanly on user switch
    var isExpiryAlertEnabled by remember(currentUserId) {
        mutableStateOf(prefs.isExpiryRemindersEnabled(currentUserId))
    }
    var isGraceAlertEnabled by remember(currentUserId) {
        mutableStateOf(prefs.isGracePeriodAlertsEnabled(currentUserId))
    }
    var isOverstayAlertEnabled by remember(currentUserId) {
        mutableStateOf(prefs.isOverstayWarningsEnabled(currentUserId))
    }
    var isCheckInAlertEnabled by remember(currentUserId) {
        mutableStateOf(prefs.isCheckInAlertsEnabled(currentUserId))
    }

    // Device-global accessibility & tactile preferences
    var isReducedMotion by remember { mutableStateOf(prefs.reducedMotion) }
    var isHapticEnabled by remember { mutableStateOf(prefs.hapticFeedback) }

    // Refresh OS notification permission when returning from system settings
    var hasSystemPermission by remember {
        mutableStateOf(NotificationHelper.hasNotificationPermission(context))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasSystemPermission = NotificationHelper.hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    val appVersionLabel = remember(context) { readAppVersionLabel(context) }
    var selectedDebugProfile by remember(context) {
        mutableStateOf(NetworkClient.getSelectedDebugProfile(context))
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // 1. Top Navigation Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Back",
                        tint = PrimaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Settings",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                    Text(
                        text = activeUser?.email?.let { "Account · $it" } ?: "Account & device preferences",
                        fontSize = 12.sp,
                        color = SecondaryText
                    )
                }
            }
        }

        // 2. Section 1: Notifications (Account-Scoped)
        item {
            SettingsSectionHeader(
                title = "NOTIFICATIONS",
                badgeText = if (currentUserId != null) "ACCOUNT #$currentUserId" else null
            )
            Spacer(modifier = Modifier.height(10.dp))
            GlassCard(
                modifier = Modifier
                    .bayPilotStaggerEntrance(index = 1)
                    .fillMaxWidth()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // System OS Permission Status Card
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (hasSystemPermission) AvailableParking.copy(alpha = 0.1f)
                                else OccupiedParking.copy(alpha = 0.1f)
                            )
                            .border(
                                1.dp,
                                if (hasSystemPermission) AvailableParking.copy(alpha = 0.35f)
                                else OccupiedParking.copy(alpha = 0.35f),
                                RoundedCornerShape(12.dp)
                            )
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (hasSystemPermission) Icons.Default.CheckCircle else Icons.Default.NotificationsOff,
                                    contentDescription = null,
                                    tint = if (hasSystemPermission) AvailableParking else OccupiedParking,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = if (hasSystemPermission) "System Alerts Enabled" else "System Alerts Disabled",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = PrimaryText
                                    )
                                    Text(
                                        text = if (hasSystemPermission) {
                                            "OS channel permissions allow BayPilot notifications"
                                        } else {
                                            "Grant Android notification access in system settings"
                                        },
                                        fontSize = 11.sp,
                                        color = SecondaryText
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(ElevatedSurface)
                                    .border(1.dp, SubtleBorders, RoundedCornerShape(8.dp))
                                    .clickable {
                                        runCatching {
                                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            }
                                            context.startActivity(intent)
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = if (hasSystemPermission) "OS" else "Enable",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PrimaryText
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Default.OpenInNew,
                                    contentDescription = null,
                                    tint = SecondaryText,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = SubtleBorders)

                    SettingsSwitchRow(
                        icon = Icons.Default.Timer,
                        title = "Booking Expiry Reminders",
                        subtitle = "Alert before an active reservation or hold expires",
                        checked = isExpiryAlertEnabled,
                        onCheckedChange = { checked ->
                            isExpiryAlertEnabled = checked
                            prefs.setExpiryRemindersEnabled(userId = currentUserId, enabled = checked)
                            if (isHapticEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    )
                    HorizontalDivider(color = SubtleBorders)

                    SettingsSwitchRow(
                        icon = Icons.Default.AccessTime,
                        title = "Grace Period Alerts",
                        subtitle = "Notify when scheduled time ends and grace starts",
                        checked = isGraceAlertEnabled,
                        onCheckedChange = { checked ->
                            isGraceAlertEnabled = checked
                            prefs.setGracePeriodAlertsEnabled(userId = currentUserId, enabled = checked)
                            if (isHapticEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    )
                    HorizontalDivider(color = SubtleBorders)

                    SettingsSwitchRow(
                        icon = Icons.Default.Warning,
                        title = "Overstay Warnings",
                        subtitle = "Urgent alert when session exceeds exit grace period",
                        checked = isOverstayAlertEnabled,
                        onCheckedChange = { checked ->
                            isOverstayAlertEnabled = checked
                            prefs.setOverstayWarningsEnabled(userId = currentUserId, enabled = checked)
                            if (isHapticEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    )
                    HorizontalDivider(color = SubtleBorders)

                    SettingsSwitchRow(
                        icon = Icons.Default.Notifications,
                        title = "Check-In Alerts",
                        subtitle = "Confirmation when simulated FastPass check-in begins",
                        checked = isCheckInAlertEnabled,
                        onCheckedChange = { checked ->
                            isCheckInAlertEnabled = checked
                            prefs.setCheckInAlertsEnabled(userId = currentUserId, enabled = checked)
                            if (isHapticEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    )
                }
            }
        }

        // 3. Section 2: Accessibility & Interaction
        item {
            SettingsSectionHeader(title = "ACCESSIBILITY & INTERACTION")
            Spacer(modifier = Modifier.height(10.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsSwitchRow(
                        icon = Icons.Default.Speed,
                        title = "Reduced Motion",
                        subtitle = "Minimize decorative motion and screen transitions",
                        checked = isReducedMotion,
                        onCheckedChange = { checked ->
                            isReducedMotion = checked
                            prefs.reducedMotion = checked
                            if (isHapticEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    )
                    HorizontalDivider(color = SubtleBorders)
                    SettingsSwitchRow(
                        icon = Icons.Default.Vibration,
                        title = "Haptic Feedback",
                        subtitle = "Subtle tactile confirmation when toggling controls",
                        checked = isHapticEnabled,
                        onCheckedChange = { checked ->
                            isHapticEnabled = checked
                            prefs.hapticFeedback = checked
                            if (checked) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                    )
                }
            }
        }

        if (BuildConfig.DEBUG) {
            item {
                SettingsSectionHeader(
                    title = "DEVELOPER CONNECTIVITY",
                    badgeText = "DEBUG ONLY"
                )
                Spacer(modifier = Modifier.height(10.dp))
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Active Backend: ${NetworkClient.getEffectiveBaseUrl(context)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PrimaryAccent
                        )
                        Text(
                            text = "USB Testing: run 'adb reverse tcp:8000 tcp:8000' and choose USB Reverse below.",
                            fontSize = 11.sp,
                            color = SecondaryText,
                            lineHeight = 15.sp
                        )
                        listOf(
                            DebugEndpointProfile.COMPILED_DEFAULT to "Compiled Default (${BuildConfig.BASE_URL})",
                            DebugEndpointProfile.USB_REVERSE to "OnePlus USB Reverse (127.0.0.1:8000)",
                            DebugEndpointProfile.EMULATOR to "Android Emulator (10.0.2.2:8000)"
                        ).forEach { (profile, label) ->
                            val isSelected = selectedDebugProfile == profile
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) PrimaryAccent.copy(alpha = 0.14f) else ElevatedSurface)
                                    .border(1.dp, if (isSelected) PrimaryAccent else SubtleBorders, RoundedCornerShape(10.dp))
                                    .clickable {
                                        NetworkClient.setDebugEndpointProfile(context, profile)
                                        selectedDebugProfile = profile
                                        val repo = ViewModelFactory.getInstance(context).repository
                                        if (repo.isLoggedIn() && repo.currentUser.value.resolvedRole() == UserAccountRole.CUSTOMER) {
                                            repo.webSocketClient.disconnect()
                                            repo.ensureWebSocketConnected()
                                        }
                                        if (isHapticEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) PrimaryText else SecondaryText,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = PrimaryAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Section 3: Application Info & Sign Out
        item {
            SettingsSectionHeader(title = "APPLICATION")
            Spacer(modifier = Modifier.height(10.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsInfoActionRow(
                        icon = Icons.Default.Info,
                        title = "About BayPilot",
                        subtitle = "Version $appVersionLabel · Software Simulation Client",
                        onClick = { showAboutDialog = true }
                    )
                    HorizontalDivider(color = SubtleBorders)
                    SettingsInfoActionRow(
                        icon = Icons.Default.PrivacyTip,
                        title = "Privacy & Data Isolation",
                        subtitle = "Account-scoped preferences & local session cleanup",
                        onClick = { showPrivacyDialog = true }
                    )
                    HorizontalDivider(color = SubtleBorders)
                    SettingsInfoActionRow(
                        icon = Icons.Default.SupportAgent,
                        title = "Help & Simulation Scope",
                        subtitle = "Barrier check-in & payment steps are simulated locally",
                        onClick = { showAboutDialog = true }
                    )
                }
            }
        }

        item {
            ParkSmartSecondaryButton(
                text = "Sign Out",
                icon = Icons.Default.PowerSettingsNew,
                onClick = {
                    tokenManager.clearSession()
                    onSignOut()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            containerColor = SecondaryBackground,
            title = {
                Text(
                    text = "About BayPilot",
                    color = PrimaryText,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "BayPilot Customer App · Version $appVersionLabel",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryAccent
                    )
                    Text(
                        text = "Search partner malls, inspect real-time floor availability, create parking reservations, and track active sessions.",
                        fontSize = 13.sp,
                        color = SecondaryText,
                        lineHeight = 19.sp
                    )
                    Text(
                        text = "Simulation Notice: FastPass QR check-in and payment confirmation represent software workflow simulation without physical boom-barrier hardware control.",
                        fontSize = 12.sp,
                        color = SecondaryText,
                        lineHeight = 18.sp
                    )
                    Text(
                        text = "Compatibility Note: Product brand is BayPilot; internal package namespace (${context.packageName}) and local storage keys retain legacy ParkSmart identifiers for continuity.",
                        fontSize = 11.sp,
                        color = SecondaryText.copy(alpha = 0.85f),
                        lineHeight = 16.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("Close", color = PrimaryAccent, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            containerColor = SecondaryBackground,
            title = {
                Text(
                    text = "Privacy & Session Isolation",
                    color = PrimaryText,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Per-Account Isolation",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryText
                    )
                    Text(
                        text = "Your notification preferences are stored under your account namespace (${activeUser?.email ?: "signed-in user"}) so switching accounts on a shared device never alters another user's alerts.",
                        fontSize = 13.sp,
                        color = SecondaryText,
                        lineHeight = 19.sp
                    )
                    Text(
                        text = "Signing out cancels pending reminder jobs and clears posted local notifications for the outgoing account while preserving your preference choices for future sign-in.",
                        fontSize = 12.sp,
                        color = SecondaryText,
                        lineHeight = 18.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) {
                    Text("Got It", color = PrimaryAccent, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionHeader(
    title: String,
    badgeText: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = SecondaryText,
            letterSpacing = 1.sp
        )
        if (!badgeText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(SecondaryAccent.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = badgeText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SecondaryAccent
                )
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (checked) PrimaryAccent.copy(alpha = 0.15f) else ElevatedSurface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) PrimaryAccent else SecondaryText,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = PrimaryText
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = SecondaryText,
                lineHeight = 15.sp
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            thumbContent = if (checked) {
                {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = MainBackground
                    )
                }
            } else null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = PrimaryAccent,
                uncheckedThumbColor = SecondaryText,
                uncheckedTrackColor = ElevatedSurface,
                uncheckedBorderColor = SubtleBorders
            )
        )
    }
}

@Composable
private fun SettingsInfoActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ElevatedSurface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = PrimaryAccent,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = PrimaryText
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = SecondaryText,
                lineHeight = 15.sp
            )
        }
    }
}

private fun readAppVersionLabel(context: Context): String {
    return try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        val versionName = info.versionName ?: "1.0"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        "$versionName ($versionCode)"
    } catch (_: Exception) {
        "1.0"
    }
}
