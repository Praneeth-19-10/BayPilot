package com.parksmart.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.parksmart.app.data.model.UserAccountRole
import com.parksmart.app.data.model.resolvedRole
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.repository.SessionRestoreResult
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartButton
import com.parksmart.app.ui.components.ParkSmartSecondaryButton
import com.parksmart.app.ui.components.ParkSmartWordmark
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.ErrorRed
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import kotlinx.coroutines.launch

/**
 * Exclusive destination for server-verified `admin` sessions.
 * Blocks entry into customer booking navigation while informing the operator
 * that native Android Admin Operations (CCTV, AI Space Discovery & Replay)
 * are scheduled for upcoming Phases 5–7. Never fabricates admin controls.
 */
@Composable
fun AdminRestrictedScreen(
    onRoleRevalidated: (UserResponseDto?) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val repository = remember { ViewModelFactory.getInstance(context).repository }
    val currentUser by repository.currentUser.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var isVerifying by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    val triggerRevalidate: () -> Unit = {
        if (!isVerifying) {
            coroutineScope.launch {
                isVerifying = true
                feedbackMessage = null
                isError = false
                when (val outcome = repository.validateAndRestoreSession()) {
                    is SessionRestoreResult.Success -> {
                        isVerifying = false
                        if (outcome.user.resolvedRole() == UserAccountRole.ADMIN) {
                            feedbackMessage = "Server confirmed active ADMIN role for ${outcome.user.email}."
                            isError = false
                        } else {
                            onRoleRevalidated(outcome.user)
                        }
                    }
                    is SessionRestoreResult.Expired,
                    is SessionRestoreResult.NoSession -> {
                        isVerifying = false
                        onSignOut()
                    }
                    is SessionRestoreResult.NetworkError -> {
                        isVerifying = false
                        isError = true
                        feedbackMessage = outcome.error
                    }
                }
            }
        }
    }

    if (currentUser.resolvedRole() == UserAccountRole.ADMIN) {
        AdminPortalScreen(
            adminEmail = currentUser?.email ?: "admin@parksmart.com",
            adminName = currentUser?.fullName ?: "Facility Administrator",
            onRevalidateRole = triggerRevalidate,
            onSignOut = {
                repository.logout()
                onSignOut()
            },
            modifier = modifier
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ParkSmartSpacing.xl, vertical = ParkSmartSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ParkSmartWordmark()
            Surface(
                shape = ParkSmartShapes.small,
                color = PrimaryAccent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, PrimaryAccent.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = PrimaryAccent,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "ADMIN SESSION",
                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = PrimaryAccent
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(ParkSmartSpacing.xxl))

        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(ElevatedSurface)
                .border(1.5.dp, PrimaryAccent.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.AdminPanelSettings,
                contentDescription = "Administrator Portal",
                tint = PrimaryAccent,
                modifier = Modifier.size(36.dp)
            )
        }

        Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

        Text(
            text = "Administrator Workspace Coming Soon",
            style = ParkSmartTypography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = PrimaryText,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))

        Text(
            text = "You signed in with an authorized BayPilot administrator account. Native mobile Admin Operations, CCTV monitoring, and AI Space Discovery are scheduled for later phases.",
            style = ParkSmartTypography.bodyMedium,
            color = SecondaryText,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp
        )

        Spacer(modifier = Modifier.height(ParkSmartSpacing.xl))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "SERVER-VERIFIED OPERATOR PROFILE",
                    style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = PrimaryAccent,
                    letterSpacing = 1.sp
                )
                AdminMetaRow("Operator", currentUser?.fullName ?: "Administrator")
                AdminMetaRow("Email", currentUser?.email ?: "Verified Session")
                AdminMetaRow(
                    "Verified Role",
                    "${currentUser?.role?.uppercase() ?: "ADMIN"} · #${currentUser?.id ?: "-"}"
                )
                AdminMetaRow("Customer Routing", "Blocked (Role-Isolated)")
            }
        }

        Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = ParkSmartShapes.medium,
            color = ReservedParking.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, ReservedParking.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(ParkSmartSpacing.md),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = ReservedParking,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "To protect role boundaries, administrator sessions cannot enter customer bay booking or simulation flows. Use the BayPilot Web Admin Console for facility administration today, or sign out to sign in as a customer.",
                    style = ParkSmartTypography.bodySmall,
                    color = PrimaryText,
                    lineHeight = 18.sp
                )
            }
        }

        if (!feedbackMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = ParkSmartShapes.small,
                color = if (isError) ErrorRed.copy(alpha = 0.14f) else AvailableParking.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, if (isError) ErrorRed else AvailableParking)
            ) {
                Text(
                    text = feedbackMessage ?: "",
                    style = ParkSmartTypography.bodySmall,
                    color = if (isError) ErrorRed else AvailableParking,
                    modifier = Modifier.padding(ParkSmartSpacing.md)
                )
            }
        }

        Spacer(modifier = Modifier.height(ParkSmartSpacing.xl))

        ParkSmartButton(
            text = if (isVerifying) "Re-verifying Server Session..." else "Re-verify Account Role",
            icon = Icons.Default.Refresh,
            enabled = !isVerifying,
            onClick = {
                if (isVerifying) return@ParkSmartButton
                coroutineScope.launch {
                    isVerifying = true
                    feedbackMessage = null
                    isError = false
                    when (val outcome = repository.validateAndRestoreSession()) {
                        is SessionRestoreResult.Success -> {
                            isVerifying = false
                            if (outcome.user.resolvedRole() == UserAccountRole.ADMIN) {
                                feedbackMessage = "Server confirmed active ADMIN role for ${outcome.user.email}."
                                isError = false
                            } else {
                                onRoleRevalidated(outcome.user)
                            }
                        }
                        is SessionRestoreResult.Expired,
                        is SessionRestoreResult.NoSession -> {
                            isVerifying = false
                            onSignOut()
                        }
                        is SessionRestoreResult.NetworkError -> {
                            isVerifying = false
                            isError = true
                            feedbackMessage = outcome.error
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

        ParkSmartSecondaryButton(
            text = "Sign Out",
            icon = Icons.Default.PowerSettingsNew,
            onClick = {
                repository.logout()
                onSignOut()
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun AdminMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = ParkSmartTypography.bodySmall, color = SecondaryText)
        Text(
            text = value,
            style = ParkSmartTypography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = PrimaryText
        )
    }
}
