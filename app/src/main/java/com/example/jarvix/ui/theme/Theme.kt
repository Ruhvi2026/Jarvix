package com.example.jarvix.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color

private val FuturisticDarkColorScheme = darkColorScheme(
    primary = CyberBlue,
    onPrimary = DeepSpaceBlue,
    primaryContainer = Color(0xFF003D45),
    onPrimaryContainer = CyberBlue,
    
    secondary = NeonOrange,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF451A00),
    onSecondaryContainer = NeonOrange,
    
    tertiary = NeonPurple,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF2C0B4F),
    onTertiaryContainer = NeonPurple,
    
    background = DeepSpaceBlue,
    onBackground = TextPrimary,
    
    surface = CoreSurface,
    onSurface = TextPrimary,
    
    surfaceVariant = Color(0xFF1F2937),
    onSurfaceVariant = TextSecondary,
    
    error = Color(0xFFFF3B30),
    onError = Color.White
)

private val FuturisticLightColorScheme = lightColorScheme(
    primary = CyberBlue,
    onPrimary = DeepSpaceBlue,
    primaryContainer = Color(0xFFB3FBFF),
    onPrimaryContainer = Color(0xFF00484D),
    
    secondary = NeonOrange,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDBCF),
    onSecondaryContainer = Color(0xFF521900),
    
    tertiary = NeonPurple,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEADBFF),
    onTertiaryContainer = Color(0xFF2D0065),
    
    background = Color(0xFFF1F5F9),
    onBackground = DeepSpaceBlue,
    
    surface = Color.White,
    onSurface = DeepSpaceBlue,
    
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF334155),
    
    error = Color(0xFFDC2626),
    onError = Color.White
)

@Composable
fun JarvixTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Enabled dynamic color by default as per Material 3 guidelines.
    // If the user wants the strict futuristic look on all Android 12+ devices, 
    // they can pass dynamicColor = false
    dynamicColor: Boolean = false, // Set to false to enforce the requested futuristic look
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
