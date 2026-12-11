package com.parksmart.app.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartButton
import com.parksmart.app.ui.components.ParkSmartSecondaryButton
import com.parksmart.app.ui.components.SkeletonPlaceholder
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.bayPilotDialogReveal
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.viewmodel.ProfileViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun ProfileScreen(
    onNavigateToSettings: () -> Unit,
    onNavigateToVehicles: () -> Unit,
    onNavigateToNotifications: () -> Unit,
    onNavigateToPaymentHistory: () -> Unit = {},
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ProfileViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsState()
    val profile = state.profile
    var showEditProfileDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
    ) {
        // 1. Fixed Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "ACCOUNT",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryAccent,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = "Driver Profile",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    enabled = profile != null,
                    onClick = {
                        viewModel.clearMessages()
                        showEditProfileDialog = true
                    },
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit Profile",
                        tint = if (profile != null) PrimaryAccent else SecondaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(
                    onClick = { viewModel.loadProfile() },
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, CircleShape)
                ) {
                    if (state.isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = PrimaryAccent,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Profile",
                            tint = SecondaryText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // 2. Scrollable Body
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (state.errorMessage != null) {
                item {
                    ProfileFeedbackBanner(
                        text = state.errorMessage ?: "",
                        isError = true,
                        onDismiss = { viewModel.clearMessages() }
                    )
                }
            }

            if (state.updateSuccessMessage != null) {
                item {
                    ProfileFeedbackBanner(
                        text = state.updateSuccessMessage ?: "",
                        isError = false,
                        onDismiss = { viewModel.clearMessages() }
                    )
                }
            }

            if (state.isLoading && profile == null) {
                item {
                    SkeletonPlaceholder(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                }
            } else if (profile == null) {
                item {
                    GlassCard(
                        modifier = Modifier
                            .bayPilotStaggerEntrance(index = 0)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = OccupiedParking,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Unable to Load Profile",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = state.errorMessage ?: "Please check connectivity and try again.",
                                fontSize = 12.sp,
                                color = SecondaryText
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            ParkSmartButton(
                                text = "Retry",
                                onClick = { viewModel.loadProfile() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            } else {
                item {
                    val initials = profile.name
                        .trim()
                        .split(Regex("\\s+"))
                        .mapNotNull { it.firstOrNull()?.uppercaseChar()?.toString() }
                        .take(2)
                        .joinToString("")
                        .ifEmpty { "D" }

                    GlassCard(
                        modifier = Modifier
                            .bayPilotStaggerEntrance(index = 0)
                            .fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(PrimaryAccent, SecondaryAccent)))
                                        .border(1.5.dp, PrimaryText, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = initials,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MainBackground
                                    )
                                }

                                Spacer(modifier = Modifier.width(14.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = profile.name,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = PrimaryText
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = profile.email,
                                        fontSize = 12.sp,
                                        color = SecondaryText
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(PrimaryAccent.copy(alpha = 0.14f))
                                                .border(0.5.dp, PrimaryAccent, RoundedCornerShape(6.dp))
                                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    imageVector = Icons.Default.Shield,
                                                    contentDescription = null,
                                                    tint = PrimaryAccent,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "${profile.role.uppercase()} · #${profile.id}",
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = PrimaryAccent,
                                                    letterSpacing = 0.5.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))
                            HorizontalDivider(color = SubtleBorders)
                            Spacer(modifier = Modifier.height(12.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Phone,
                                        contentDescription = null,
                                        tint = SecondaryText,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = profile.phone?.takeIf { it.isNotBlank() } ?: "No phone added",
                                        fontSize = 12.sp,
                                        color = if (!profile.phone.isNullOrBlank()) PrimaryText else SecondaryText
                                    )
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.CalendarMonth,
                                        contentDescription = null,
                                        tint = SecondaryText,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = formatMemberSince(profile.createdAt),
                                        fontSize = 11.5.sp,
                                        color = SecondaryText
                                    )
                                }
                            }
                        }
                    }
                }

                // Vehicle Fleet shortcut
                item {
                    Text(
                        text = "REGISTERED VEHICLES",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 1.2.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onNavigateToVehicles)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(PrimaryAccent.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DirectionsCar,
                                        contentDescription = null,
                                        tint = PrimaryAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Vehicle Management",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = PrimaryText
                                    )
                                    val defaultSuffix = if (profile.defaultVehiclePlate.isNotBlank()) {
                                        " · Default: ${profile.defaultVehiclePlate}"
                                    } else ""
                                    Text(
                                        text = "${profile.vehicles.size} linked$defaultSuffix",
                                        fontSize = 12.sp,
                                        color = SecondaryText
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Manage",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryAccent
                                )
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = PrimaryAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // Functional Account Menu
                item {
                    Text(
                        text = "NOTIFICATIONS & SETTINGS",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 1.2.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    GlassCard(
                        modifier = Modifier
                            .bayPilotStaggerEntrance(index = 0)
                            .fillMaxWidth()
                    ) {
                        ProfileMenuItem(
                            icon = Icons.Default.ReceiptLong,
                            title = "Payment History",
                            subtitle = "View authoritative payment ledger & receipts",
                            onClick = onNavigateToPaymentHistory
                        )

                        HorizontalDivider(color = SubtleBorders)

                        ProfileMenuItem(
                            icon = Icons.Default.Notifications,
                            title = "Notification Centre",
                            subtitle = "View alerts, filter categories & mark read",
                            onClick = onNavigateToNotifications
                        )

                        HorizontalDivider(color = SubtleBorders)

                        ProfileMenuItem(
                            icon = Icons.Default.Settings,
                            title = "Settings & Preferences",
                            subtitle = "Account-scoped alerts, motion & haptics",
                            onClick = onNavigateToSettings
                        )
                    }
                }
            }

            item {
                ParkSmartSecondaryButton(
                    text = "Sign Out",
                    icon = Icons.Default.PowerSettingsNew,
                    onClick = {
                        viewModel.logout()
                        onSignOut()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showEditProfileDialog && profile != null) {
        EditProfileDialog(
            currentName = profile.name,
            currentPhone = profile.phone ?: "",
            email = profile.email,
            role = profile.role,
            isUpdating = state.isUpdating,
            serverError = state.errorMessage,
            onDismiss = {
                viewModel.clearMessages()
                showEditProfileDialog = false
            },
            onConfirm = { newName, newPhone ->
                viewModel.updateProfile(newName, newPhone) { ok ->
                    if (ok) showEditProfileDialog = false
                }
            }
        )
    }
}

@Composable
private fun ProfileFeedbackBanner(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    val accent = if (isError) OccupiedParking else AvailableParking
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isError) Icons.Default.Warning else Icons.Default.Check,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = text, fontSize = 12.sp, color = PrimaryText)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss",
                    tint = accent,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
fun EditProfileDialog(
    currentName: String,
    currentPhone: String,
    email: String = "",
    role: String = "customer",
    isUpdating: Boolean = false,
    serverError: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (name: String, phone: String) -> Unit
) {
    var name by remember(currentName) { mutableStateOf(currentName) }
    var phone by remember(currentPhone) { mutableStateOf(currentPhone) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var phoneError by remember { mutableStateOf<String?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = PrimaryAccent,
        unfocusedBorderColor = SubtleBorders,
        errorBorderColor = OccupiedParking,
        focusedTextColor = PrimaryText,
        unfocusedTextColor = PrimaryText,
        focusedLabelColor = PrimaryAccent,
        unfocusedLabelColor = SecondaryText
    )

    AlertDialog(
        onDismissRequest = { if (!isUpdating) onDismiss() },
        containerColor = ElevatedSurface,
        title = {
            Text(
                text = "Edit Driver Profile",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = PrimaryText
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                val activeError = nameError ?: phoneError ?: serverError
                if (activeError != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(OccupiedParking.copy(alpha = 0.14f))
                            .border(1.dp, OccupiedParking, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(text = activeError, fontSize = 11.5.sp, color = PrimaryText)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                    },
                    isError = nameError != null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    label = { Text("Full Name") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = phone,
                    onValueChange = {
                        phone = it
                        phoneError = null
                    },
                    isError = phoneError != null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    label = { Text("Phone Number (Optional)") },
                    placeholder = { Text("+91 98765 43210") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors
                )

                Spacer(modifier = Modifier.height(10.dp))
                if (email.isNotBlank()) {
                    Text(
                        text = "Email: $email",
                        fontSize = 11.sp,
                        color = SecondaryText
                    )
                }
                Text(
                    text = "Account role is fixed to '${role.lowercase()}' and cannot be changed.",
                    fontSize = 11.sp,
                    color = SecondaryText
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isUpdating,
                onClick = {
                    val (nErr, pErr) = com.parksmart.app.ui.viewmodel.ProfileViewModel.validateProfileInput(name, phone)
                    if (nErr != null || pErr != null) {
                        nameError = nErr
                        phoneError = pErr
                        return@TextButton
                    }
                    onConfirm(name.trim(), phone.trim())
                }
            ) {
                if (isUpdating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = PrimaryAccent,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        text = "Save Profile",
                        color = PrimaryAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isUpdating,
                onClick = onDismiss
            ) {
                Text(text = "Cancel", color = SecondaryText)
            }
        }
    )
}

@Composable
fun ProfileMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(ElevatedSurface)
                    .border(0.8.dp, SubtleBorders, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = PrimaryAccent,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PrimaryText
                )
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = SecondaryText
                )
            }
        }

        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = SecondaryText,
            modifier = Modifier.size(18.dp)
        )
    }
}

private fun formatMemberSince(isoDate: String?): String {
    if (isoDate.isNullOrBlank()) return "Member"
    val trimmed = isoDate.trim()
    val instant = runCatching { Instant.parse(trimmed) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
        ?: runCatching {
            LocalDateTime.parse(trimmed.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                .toInstant(ZoneOffset.UTC)
        }.getOrNull()
        ?: return "Member"
    val formatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())
    return "Joined ${instant.atZone(ZoneId.systemDefault()).format(formatter)}"
}
