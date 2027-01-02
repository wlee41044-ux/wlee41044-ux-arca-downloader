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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import io.github.arcadownloader.R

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

/** 화면 글꼴: Pretendard(OFL)에서 필요한 글자만 남긴 것 (없는 글자는 폰 글꼴로) */
private val StudioFont = FontFamily(
    Font(R.font.studio_medium, FontWeight.Medium), Font(R.font.studio_semibold, FontWeight.SemiBold), Font(R.font.studio_extrabold, FontWeight.ExtraBold),
)

/** 낱말 가운데에서 줄이 바뀌지 않게 (안드로이드 13 부터 됨, 그 아래는 글자 단위 그대로) */
private val ByWord = LineBreak(LineBreak.Strategy.Simple, LineBreak.Strictness.Normal, LineBreak.WordBreak.Phrase)

/** 작업실·설정의 그림체 */
@Composable
internal fun AppStudioTheme(content: @Composable () -> Unit) = StudioTheme(StudioFont, wrap = ByWord, content = content)
