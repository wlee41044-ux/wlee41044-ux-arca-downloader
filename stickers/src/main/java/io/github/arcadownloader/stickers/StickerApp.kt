package io.github.arcadownloader.stickers

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 짤 스티커북 앱 (아카 다운로더와 따로 설치·관리되는 앱). GIF 가 움직이게 이미지 로더 설정 */
class StickerApp : Application(), coil.ImageLoaderFactory {
    val http by lazy { okhttp3.OkHttpClient() }

    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        .components {
            if (android.os.Build.VERSION.SDK_INT >= 28) add(coil.decode.ImageDecoderDecoder.Factory())
            else add(coil.decode.GifDecoder.Factory())
        }
        .build()
}

/** 늘 밝은 사진첩 색 */
@Composable
fun StickerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF3A3632)), content = content)
}
