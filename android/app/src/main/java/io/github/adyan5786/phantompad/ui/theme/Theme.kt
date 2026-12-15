package io.github.adyan5786.phantompad.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.ui.DesignColors

private val DarkColorScheme = darkColorScheme(
    primary = DesignColors.Accent,
    onPrimary = DesignColors.OnAccent,
    secondary = DesignColors.SurfaceRaised,
    onSecondary = DesignColors.TextPrimary,
    tertiary = DesignColors.Outline,
    background = DesignColors.Bg,
    onBackground = DesignColors.TextPrimary,
    surface = DesignColors.Surface,
    onSurface = DesignColors.TextPrimary,
    surfaceVariant = DesignColors.SurfaceRaised,
    onSurfaceVariant = DesignColors.TextSecondary,
    outline = DesignColors.Outline,
    outlineVariant = DesignColors.Outline,
    error = DesignColors.ErrorText,
    onError = DesignColors.Bg,
)

private val PhantomPadShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(12.dp),
)

@Composable
fun PhantomPadTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        shapes = PhantomPadShapes,
        typography = Typography,
        content = content,
    )
}
