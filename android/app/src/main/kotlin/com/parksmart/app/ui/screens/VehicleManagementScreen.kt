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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartButton
import com.parksmart.app.ui.components.SkeletonPlaceholder
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.VehicleViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory

@Composable
fun VehicleManagementScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VehicleViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsState()

    var showAddDialog by remember { mutableStateOf(false) }
    var vehicleToEdit by remember { mutableStateOf<Vehicle?>(null) }
    var vehicleToDelete by remember { mutableStateOf<Vehicle?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // 1. Fixed Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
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
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = PrimaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Text(
                        text = "VEHICLE FLEET",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryAccent,
                        letterSpacing = 1.2.sp
                    )
                    Text(
                        text = "Vehicle Management",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { viewModel.loadVehicles() },
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh vehicles",
                        tint = PrimaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(
                    onClick = {
                        viewModel.clearMessages()
                        showAddDialog = true
                    },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(PrimaryAccent)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add Vehicle",
                        tint = MainBackground,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // 2. Scrollable Content
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.errorMessage != null) {
                item {
                    VehicleAlertBanner(
                        text = state.errorMessage ?: "",
                        isError = true,
                        onDismiss = { viewModel.clearMessages() }
                    )
                }
            }

            if (state.successMessage != null) {
                item {
                    VehicleAlertBanner(
                        text = state.successMessage ?: "",
                        isError = false,
                        onDismiss = { viewModel.clearMessages() }
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "REGISTERED VEHICLES (${state.vehicles.size})",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 1.2.sp
                    )
                    if (state.vehicles.any { it.isDefault }) {
                        Text(
                            text = "Default Active",
                            fontSize = 11.sp,
                            color = AvailableParking,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (state.isLoading && state.vehicles.isEmpty()) {
                item {
                    SkeletonPlaceholder(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                }
            } else if (state.vehicles.isEmpty()) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.DirectionsCar,
                                contentDescription = null,
                                tint = SecondaryText,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No Vehicles Registered",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Add a vehicle registration plate to select it during bay reservations.",
                                fontSize = 12.sp,
                                color = SecondaryText,
                                lineHeight = 17.sp
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            ParkSmartButton(
                                text = "Add First Vehicle",
                                onClick = {
                                    viewModel.clearMessages()
                                    showAddDialog = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            } else {
                items(state.vehicles, key = { it.id }) { vehicle ->
                    VehicleDetailCard(
                        vehicle = vehicle,
                        isSubmitting = state.isSubmitting,
                        onEdit = {
                            viewModel.clearMessages()
                            vehicleToEdit = vehicle
                        },
                        onDelete = {
                            viewModel.clearMessages()
                            vehicleToDelete = vehicle
                        },
                        onSetDefault = { viewModel.setDefault(vehicle) }
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddEditVehicleDialog(
            isEdit = false,
            initialVehicle = null,
            isSubmitting = state.isSubmitting,
            serverError = state.errorMessage,
            onDismiss = {
                viewModel.clearMessages()
                showAddDialog = false
            },
            onConfirm = { plate, type, make, model, color, isDefault ->
                viewModel.addVehicle(plate, type, make, model, color, isDefault) { ok ->
                    if (ok) showAddDialog = false
                }
            }
        )
    }

    vehicleToEdit?.let { v ->
        AddEditVehicleDialog(
            isEdit = true,
            initialVehicle = v,
            isSubmitting = state.isSubmitting,
            serverError = state.errorMessage,
            onDismiss = {
                viewModel.clearMessages()
                vehicleToEdit = null
            },
            onConfirm = { _, type, make, model, color, isDefault ->
                viewModel.updateVehicle(v.id, type, make, model, color, isDefault) { ok ->
                    if (ok) vehicleToEdit = null
                }
            }
        )
    }

    vehicleToDelete?.let { v ->
        AlertDialog(
            onDismissRequest = { if (!state.isSubmitting) vehicleToDelete = null },
            containerColor = ElevatedSurface,
            title = {
                Text(
                    text = "Remove Vehicle?",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
                )
            },
            text = {
                val desc = v.displayMakeModel.ifBlank { "registered vehicle" }
                Text(
                    text = "Remove ${v.licensePlate} ($desc)? Deletion is rejected if linked to an active booking or parking session.",
                    fontSize = 13.sp,
                    color = SecondaryText,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !state.isSubmitting,
                    onClick = {
                        viewModel.deleteVehicle(v.id) {
                            vehicleToDelete = null
                        }
                    }
                ) {
                    Text(
                        text = if (state.isSubmitting) "Removing..." else "Delete",
                        color = OccupiedParking,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !state.isSubmitting,
                    onClick = { vehicleToDelete = null }
                ) {
                    Text(text = "Cancel", color = SecondaryText)
                }
            }
        )
    }
}

@Composable
private fun VehicleAlertBanner(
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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isError) Icons.Default.Warning else Icons.Default.Check,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = text,
                    fontSize = 12.sp,
                    color = PrimaryText,
                    fontWeight = FontWeight.Medium
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(26.dp)
            ) {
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
fun VehicleDetailCard(
    vehicle: Vehicle,
    isSubmitting: Boolean = false,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSetDefault: () -> Unit,
    modifier: Modifier = Modifier
) {
    val typeIcon = when (vehicle.type.uppercase()) {
        "EV" -> Icons.Default.ElectricCar
        "MOTORCYCLE" -> Icons.Default.TwoWheeler
        else -> Icons.Default.DirectionsCar
    }

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        borderGlow = vehicle.isDefault
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (vehicle.isDefault) AvailableParking.copy(alpha = 0.16f) else PrimaryAccent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = typeIcon,
                            contentDescription = "${vehicle.type} vehicle",
                            tint = if (vehicle.isDefault) AvailableParking else PrimaryAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = vehicle.licensePlate,
                                style = TabularNumberStyle.copy(
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryText,
                                    letterSpacing = 0.8.sp
                                )
                            )
                            if (vehicle.isDefault) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(AvailableParking.copy(alpha = 0.2f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "DEFAULT",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AvailableParking
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        val meta = listOfNotNull(
                            vehicle.displayMakeModel.takeIf { it.isNotBlank() },
                            vehicle.color?.takeIf { it.isNotBlank() }
                        ).joinToString(" · ")
                        Text(
                            text = if (meta.isNotBlank()) meta else "Registered ${vehicle.type.lowercase()} vehicle",
                            fontSize = 12.sp,
                            color = SecondaryText
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = vehicle.type.uppercase(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryAccent
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!vehicle.isDefault) {
                    TextButton(
                        enabled = !isSubmitting,
                        onClick = onSetDefault
                    ) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = ReservedParking,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Set as Default",
                            fontSize = 12.sp,
                            color = ReservedParking,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                }

                IconButton(
                    enabled = !isSubmitting,
                    onClick = onEdit,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(0.8.dp, SubtleBorders, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit ${vehicle.licensePlate}",
                        tint = PrimaryText,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(
                    enabled = !isSubmitting,
                    onClick = onDelete,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(0.8.dp, SubtleBorders, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete ${vehicle.licensePlate}",
                        tint = OccupiedParking,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun AddEditVehicleDialog(
    isEdit: Boolean,
    initialVehicle: Vehicle?,
    isSubmitting: Boolean = false,
    serverError: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (plate: String, type: String, make: String?, model: String?, color: String?, isDefault: Boolean) -> Unit
) {
    var plate by remember(initialVehicle) { mutableStateOf(initialVehicle?.licensePlate ?: "") }
    var vehicleType by remember(initialVehicle) { mutableStateOf(initialVehicle?.type?.lowercase() ?: "car") }
    var make by remember(initialVehicle) { mutableStateOf(initialVehicle?.make ?: "") }
    var model by remember(initialVehicle) { mutableStateOf(initialVehicle?.modelName ?: "") }
    var color by remember(initialVehicle) { mutableStateOf(initialVehicle?.color ?: "") }
    var isDefault by remember(initialVehicle) { mutableStateOf(initialVehicle?.isDefault ?: false) }
    var plateValidationError by remember { mutableStateOf<String?>(null) }

    val vehicleTypes = listOf("car", "ev", "suv", "motorcycle")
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
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        containerColor = ElevatedSurface,
        title = {
            Text(
                text = if (isEdit) "Edit Vehicle Details" else "Register Vehicle",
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
                val activeError = plateValidationError ?: serverError
                if (activeError != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(OccupiedParking.copy(alpha = 0.14f))
                            .border(1.dp, OccupiedParking, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = activeError,
                            fontSize = 11.5.sp,
                            color = PrimaryText
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (!isEdit) {
                    OutlinedTextField(
                        value = plate,
                        onValueChange = { raw ->
                            plate = raw.uppercase()
                            plateValidationError = null
                        },
                        isError = plateValidationError != null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            keyboardType = KeyboardType.Ascii
                        ),
                        label = { Text("Registration Plate (e.g. KA-01-MJ-5020)") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Formatted automatically on save (4–15 letters & numbers).",
                        fontSize = 10.5.sp,
                        color = SecondaryText
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(PrimaryCardSurface)
                            .border(1.dp, SubtleBorders, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = initialVehicle?.licensePlate ?: "",
                            style = TabularNumberStyle.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryAccent
                            )
                        )
                        Text(
                            text = "Plate locked after creation",
                            fontSize = 10.5.sp,
                            color = SecondaryText
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                Text(
                    text = "VEHICLE TYPE",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = SecondaryText,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    vehicleTypes.forEach { type ->
                        val isSelected = vehicleType.equals(type, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) PrimaryAccent else PrimaryCardSurface)
                                .border(
                                    1.dp,
                                    if (isSelected) PrimaryAccent else SubtleBorders,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable(enabled = !isSubmitting) { vehicleType = type }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = type.uppercase(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) MainBackground else PrimaryText
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = make,
                    onValueChange = { make = it },
                    singleLine = true,
                    label = { Text("Make (e.g. Tata, Hyundai)") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    singleLine = true,
                    label = { Text("Model (e.g. Nexon EV, Creta)") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = color,
                    onValueChange = { color = it },
                    singleLine = true,
                    label = { Text("Colour (e.g. White, Black)") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Set as Default Vehicle",
                        fontSize = 13.sp,
                        color = PrimaryText,
                        fontWeight = FontWeight.Medium
                    )
                    Switch(
                        checked = isDefault,
                        enabled = !isSubmitting,
                        onCheckedChange = { isDefault = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = PrimaryAccent,
                            uncheckedThumbColor = SecondaryText,
                            uncheckedTrackColor = ElevatedSurface
                        )
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSubmitting,
                onClick = {
                    if (!isEdit) {
                        val normalized = VehicleViewModel.normalizeRegistrationPlate(plate)
                        val err = VehicleViewModel.validateRegistrationPlate(normalized)
                        if (err != null) {
                            plateValidationError = err
                            return@TextButton
                        }
                        plate = normalized
                        onConfirm(
                            normalized,
                            vehicleType,
                            make.trim().ifBlank { null },
                            model.trim().ifBlank { null },
                            color.trim().ifBlank { null },
                            isDefault
                        )
                    } else {
                        onConfirm(
                            plate,
                            vehicleType,
                            make.trim().ifBlank { null },
                            model.trim().ifBlank { null },
                            color.trim().ifBlank { null },
                            isDefault
                        )
                    }
                }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = PrimaryAccent,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        text = if (isEdit) "Save Changes" else "Register",
                        color = PrimaryAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSubmitting,
                onClick = onDismiss
            ) {
                Text(text = "Cancel", color = SecondaryText)
            }
        }
    )
}
