package app.sorakurabe.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.sorakurabe.data.Source

/** 天気アプリとしての意味を持つ色（最高・最低・雨・サイト色）。背景や文字は Material のテーマに任せる */
@Immutable
data class WxColors(
    val high: Color,
    val low: Color,
    val rain: Color,
    val sat: Color,
    val sun: Color,
    val dark: Boolean,
) {
    fun source(s: Source): Color = when (s) {
        Source.WEATHERNEWS -> if (dark) Color(0xFF4CC3F5) else Color(0xFF0091D5)
        Source.YAHOO -> if (dark) Color(0xFFFF6B81) else Color(0xFFE5002D)
        Source.TENKI -> if (dark) Color(0xFFFFB547) else Color(0xFFE08600)
        Source.SORAKURABE_AI -> if (dark) Color(0xFFA78BFA) else Color(0xFF7C3AED)
    }
}

val LocalWx = staticCompositionLocalOf {
    WxColors(Color.Red, Color.Blue, Color.Blue, Color.Blue, Color.Red, false)
}

private val FallbackLight = lightColorScheme(
    primary = Color(0xFF2B5EA7), onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E3FF), onPrimaryContainer = Color(0xFF001B3F),
    secondaryContainer = Color(0xFFDAE2F9), tertiaryContainer = Color(0xFFFFDDB3), onTertiaryContainer = Color(0xFF2A1800),
)
private val FallbackDark = darkColorScheme(
    primary = Color(0xFFABC7FF), onPrimary = Color(0xFF002F65),
    primaryContainer = Color(0xFF0D458E), onPrimaryContainer = Color(0xFFD7E3FF),
    secondaryContainer = Color(0xFF3E4759), tertiaryContainer = Color(0xFF5E4100), onTertiaryContainer = Color(0xFFFFDDB3),
)

@Composable
fun SoraTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    // Android 12 以降は壁紙に合わせた色（Material You）
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> FallbackDark
        else -> FallbackLight
    }
    val wx = if (dark) {
        WxColors(high = Color(0xFFFF8A80), low = Color(0xFF8AB4FF), rain = Color(0xFF6CB4FF), sat = Color(0xFF8AB4FF), sun = Color(0xFFFF8A80), dark = true)
    } else {
        WxColors(high = Color(0xFFD93A3A), low = Color(0xFF2F6FE4), rain = Color(0xFF1E7BE6), sat = Color(0xFF2F6FE4), sun = Color(0xFFD93A3A), dark = false)
    }
    CompositionLocalProvider(LocalWx provides wx) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
