package com.adobebetter.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.adobebetter.app.data.model.AppThemeMode
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFB71C1C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD6),
    onPrimaryContainer = Color(0xFF410002),
    secondary = Color(0xFF37474F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE4E9),
    onSecondaryContainer = Color(0xFF101D24),
    tertiary = Color(0xFF8D4E00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDCC2),
    onTertiaryContainer = Color(0xFF2D1600),
    background = Color(0xFFFAF9F9),
    onBackground = Color(0xFF1C1B1B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1C1B1B),
    surfaceVariant = Color(0xFFF2ECEC),
    onSurfaceVariant = Color(0xFF524343),
    outline = Color(0xFF857372)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFFF897D),
    onPrimary = Color(0xFF690005),
    primaryContainer = Color(0xFF93000A),
    onPrimaryContainer = Color(0xFFFFDAD6),
    secondary = Color(0xFFB0C6D0),
    onSecondary = Color(0xFF1E323B),
    secondaryContainer = Color(0xFF344953),
    onSecondaryContainer = Color(0xFFDCE4E9),
    tertiary = Color(0xFFFFB77C),
    onTertiary = Color(0xFF4B2800),
    tertiaryContainer = Color(0xFF6B3B00),
    onTertiaryContainer = Color(0xFFFFDCC2),
    background = Color(0xFF141213),
    onBackground = Color(0xFFEDE0DF),
    surface = Color(0xFF1C1A1B),
    onSurface = Color(0xFFEDE0DF),
    surfaceVariant = Color(0xFF2D2728),
    onSurfaceVariant = Color(0xFFD7C1C0),
    outline = Color(0xFFA08C8B)
)

@Composable
fun AdobeBetterTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        content = content
    )
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var idx = 0
    while (value >= 1024.0 && idx < units.lastIndex) {
        value /= 1024.0
        idx++
    }
    return if (idx == 0) "${bytes} B" else String.format(Locale.getDefault(), "%.1f %s", value, units[idx])
}

fun formatTimestamp(epochMillis: Long): String {
    if (epochMillis <= 0L) return ""
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMillis))
}
