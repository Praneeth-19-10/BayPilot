package com.parksmart.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Accessible
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.parksmart.app.data.model.Floor
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.DisabledText
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle

/**
 * Enterprise Automotive Floor Selector Component.
 * Presents verified multi-level deck capacity with real-time slot breakdowns,
 * selected floor emphasis, and responsive card layouts.
 */
@Composable
fun FloorSelector(
    floors: List<Floor>,
    selectedFloorId: Int?,
    onFloorSelected: (Floor) -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ParkSmartSpacing.sm)
    ) {
        if (isLoading && floors.isEmpty()) {
            repeat(3) {
                ParkSmartCard(
                    modifier = Modifier.fillMaxWidth(),
                    backgroundColor = ElevatedSurface
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(ParkSmartSpacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(ParkSmartShapes.small)
                                .background(SecondaryBackground)
                        )
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(width = 120.dp, height = 16.dp)
                                    .clip(ParkSmartShapes.extraSmall)
                                    .background(SecondaryBackground)
                            )
                            Spacer(modifier = Modifier.height(ParkSmartSpacing.xs))
                            Box(
                                modifier = Modifier
                                    .size(width = 80.dp, height = 12.dp)
                                    .clip(ParkSmartShapes.extraSmall)
                                    .background(SecondaryBackground)
                            )
                        }
                    }
                }
            }
        } else if (floors.isEmpty()) {
            ParkSmartCard(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = ElevatedSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(ParkSmartSpacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null,
                        tint = SecondaryText,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))
                    Text(
                        text = "No parking deck levels available for this facility.",
                        style = ParkSmartTypography.bodyMedium,
                        color = SecondaryText
                    )
                }
            }
        } else {
            floors.forEach { floor ->
                val isSelected = selectedFloorId == floor.id
                FloorItemCard(
                    floor = floor,
                    isSelected = isSelected,
                    onClick = { onFloorSelected(floor) }
                )
            }
        }
    }
}

@Composable
fun FloorItemCard(
    floor: Floor,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) PrimaryAccent else SubtleBorders,
        label = "floor_border"
    )
    val containerColor by animateColorAsState(
        targetValue = if (isSelected) PrimaryCardSurface else ElevatedSurface,
        label = "floor_container"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(ParkSmartShapes.medium)
            .background(containerColor)
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = borderColor,
                shape = ParkSmartShapes.medium
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(ParkSmartSpacing.md)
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
                // Floor Code Badge
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(ParkSmartShapes.small)
                        .background(if (isSelected) PrimaryAccent.copy(alpha = 0.15f) else SecondaryBackground)
                        .border(
                            1.dp,
                            if (isSelected) PrimaryAccent else SubtleBorders,
                            ParkSmartShapes.small
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = floor.floorCode,
                        style = ParkSmartTypography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (isSelected) PrimaryAccent else PrimaryText
                    )
                }

                Spacer(modifier = Modifier.width(ParkSmartSpacing.md))

                // Floor Name and Availability
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = floor.floorName,
                        style = ParkSmartTypography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${floor.availableSlots} of ${floor.totalSlots} spots free",
                            style = TabularNumberStyle.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (floor.availableSlots > 0) AvailableParking else OccupiedParking
                            )
                        )
                        if (floor.evSlots > 0) {
                            Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.ElectricCar,
                                    contentDescription = "EV Slots",
                                    tint = PrimaryAccent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = "${floor.evSlots} EV",
                                    style = TabularNumberStyle.copy(
                                        fontSize = 11.sp,
                                        color = SecondaryText
                                    )
                                )
                            }
                        }
                        if (floor.accessibleSlots > 0) {
                            Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Accessible,
                                    contentDescription = "Accessible Slots",
                                    tint = AvailableParking,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = "${floor.accessibleSlots}",
                                    style = TabularNumberStyle.copy(
                                        fontSize = 11.sp,
                                        color = SecondaryText
                                    )
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))

            // Selection indicator or Navigation affordance
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(PrimaryAccent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected Deck",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Select Deck",
                    tint = DisabledText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
