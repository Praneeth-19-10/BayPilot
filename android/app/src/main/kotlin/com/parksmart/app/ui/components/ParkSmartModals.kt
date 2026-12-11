package com.parksmart.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.HighlightBorder
import com.parksmart.app.ui.theme.ParkSmartElevation
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders

/**
 * Standardized Bottom Sheet Container with Drag Handle and Safe Window Insets
 */
@Composable
fun ParkSmartBottomSheetContainer(
    modifier: Modifier = Modifier,
    title: String? = null,
    onCloseClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        shape = ParkSmartShapes.bottomSheet,
        color = ElevatedSurface,
        border = BorderStroke(1.dp, HighlightBorder),
        shadowElevation = ParkSmartElevation.level4
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ParkSmartSpacing.lg, vertical = ParkSmartSpacing.md)
        ) {
            // Drag handle pill
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(SubtleBorders)
            )

            Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

            if (title != null || onCloseClick != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (title != null) {
                        Text(
                            text = title,
                            style = ParkSmartTypography.titleLarge,
                            color = PrimaryText
                        )
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    if (onCloseClick != null) {
                        IconButton(
                            onClick = onCloseClick,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close sheet",
                                tint = SecondaryText
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
            }

            content()
        }
    }
}

/**
 * Standardized Dialog Container for Confirmation, Vehicle Forms, and Overstay Prompts
 */
@Composable
fun ParkSmartDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    positiveButtonText: String = "Confirm",
    onPositiveClick: () -> Unit,
    negativeButtonText: String? = "Cancel",
    onNegativeClick: (() -> Unit)? = onDismissRequest,
    isPositiveDanger: Boolean = false,
    properties: DialogProperties = DialogProperties(),
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = properties
    ) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = ParkSmartShapes.large,
            color = ElevatedSurface,
            border = BorderStroke(1.dp, HighlightBorder),
            shadowElevation = ParkSmartElevation.level3
        ) {
            Column(
                modifier = Modifier.padding(ParkSmartSpacing.xl)
            ) {
                Text(
                    text = title,
                    style = ParkSmartTypography.titleLarge,
                    color = PrimaryText
                )

                Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

                content()

                Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ParkSmartSpacing.md)
                ) {
                    if (negativeButtonText != null && onNegativeClick != null) {
                        ParkSmartSecondaryButton(
                            text = negativeButtonText,
                            onClick = onNegativeClick,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (isPositiveDanger) {
                        ParkSmartDangerButton(
                            text = positiveButtonText,
                            onClick = onPositiveClick,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        ParkSmartPrimaryButton(
                            text = positiveButtonText,
                            onClick = onPositiveClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "ParkSmart Modals Preview")
@Composable
fun ParkSmartModalsPreview() {
    ParkSmartTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ParkSmartBottomSheetContainer(
                title = "Reserve Bay B1-A01",
                onCloseClick = {}
            ) {
                Text(
                    text = "Floor B1 • EV Fast Charging • 22kW AC",
                    style = ParkSmartTypography.bodyMedium,
                    color = SecondaryText
                )
                Spacer(modifier = Modifier.height(16.dp))
                ParkSmartPrimaryButton(
                    text = "Create 15-Min Hold",
                    onClick = {},
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
