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
    /** 다운로드 버튼 찾아 누르기 화면 (웹 페이지 주소를 공유받았을 때) */
    private val grab = MutableStateFlow<SiteGrab?>(null)

    private fun openGrab(url: String) {
        grab.value?.close()
        grab.value = SiteGrab(application as StickerApp, url) { files -> fresh.value = files.map { it.name }.toSet() }
    }

    private fun closeGrab() {
        grab.value?.close()
        grab.value = null
    }

    override fun onDestroy() {
        if (isFinishing) closeGrab()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { StickerStore.refresh(this@StickerActivity) }
        if (savedInstanceState == null) handle(intent)
        setContent { StickerTheme { StickerBookScreen(
            fresh, onClose = { finish() }, onDownloads = { pasteDownloads(it) },
            pagePick = pagePick, onPagePaste = { urls, page -> pastePage(urls, page) },
            grab = grab, onGrabClose = { closeGrab() },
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
            // 아카라이브 글: 웹 화면 대신 아카 앱 API 로 사진 목록을 받아 고르기 화면 (모두 골라진 채로)
            if (io.github.arcadownloader.core.ArcaApi.parsePostUrl(url) != null && Regex("""^https?://([^/]+\.)?arca\.live/""").containsMatchIn(url)) {
                lifecycleScope.launch {
                    toast("아카라이브 글 읽는 중…")
                    runCatching { StickerStore.fromArca(this@StickerActivity, url) }
                        .onSuccess { p -> if (p.urls.isEmpty()) toast("이 글에는 사진이 없어요") else pagePick.value = p }
                        .onFailure { toast(it.message ?: "아카라이브 글을 못 읽었어요") }
                }
                return
            }
            lifecycleScope.launch {
                toast("짤 받는 중…")
                runCatching { StickerStore.fromUrl(this@StickerActivity, url) }
                    .onSuccess { r ->
                        when (r) {
                            is StickerStore.UrlResult.Image -> added(listOf(r.file))
                            // 웹 페이지 → 다운로드 버튼 찾아 누르기 화면 (페이지 사진 고르기도 거기서)
                            is StickerStore.UrlResult.Page -> openGrab(url)
                        }
                    }
                    .onFailure { openGrab(url) }
            }
            return
        }
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            val files = StickerStore.addUris(this@StickerActivity, uris)
            if (files.isEmpty()) toast("붙일 사진이 없어요") else added(files)
        }
    }

    private fun pastePage(urls: List<String>, page: StickerStore.UrlResult.Page) {
        pagePick.value = null
        if (urls.isEmpty()) return
        lifecycleScope.launch {
            toast("짤 ${urls.size}장 받는 중…")
            val files = StickerStore.addUrls(this@StickerActivity, urls, page.referer, page.ua)
            if (files.isEmpty()) toast("붙이지 못했어요 (사진을 받을 수 없어요)") else added(files)
        }
    }

    private fun added(files: List<File>) {
        fresh.value = files.map { it.name }.toSet()
        toast("스티커 ${files.size}장 붙였어요")
    }

    private fun toast(msg: String) = Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
}
