package com.parksmart.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.parksmart.app.data.model.ASIA_KOLKATA_ZONE
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.formatDateIst
import com.parksmart.app.data.model.formatDurationHuman
import com.parksmart.app.data.model.formatTimeIst
import com.parksmart.app.data.model.parseIsoInstantSafe
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Screen 3: Reservation Confirmed full-screen view matching the right reference screen.
 * Displays authoritative backend confirmation metadata, high-contrast FastPass QR & My Bookings actions,
 * and strictly enforces FastPass QR payment/confirmation authorization.
 */
@Composable
fun ReservationSuccessScreen(
    booking: Booking,
    zoneLabel: String?,
    isCancelling: Boolean,
    onViewFastPass: (String) -> Unit,
    onGoToMyBookings: () -> Unit,
    onCancelHold: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var qrAuthNotice by remember(booking.id) { mutableStateOf<String?>(null) }
    val startInstant = remember(booking.startTimeIso, booking.startTime) {
        parseIsoInstantSafe(booking.startTimeIso) ?: parseIsoInstantSafe(booking.startTime)
    }
    val endInstant = remember(booking.endTimeIso, booking.endTime) {
        parseIsoInstantSafe(booking.endTimeIso) ?: parseIsoInstantSafe(booking.endTime)
    }

    val dateDisplay = remember(startInstant, booking.startTime) {
        startInstant?.atZone(ASIA_KOLKATA_ZONE)?.toLocalDate()?.let { formatDateIst(it) }
            ?: booking.startTime.substringBefore(",")
    }
    val timeWindowDisplay = remember(startInstant, endInstant, booking.durationHours, booking.startTime, booking.endTime) {
        val durLabel = formatDurationHuman((booking.durationHours * 60.0).roundToInt().coerceAtLeast(30))
        if (startInstant != null && endInstant != null) {
            val s = formatTimeIst(startInstant.atZone(ASIA_KOLKATA_ZONE))
            val e = formatTimeIst(endInstant.atZone(ASIA_KOLKATA_ZONE))
            "$s – $e ($durLabel)"
        } else {
            "${booking.startTime} – ${booking.endTime} ($durLabel)"
        }
    }

    val floorZoneDisplay = remember(booking.floorCode, zoneLabel) {
        if (!zoneLabel.isNullOrBlank()) "${booking.floorCode} · $zoneLabel" else booking.floorCode
    }

    BackHandler { onDismiss() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ParkingRefTokens.CanvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        // Top Close Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close Confirmation",
                    tint = ParkingRefTokens.PrimaryText,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            // Refined animated emerald checkmark reveal (drawn cleanly along path)
            val reducedMotionSucc = rememberReducedMotionEnabled()
            val badgeScale = remember(booking.id) { Animatable(if (reducedMotionSucc) 1f else 0.55f) }
            val checkProgress = remember(booking.id) { Animatable(if (reducedMotionSucc) 1f else 0f) }
            val haloExpand = remember(booking.id) { Animatable(if (reducedMotionSucc) 1f else 0f) }

            LaunchedEffect(booking.id, reducedMotionSucc) {
                if (reducedMotionSucc) return@LaunchedEffect
                launch {
                    badgeScale.animateTo(1f, ParkSmartMotion.CornerPopSpring)
                }
                launch {
                    delay(120)
                    checkProgress.animateTo(1f, tween(340, easing = ParkSmartMotion.FuturisticEase))
                }
                launch {
                    delay(80)
                    haloExpand.animateTo(1f, tween(550, easing = ParkSmartMotion.FuturisticEase))
                }
            }

            Box(
                modifier = Modifier.size(72.dp),
                contentAlignment = Alignment.Center
            ) {
                if (haloExpand.value in 0.02f..0.98f) {
                    val h = haloExpand.value
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .graphicsLayer {
                                val sc = 1f + h * 0.42f
                                scaleX = sc
                                scaleY = sc
                                alpha = (1f - h) * 0.35f
                            }
                            .clip(CircleShape)
                            .background(ParkingRefTokens.AvailableGreen)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .graphicsLayer {
                            scaleX = badgeScale.value
                            scaleY = badgeScale.value
                        }
                        .clip(CircleShape)
                        .background(ParkingRefTokens.AvailableGreen)
                        .semantics { contentDescription = "Confirmed" },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(28.dp)) {
                        val t = checkProgress.value.coerceIn(0f, 1f)
                        val p1 = Offset(size.width * 0.18f, size.height * 0.52f)
                        val p2 = Offset(size.width * 0.42f, size.height * 0.74f)
                        val p3 = Offset(size.width * 0.84f, size.height * 0.28f)
                        val leg1 = (t / 0.42f).coerceIn(0f, 1f)
                        val leg2 = ((t - 0.42f) / 0.58f).coerceIn(0f, 1f)
                        val path = Path().apply {
                            moveTo(p1.x, p1.y)
                            if (leg1 > 0f) {
                                lineTo(
                                    p1.x + (p2.x - p1.x) * leg1,
                                    p1.y + (p2.y - p1.y) * leg1
                                )
                            }
                            if (leg2 > 0f) {
                                lineTo(
                                    p2.x + (p3.x - p2.x) * leg2,
                                    p2.y + (p3.y - p2.y) * leg2
                                )
                            }
                        }
                        drawPath(
                            path = path,
                            color = ParkingRefTokens.PrimaryActionFg,
                            style = Stroke(width = 6.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Reservation Confirmed",
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                color = ParkingRefTokens.PrimaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.bayPilotStaggerEntrance(index = 1)
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = if (booking.hasAuthorizedQrPass) {
                    "Your parking space has been reserved."
                } else {
                    "Your parking space hold (${booking.reservationCode}) has been reserved."
                },
                fontSize = 13.5.sp,
                color = ParkingRefTokens.SecondaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.bayPilotStaggerEntrance(index = 2)
            )

            Spacer(modifier = Modifier.height(22.dp))

            // Structured Single Summary Card with Ticket Reveal
            Surface(
                modifier = Modifier
                    .bayPilotStaggerEntrance(index = 3)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ConfirmationDetailRow(
                        icon = Icons.Default.LocationOn,
                        text = booking.mallName
                    )
                    HorizontalDivider(color = ParkingRefTokens.DividerLine, thickness = 1.dp)

                    ConfirmationDetailRow(
                        icon = Icons.Default.Layers,
                        text = floorZoneDisplay
                    )
                    HorizontalDivider(color = ParkingRefTokens.DividerLine, thickness = 1.dp)

                    ConfirmationDetailRow(
                        icon = Icons.Default.DirectionsCar,
                        text = "${booking.slotCode} · ${booking.vehiclePlate}"
                    )
                    HorizontalDivider(color = ParkingRefTokens.DividerLine, thickness = 1.dp)

                    ConfirmationDetailRow(
                        icon = Icons.Default.CalendarToday,
                        text = dateDisplay
                    )
                    HorizontalDivider(color = ParkingRefTokens.DividerLine, thickness = 1.dp)

                    ConfirmationDetailRow(
                        icon = Icons.Default.Schedule,
                        text = timeWindowDisplay
                    )
                    HorizontalDivider(color = ParkingRefTokens.DividerLine, thickness = 1.dp)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                contentDescription = null,
                                tint = ParkingRefTokens.SecondaryText,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Estimated charge",
                                fontSize = 14.sp,
                                color = ParkingRefTokens.SecondaryText
                            )
                        }
                        Text(
                            text = formatRefCurrency(booking.totalAmount),
                            style = TabularNumberStyle.copy(
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.PrimaryText
                            )
                        )
                    }
                }
            }

            if (!booking.hasAuthorizedQrPass) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = ParkingRefTokens.ReservedAmber,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = qrAuthNotice ?: "Payment pending · FastPass QR unlocks once payment clears",
                                fontSize = 11.5.sp,
                                color = ParkingRefTokens.SecondaryText
                            )
                        }
                        booking.expiresAt?.let { exp ->
                            Spacer(modifier = Modifier.width(8.dp))
                            CountdownTimerText(expiresAtIso = exp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
        }

        // Bottom Two Actions matching reference with guaranteed crisp contrast
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) {
                        if (booking.hasAuthorizedQrPass) {
                            onViewFastPass(booking.qrToken)
                        } else {
                            qrAuthNotice = "FastPass QR is only issued after backend payment confirmation (${booking.effectiveStatus})."
                        }
                    },
                shape = RoundedCornerShape(12.dp),
                color = ParkingRefTokens.PrimaryActionBg
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.QrCode2,
                        contentDescription = null,
                        tint = ParkingRefTokens.PrimaryActionFg,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "View FastPass (QR)",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryActionFg
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onGoToMyBookings),
                shape = RoundedCornerShape(12.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Go to My Bookings",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = ParkingRefTokens.PrimaryText
                    )
                }
            }

            if (booking.isHold && !booking.isExpired) {
                TextButton(
                    onClick = onCancelHold,
                    enabled = !isCancelling,
                    modifier = Modifier.height(34.dp)
                ) {
                    Text(
                        text = if (isCancelling) "Cancelling Hold..." else "Cancel Hold",
                        fontSize = 13.sp,
                        color = ParkingRefTokens.SecondaryText
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfirmationDetailRow(
    icon: ImageVector,
    text: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ParkingRefTokens.SecondaryText,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = ParkingRefTokens.PrimaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatRefCurrency(amount: Double): String {
    val rounded = (amount * 100.0).roundToInt() / 100.0
    return if (rounded % 1.0 == 0.0) {
        "₹${rounded.toInt()}"
    } else {
        String.format(Locale.US, "₹%.2f", rounded)
    }
}
