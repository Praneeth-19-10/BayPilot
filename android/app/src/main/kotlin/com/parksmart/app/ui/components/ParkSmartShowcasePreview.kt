package com.parksmart.app.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.ErrorRed
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.SuccessGreen
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.theme.WarningAmber

/**
 * Milestone 2E Phase 1: Comprehensive Design System Showcase Preview
 * Renders all centralized tokens, core controls, states, and containers in a single view.
 */
@Preview(name = "ParkSmart Design System Showcase", showBackground = true, backgroundColor = 0xFF080B12, heightDp = 1800)
@Composable
fun ParkSmartDesignSystemShowcasePreview() {
    ParkSmartTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MainBackground
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(ParkSmartSpacing.base),
                verticalArrangement = Arrangement.spacedBy(ParkSmartSpacing.xl)
            ) {
                // Header
                Column {
                    Text(
                        text = "ParkSmart Design System",
                        style = ParkSmartTypography.headlineLarge,
                        color = PrimaryText
                    )
                    Text(
                        text = "Enterprise Automotive / Dark Mobility UI Tokens & Components",
                        style = ParkSmartTypography.bodyMedium,
                        color = SecondaryText
                    )
                }

                // 1. Color Tokens
                ParkSmartSectionHeader(title = "1. Color Tokens Palette")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ColorSwatch(color = PrimaryAccent, label = "Cyan")
                    ColorSwatch(color = SecondaryAccent, label = "Indigo")
                    ColorSwatch(color = AvailableParking, label = "Available")
                    ColorSwatch(color = OccupiedParking, label = "Occupied")
                    ColorSwatch(color = ReservedParking, label = "Reserved")
                }

                // 2. Typography Scale
                ParkSmartSectionHeader(title = "2. Typography Scale")
                ParkSmartCard(modifier = Modifier.fillMaxWidth()) {
                    Text(text = "Display Large (32sp)", style = ParkSmartTypography.displayLarge)
                    Text(text = "Headline Medium (20sp)", style = ParkSmartTypography.headlineMedium)
                    Text(text = "Title Large (16sp)", style = ParkSmartTypography.titleLarge)
                    Text(text = "Body Large (15sp)", style = ParkSmartTypography.bodyLarge)
                    Text(text = "Body Medium (13sp)", style = ParkSmartTypography.bodyMedium)
                    Text(text = "Label Small (10sp)", style = ParkSmartTypography.labelSmall)
                    Text(text = "Tabular Numerals: ₹80.00 / 00:14:59", style = TabularNumberStyle, color = PrimaryAccent)
                }

                // 3. Buttons Suite
                ParkSmartSectionHeader(title = "3. Buttons Suite")
                Column(verticalArrangement = Arrangement.spacedBy(ParkSmartSpacing.md)) {
                    ParkSmartPrimaryButton(
                        text = "Primary Button (Confirm Hold)",
                        onClick = {},
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ParkSmartSpacing.md)
                    ) {
                        ParkSmartPrimaryButton(
                            text = "Loading",
                            onClick = {},
                            loading = true,
                            modifier = Modifier.weight(1f)
                        )
                        ParkSmartPrimaryButton(
                            text = "Disabled",
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    ParkSmartSecondaryButton(
                        text = "Secondary Button (View Layout)",
                        onClick = {},
                        modifier = Modifier.fillMaxWidth()
                    )
                    ParkSmartDangerButton(
                        text = "Danger Button (Cancel Hold)",
                        onClick = {},
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // 4. Input Fields
                ParkSmartSectionHeader(title = "4. Inputs & Validation")
                var sampleText by remember { mutableStateOf("KA 03 MH 4921") }
                ParkSmartTextField(
                    value = sampleText,
                    onValueChange = { sampleText = it },
                    label = "Vehicle Registration Plate",
                    leadingIcon = Icons.Default.DirectionsCar,
                    modifier = Modifier.fillMaxWidth()
                )

                ParkSmartTextField(
                    value = "invalid-email",
                    onValueChange = {},
                    label = "Account Email",
                    leadingIcon = Icons.Default.Email,
                    isError = true,
                    errorMessage = "Please enter a valid driver email address",
                    modifier = Modifier.fillMaxWidth()
                )

                // 5. Status Badges
                ParkSmartSectionHeader(title = "5. Status Badges")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ParkSmartSpacing.sm)
                ) {
                    ParkSmartStatusBadge(status = ParkSmartStatusType.AVAILABLE)
                    ParkSmartStatusBadge(status = ParkSmartStatusType.OCCUPIED)
                    ParkSmartStatusBadge(status = ParkSmartStatusType.RESERVED)
                    ParkSmartStatusBadge(status = ParkSmartStatusType.ACTIVE, isPulsing = true)
                }

                // 6. Cards and Surfaces
                ParkSmartSectionHeader(title = "6. Surfaces & Cards")
                ParkSmartCard(modifier = Modifier.fillMaxWidth()) {
                    Text(text = "Standard Card Surface", style = ParkSmartTypography.titleMedium, color = PrimaryText)
                    Text(text = "14dp rounded corner, 1dp subtle border, 16dp base padding.", style = ParkSmartTypography.bodySmall, color = SecondaryText)
                }

                ParkSmartElevatedCard(modifier = Modifier.fillMaxWidth(), onClick = {}) {
                    Text(text = "Interactive Elevated Card", style = ParkSmartTypography.titleMedium, color = PrimaryText)
                    Text(text = "Highlight border on elevated surface with tactile ripple.", style = ParkSmartTypography.bodySmall, color = SecondaryText)
                }

                // 7. States & Skeletons
                ParkSmartSectionHeader(title = "7. States & Skeletons")
                ParkSmartOfflineBanner(onReconnectClick = {})

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ParkSmartSpacing.sm)
                ) {
                    ParkSmartShimmerBox(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    )
                    ParkSmartShimmerBox(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    )
                }

                ParkSmartEmptyState(
                    title = "No Active Bookings",
                    description = "Your active holds and parking passes will appear here.",
                    actionText = "Find Parking",
                    onActionClick = {}
                )

                // 8. Modals / Bottom Sheet Styling
                ParkSmartSectionHeader(title = "8. Modal & Bottom Sheet Containers")
                ParkSmartBottomSheetContainer(
                    title = "Selected Bay: B1-A01",
                    onCloseClick = {}
                ) {
                    Text(text = "Duration: 2 Hours • Fast EV Charging • ₹80.00", style = ParkSmartTypography.bodyMedium, color = SecondaryText)
                    Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
                    ParkSmartPrimaryButton(
                        text = "Create 15-Min Hold",
                        onClick = {},
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorSwatch(
    color: Color,
    label: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, SubtleBorders, CircleShape)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = ParkSmartTypography.labelSmall,
            color = SecondaryText
        )
    }
}
