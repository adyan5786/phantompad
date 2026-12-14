package io.github.adyan5786.phantompad.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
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
)

private val LightColorScheme = lightColorScheme(
    primary = Purple40,
    secondary = PurpleGrey40,
    tertiary = Pink40

    /* Other default colors to override
    background = Color(0xFFFFFBFE),
    surface = Color(0xFFFFFBFE),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onTertiary = Color.White,
    onBackground = Color(0xFF1C1B1F),
    onSurface = Color(0xFF1C1B1F),
    */
)

@Composable
fun PhantomPadTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}