package com.example.jarvix.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val FuturisticDarkColorScheme = darkColorScheme(
    primary = CyberBlue,
    onPrimary = DeepSpaceBlue,
    primaryContainer = Color(0xFF003D45),
    onPrimaryContainer = Color(0xFF99F6FF),

    secondary = NeonOrange,
    onSecondary = DeepSpaceBlue,
    secondaryContainer = Color(0xFF451A00),
    onSecondaryContainer = Color(0xFFFFC9AD),

    tertiary = NeonPurple,
    onTertiary = Color(0xFF2E005B),
    tertiaryContainer = Color(0xFF2C0B4F),
    onTertiaryContainer = LightPurpleTint,

    background = DeepSpaceBlue,
    onBackground = TextPrimary,

    surface = CoreSurface,
    onSurface = TextPrimary,

    surfaceVariant = Color(0xFF1F2937),
    onSurfaceVariant = TextSecondary,

    outline = Color(0xFF475569),
    outlineVariant = Color(0xFF334155),

    error = Color(0xFFFF5A52),
    onError = Color(0xFF2B0000),
    errorContainer = Color(0xFF5C1310),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val FuturisticLightColorScheme = lightColorScheme(
    primary = CyberBlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB3FBFF),
    onPrimaryContainer = Color(0xFF00363C),

    secondary = NeonOrangeDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDBCF),
    onSecondaryContainer = Color(0xFF3E1200),

    tertiary = NeonPurpleDark,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3E8FF),
    onTertiaryContainer = Color(0xFF3B0764),

    background = Color(0xFFF1F5F9),
    onBackground = DeepSpaceBlue,

    surface = Color.White,
    onSurface = DeepSpaceBlue,

    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF334155),

    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFFCBD5E1),

    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

@Composable
fun JarvixTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> FuturisticDarkColorScheme
        else -> FuturisticLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
