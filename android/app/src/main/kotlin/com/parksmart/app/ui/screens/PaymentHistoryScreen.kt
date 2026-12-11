package com.parksmart.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.model.PaymentRecord
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartEmptyState
import com.parksmart.app.ui.components.ParkSmartErrorState
import com.parksmart.app.ui.components.SkeletonPlaceholder
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.PaymentHistoryViewModel
import com.parksmart.app.ui.viewmodel.PaymentLedgerFilter
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import com.parksmart.app.ui.viewmodel.isFailedSettlement
import com.parksmart.app.ui.viewmodel.isPendingSettlement
import com.parksmart.app.ui.viewmodel.isSettledPaid
import com.parksmart.app.ui.viewmodel.normalizedLedgerStatus
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun PaymentHistoryScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PaymentHistoryViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.loadPaymentHistory()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = PrimaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "FINANCIAL LEDGER",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryAccent,
                        letterSpacing = 1.2.sp
                    )
                    Text(
                        text = "Payment History",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = { viewModel.loadPaymentHistory() },
                enabled = !state.isLoading,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh Ledger",
                    tint = PrimaryText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 2. Read-only Gateway Disclosure
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = ParkSmartShapes.small,
            color = Color(0xFFFFFBEB),
            border = BorderStroke(1.dp, ReservedParking.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = ReservedParking,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Read-only ledger synced from backend records. Online Razorpay collection remains paused.",
                    fontSize = 11.sp,
                    color = PrimaryText,
                    lineHeight = 15.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 3. Filter Pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PaymentLedgerFilter.entries.forEach { filter ->
                val isSelected = state.selectedFilter == filter
                val count = when (filter) {
                    PaymentLedgerFilter.ALL -> state.records.size
                    PaymentLedgerFilter.PAID -> state.records.count { it.isSettledPaid }
                    PaymentLedgerFilter.PENDING -> state.records.count { it.isPendingSettlement }
                    PaymentLedgerFilter.FAILED -> state.records.count { it.isFailedSettlement }
                }
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(role = Role.Tab) { viewModel.selectFilter(filter) },
                    shape = RoundedCornerShape(18.dp),
                    color = if (isSelected) PrimaryAccent.copy(alpha = 0.18f) else ElevatedSurface,
                    border = BorderStroke(1.dp, if (isSelected) PrimaryAccent else SubtleBorders)
                ) {
                    Text(
                        text = "${filter.label} ($count)",
                        fontSize = 11.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) PrimaryAccent else SecondaryText,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 4. Ledger Content
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when {
                state.isLoading && state.records.isEmpty() -> {
                    items(3) {
                        SkeletonPlaceholder(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(112.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                    }
                }
                state.errorMessage != null && state.records.isEmpty() -> {
                    item {
                        ParkSmartErrorState(
                            title = "Ledger Unavailable",
                            message = state.errorMessage ?: "Could not load payment history.",
                            onRetry = { viewModel.loadPaymentHistory() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                state.filteredRecords.isEmpty() -> {
                    item {
                        val emptyTitle = if (state.records.isEmpty()) {
                            "No Payment Records Yet"
                        } else {
                            "No ${state.selectedFilter.label} Records"
                        }
                        val emptyDesc = if (state.records.isEmpty()) {
                            "Authoritative payment transactions linked to your reservations and parking sessions will appear here."
                        } else {
                            "No transactions in your account ledger match '${state.selectedFilter.label}'."
                        }
                        ParkSmartEmptyState(
                            title = emptyTitle,
                            description = emptyDesc,
                            actionText = if (state.selectedFilter != PaymentLedgerFilter.ALL) "Show All" else "Refresh Ledger",
                            onActionClick = {
                                if (state.selectedFilter != PaymentLedgerFilter.ALL) {
                                    viewModel.selectFilter(PaymentLedgerFilter.ALL)
                                } else {
                                    viewModel.loadPaymentHistory()
                                }
                            },
                            icon = Icons.Default.ReceiptLong,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                else -> {
                    if (state.errorMessage != null) {
                        item {
                            Surface(
                                shape = ParkSmartShapes.small,
                                color = OccupiedParking.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, OccupiedParking)
                            ) {
                                Text(
                                    text = state.errorMessage ?: "",
                                    fontSize = 11.sp,
                                    color = PrimaryText,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }

                    items(state.filteredRecords, key = { it.id }) { record ->
                        PaymentLedgerCard(record = record)
                    }
                }
            }
        }
    }
}

@Composable
private fun PaymentLedgerCard(record: PaymentRecord) {
    val (statusColor, statusLabel, statusIcon) = when {
        record.isSettledPaid -> Triple(AvailableParking, record.normalizedLedgerStatus, Icons.Default.CheckCircle)
        record.isPendingSettlement -> Triple(ReservedParking, record.normalizedLedgerStatus, Icons.Default.HourglassBottom)
        else -> Triple(OccupiedParking, record.normalizedLedgerStatus.ifBlank { "FAILED" }, Icons.Default.ErrorOutline)
    }

    val purposeLabel = when (record.paymentPurpose.trim().uppercase()) {
        "INITIAL_RESERVATION" -> "Reservation Booking"
        "OVERSTAY_PENALTY" -> "Overstay Settlement"
        else -> record.paymentPurpose.replace('_', ' ')
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = purposeLabel,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                    Text(
                        text = formatPaymentTimestamp(record.paymentTime ?: record.createdAt),
                        fontSize = 11.sp,
                        color = SecondaryText
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatInrAmount(record.amount, record.currency),
                        style = TabularNumberStyle.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryText
                        )
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = statusColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = statusLabel,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = SubtleBorders)

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                LedgerDetailRow("Transaction Ref", record.paymentReference.ifBlank { "Unavailable" })
                record.reservationCode?.takeIf { it.isNotBlank() }?.let { code ->
                    LedgerDetailRow("Reservation", code)
                } ?: record.reservationId?.let { id ->
                    LedgerDetailRow("Reservation ID", "#$id")
                }
                LedgerDetailRow("Method / Gateway", record.gateway.ifBlank { "N/A" })
                record.gatewayPaymentId?.takeIf { it.isNotBlank() }?.let { gwPay ->
                    LedgerDetailRow("Gateway ID", gwPay)
                }
                record.gatewayOrderId?.takeIf { it.isNotBlank() }?.let { orderId ->
                    LedgerDetailRow("Order ID", orderId)
                }
            }
        }
    }
}

@Composable
private fun LedgerDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, fontSize = 11.sp, color = SecondaryText)
        Text(
            text = value,
            style = TabularNumberStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PrimaryText),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun formatInrAmount(amount: Double, currency: String = "INR"): String {
    val formatter = NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return if (currency.equals("INR", ignoreCase = true)) {
        formatter.format(amount)
    } else {
        "$currency ${String.format(Locale.US, "%.2f", amount)}"
    }
}

internal fun formatPaymentTimestamp(iso: String?): String {
    if (iso.isNullOrBlank()) return "Pending timestamp"
    val trimmed = iso.trim()
    val instant = runCatching { Instant.parse(trimmed) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
        ?: runCatching {
            LocalDateTime.parse(trimmed.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                .toInstant(ZoneOffset.UTC)
        }.getOrNull()
        ?: return trimmed

    val outFmt = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.US)
        .withZone(ZoneId.systemDefault())
    return outFmt.format(instant)
}
