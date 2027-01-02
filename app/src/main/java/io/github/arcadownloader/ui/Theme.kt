package io.github.arcadownloader.ui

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

private val Blue = Color(0xFF2D5BD7)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFFB3C5FF))
        else -> lightColorScheme(primary = Blue)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** 작업실·설정의 카드 그림체 (제목은 둥근 글꼴) */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
@Composable
internal fun AppGameTheme(content: @Composable () -> Unit) {
    val assets = LocalContext.current.assets
    val font = androidx.compose.runtime.remember(assets) { androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font("fonts/jua.ttf", assets)) }
    GameTheme(font, content = content)
}
