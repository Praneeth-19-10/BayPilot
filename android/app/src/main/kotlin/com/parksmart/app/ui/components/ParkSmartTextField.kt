package com.parksmart.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.parksmart.app.ui.theme.AccentTeal
import com.parksmart.app.ui.theme.DisabledBorder
import com.parksmart.app.ui.theme.DisabledSurface
import com.parksmart.app.ui.theme.DisabledText
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.ErrorRed
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SoftTeal
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TertiaryText

/**
 * Standardized Input Field for BayPilot.
 * Uses Midnight Graphite + Platinum + Ice Teal focus ring animations & error shake/tint.
 */
@Composable
fun ParkSmartTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    leadingIcon: ImageVector? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    errorMessage: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    maxLines: Int = 1,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    shape: Shape = ParkSmartShapes.medium
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val animatedFocusBorder by animateColorAsState(
        targetValue = when {
            isError -> ErrorRed
            isFocused -> AccentTeal
            else -> SubtleBorders
        },
        animationSpec = tween(220, easing = ParkSmartMotion.FuturisticEase),
        label = "TextFieldFocusBorder"
    )
    val animatedIconTint by animateColorAsState(
        targetValue = when {
            isError -> ErrorRed
            !enabled -> DisabledText
            isFocused -> AccentTeal
            else -> SecondaryText
        },
        animationSpec = tween(200),
        label = "TextFieldIconTint"
    )
    val animatedContainer by animateColorAsState(
        targetValue = when {
            !enabled -> DisabledSurface
            isError -> Color(0xFFFEF2F2)
            isFocused -> PrimaryCardSurface
            else -> SecondaryBackground
        },
        animationSpec = tween(200),
        label = "TextFieldContainer"
    )

    Column(modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            interactionSource = interactionSource,
            enabled = enabled,
            readOnly = readOnly,
            singleLine = singleLine,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            shape = shape,
            textStyle = ParkSmartTypography.bodyLarge.copy(color = if (enabled) PrimaryText else DisabledText),
            label = if (label != null) {
                {
                    Text(
                        text = label,
                        style = ParkSmartTypography.bodyMedium,
                        color = if (isError) ErrorRed else if (isFocused) AccentTeal else SecondaryText
                    )
                }
            } else null,
            placeholder = if (placeholder != null) {
                {
                    Text(
                        text = placeholder,
                        style = ParkSmartTypography.bodyMedium,
                        color = TertiaryText
                    )
                }
            } else null,
            leadingIcon = if (leadingIcon != null) {
                {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = animatedIconTint
                    )
                }
            } else null,
            trailingIcon = trailingIcon,
            isError = isError,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = animatedContainer,
                unfocusedContainerColor = animatedContainer,
                disabledContainerColor = DisabledSurface,
                errorContainerColor = Color(0xFFFEF2F2),
                focusedBorderColor = animatedFocusBorder,
                unfocusedBorderColor = animatedFocusBorder,
                disabledBorderColor = DisabledBorder,
                errorBorderColor = ErrorRed,
                focusedTextColor = PrimaryText,
                unfocusedTextColor = PrimaryText,
                disabledTextColor = DisabledText,
                cursorColor = AccentTeal,
                errorCursorColor = ErrorRed
            )
        )

        AnimatedVisibility(
            visible = isError && !errorMessage.isNullOrBlank(),
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140))
        ) {
            Text(
                text = errorMessage ?: "",
                style = ParkSmartTypography.bodySmall,
                color = ErrorRed,
                modifier = Modifier.padding(start = ParkSmartSpacing.sm, top = ParkSmartSpacing.xs)
            )
        }
    }
}

@Preview(name = "ParkSmart TextField Preview")
@Composable
fun ParkSmartTextFieldPreview() {
    ParkSmartTheme {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            var email by remember { mutableStateOf("driver@mobility.io") }
            var password by remember { mutableStateOf("") }
            var passwordVisible by remember { mutableStateOf(false) }

            ParkSmartTextField(
                value = email,
                onValueChange = { email = it },
                label = "Driver Email",
                leadingIcon = Icons.Default.Email,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(16.dp))

            ParkSmartTextField(
                value = password,
                onValueChange = { password = it },
                label = "Password",
                leadingIcon = Icons.Default.Lock,
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = if (passwordVisible) "Hide password" else "Show password",
                            tint = SecondaryText
                        )
                    }
                },
                isError = true,
                errorMessage = "Password must be at least 8 characters",
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
