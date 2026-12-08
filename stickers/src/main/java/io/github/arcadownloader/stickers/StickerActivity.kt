package io.github.arcadownloader.stickers

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import io.github.arcadownloader.stickers.StickerTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * "짤 스티커북" — 런처·공유 메뉴에 따로 뜨는 앱. 공유받은 짤을 한 권뿐인 스티커북의 다음 칸에 붙이고 그 장을 펼쳐 보여 줌.
 */
class StickerActivity : ComponentActivity() {
    /** 방금 붙인 스티커 (붙는 모션 + 그 장 펼치기) */
    private val fresh = MutableStateFlow<Set<String>>(emptySet())
    /** 공유받은 웹 페이지의 사진들 (골라서 붙이기) */
    private val pagePick = MutableStateFlow<StickerStore.UrlResult.Page?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { StickerStore.refresh(this@StickerActivity) }
        if (savedInstanceState == null) handle(intent)
        setContent { StickerTheme { StickerBookScreen(
            fresh, onClose = { finish() }, onDownloads = { pasteDownloads(it) },
            pagePick = pagePick, onPagePaste = { urls, referer -> pastePage(urls, referer) },
        ) } }
    }

    /** 다운로드 폴더에서 찾은 짤 붙이기 */
    private fun pasteDownloads(found: DownloadImport.Found) {
        lifecycleScope.launch {
            DownloadImport.markSeen(this@StickerActivity, found.maxId)
            if (found.uris.isEmpty()) return@launch
            val files = StickerStore.addUris(this@StickerActivity, found.uris)
            if (files.isNotEmpty()) {
                fresh.value = files.map { it.name }.toSet()
                toast("다운로드 폴더에서 짤 ${files.size}장 붙였어요")
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (intent.action == Intent.ACTION_SEND && uris.isEmpty() && text != null) {
            val url = Regex("https?://\\S+").find(text)?.value
            if (url == null) { toast("붙일 사진이 없어요"); return }
            lifecycleScope.launch {
                toast("짤 받는 중…")
                runCatching { StickerStore.fromUrl(this@StickerActivity, url) }
                    .onSuccess { r ->
                        when (r) {
                            is StickerStore.UrlResult.Image -> added(listOf(r.file))
                            is StickerStore.UrlResult.Page -> when (r.urls.size) {
                                0 -> toast("이 페이지에서 사진을 못 찾았어요. 사진을 꾹 눌러 [이미지 공유]로 보내 주세요")
                                1 -> pastePage(r.urls, r.referer)
                                else -> pagePick.value = r
                            }
                        }
                    }
                    .onFailure { toast("붙이지 못했어요: ${it.message}") }
            }
            return
        }
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            val files = StickerStore.addUris(this@StickerActivity, uris)
            if (files.isEmpty()) toast("붙일 사진이 없어요") else added(files)
        }
    }

    private fun pastePage(urls: List<String>, referer: String) {
        pagePick.value = null
        if (urls.isEmpty()) return
        lifecycleScope.launch {
            toast("짤 ${urls.size}장 받는 중…")
            val files = StickerStore.addUrls(this@StickerActivity, urls, referer)
            if (files.isEmpty()) toast("붙이지 못했어요 (사진을 받을 수 없어요)") else added(files)
        }
    }

    private fun added(files: List<File>) {
        fresh.value = files.map { it.name }.toSet()
        toast("스티커 ${files.size}장 붙였어요")
    }

    private fun toast(msg: String) = Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
}
