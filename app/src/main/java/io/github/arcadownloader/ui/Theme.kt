package io.github.arcadownloader.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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

/** 본문: Pretendard(OFL)에서 필요한 글자만 남긴 것 (없는 글자는 폰 글꼴로) */
private val BodyFont = FontFamily(
    Font(R.font.studio_medium, FontWeight.Medium), Font(R.font.studio_semibold, FontWeight.SemiBold), Font(R.font.studio_extrabold, FontWeight.ExtraBold),
)

/** 큰 제목: 검은고딕(Black Han Sans, OFL)에서 필요한 글자만 남긴 것 */
private val TitleFont = FontFamily(Font(R.font.press_title, FontWeight.Normal))

/** 낱말 가운데에서 줄이 바뀌지 않게 (안드로이드 13 부터 됨, 그 아래는 글자 단위 그대로) */
private val ByWord = LineBreak(LineBreak.Strategy.Simple, LineBreak.Strictness.Normal, LineBreak.WordBreak.Phrase)

/** 작업실·설정의 그림체 (만화 인쇄소) */
@Composable
internal fun AppPressTheme(content: @Composable () -> Unit) {
    val art = AppArt.of(LocalContext.current)
    CompositionLocalProvider(LocalArt provides art) { PressTheme(BodyFont, TitleFont, wrap = ByWord, content = content) }
}
