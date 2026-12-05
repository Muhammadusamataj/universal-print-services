package app.uprint.android

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Light = lightColorScheme(
    primary = Color(0xFF00658E), onPrimary = Color.White, primaryContainer = Color(0xFFC7E7FF), onPrimaryContainer = Color(0xFF001E2E),
    secondary = Color(0xFF4F616E), secondaryContainer = Color(0xFFD2E5F5), onSecondaryContainer = Color(0xFF0B1D29),
    tertiary = Color(0xFF00696E), background = Color(0xFFF8F9FC), surface = Color(0xFFF8F9FC),
    surfaceVariant = Color(0xFFDDE3EA), error = Color(0xFFBA1A1A),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF84CFFF), onPrimary = Color(0xFF00344C), primaryContainer = Color(0xFF004C6C), onPrimaryContainer = Color(0xFFC7E7FF),
    secondary = Color(0xFFB6C9D8), secondaryContainer = Color(0xFF374955), onSecondaryContainer = Color(0xFFD2E5F5),
    tertiary = Color(0xFF4FD8E0), background = Color(0xFF101417), surface = Color(0xFF101417),
    surfaceVariant = Color(0xFF41484D), error = Color(0xFFFFB4AB),
)

/** Light/dark follows the phone; Android 12+ uses the wallpaper-based dynamic colours. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    // Surface gives every screen the theme background and a matching text colour (without it, plain Text was
    // black on the dark window background in dark mode).
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}
