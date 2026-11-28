package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val MatrixColorScheme = darkColorScheme(
    primary = MatrixGreen,
    onPrimary = TerminalBlack,
    primaryContainer = MatrixGreenDim,
    onPrimaryContainer = MatrixGreenBright,
    secondary = IndigoHeader,
    onSecondary = PureWhite,
    secondaryContainer = ActionBlue,
    onSecondaryContainer = PureWhite,
    tertiary = ActionAmber,
    onTertiary = TerminalBlack,
    background = TerminalBlack,
    onBackground = MatrixGreen,
    surface = TerminalSurface,
    onSurface = MatrixGreen,
    surfaceVariant = TerminalSurfaceElevated,
    onSurfaceVariant = MatrixGreenMuted,
    outline = MatrixGreenBorder,
    outlineVariant = MatrixGreenDim,
    error = ActionRed,
    onError = PureWhite
)

val MatrixShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(16.dp)
)

@Composable
fun WebMatrixTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = MatrixColorScheme,
        typography = AppTypography,
        shapes = MatrixShapes,
        content = content
    )
}
