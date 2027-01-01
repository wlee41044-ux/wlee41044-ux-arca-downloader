package io.github.arcadownloader

import android.app.Application
import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import io.github.arcadownloader.data.AppDatabase
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.data.SettingsRepository
import io.github.arcadownloader.download.DownloadService
import io.github.arcadownloader.download.Http
import io.github.arcadownloader.download.Notifications

class ArcaApp : Application(), coil.ImageLoaderFactory {
    val database by lazy { AppDatabase.create(this) }
    val settings by lazy { SettingsRepository(this) }
    val http by lazy { Http.createClient() }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        io.github.arcadownloader.viewer.Translations.init(this)
        io.github.arcadownloader.cloud.TelegramBackup.init(this)
        io.github.arcadownloader.viewer.OfflineSaver.start(this)
        // API 역식을 없앰(0.0.80): 남은 번역 작업·저장된 API 키·역식 기록을 정리 (번역본 그림은 남김)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { androidx.work.WorkManager.getInstance(this@ArcaApp).cancelAllWorkByTag("translate") }
            runCatching { settings.dropOldAiKeys() }
            java.io.File(filesDir, "translations").listFiles()?.forEach { d ->
                d.listFiles()?.filter { it.name.endsWith(".json") || it.name == "log.txt" }?.forEach { it.delete() }
            }
            // 이미 저장된 제목의 퍼온 사이트 이름 떼기 (한 번만, 바꾸기 전 제목은 파일에 남김)
            runCatching {
                val mark = java.io.File(filesDir, "titles-before-clean.txt")
                if (!mark.exists()) {
                    val dao = database.archiveDao()
                    val changes = dao.observeDone().first().mapNotNull { p ->
                        io.github.arcadownloader.core.TitleText.clean(p.title, p.postUrl).takeIf { it != p.title }?.let { p to it }
                    }
                    mark.writeText(changes.joinToString("\n") { (p, _) -> "${p.id}\t${p.title}" })
                    for ((p, t) in changes) dao.setTitle(p.id, t)
                }
            }
            // 0.0.90 전에 적용한 번역본은 썸네일이 없음 → 만들어 둠
            var made = 0
            java.io.File(filesDir, "translations").listFiles()?.forEach { d ->
                val id = d.name.removePrefix("a").toLongOrNull() ?: return@forEach
                d.listFiles()?.filter { it.name.endsWith(".jpg") && it.name.removeSuffix(".jpg").all(Char::isDigit) }?.forEach { f ->
                    val imageId = f.name.removeSuffix(".jpg").toLong()
                    if (!java.io.File(d, "$imageId.t.jpg").isFile) {
                        runCatching { io.github.arcadownloader.viewer.Translations.makeThumb(this@ArcaApp, id, imageId) }
                        made++
                    }
                }
            }
            if (made > 0) io.github.arcadownloader.viewer.Translations.version.value++
        }
    }

    /** 썸네일/미리보기 이미지 로더 (gif 움직임, 영상 첫 프레임) */
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        .components {
            if (android.os.Build.VERSION.SDK_INT >= 28) add(coil.decode.ImageDecoderDecoder.Factory())
            else add(coil.decode.GifDecoder.Factory())
            add(coil.decode.VideoFrameDecoder.Factory())
        }
        .crossfade(true)
        .build()

    /**
     * 대기열에 추가. 이미 대기 중인 같은 주소면 추가하지 않고 false.
     * 같은 글이 확인 대기 중이면 그 글을 다시 대기열로 돌려서 빠진 파일만 채운다.
     */
    suspend fun enqueue(url: String): Boolean {
        val dao = database.postDao()
        if (dao.countActiveWithUrl(url) > 0) return false
        val review = dao.findReviewByUrl(url)
        if (review != null) dao.setStatus(review.id, io.github.arcadownloader.data.PostStatus.QUEUED)
        else dao.insert(PostEntity(url = url))
        DownloadService.start(this)
        return true
    }

    /**
     * 같은 주소가 이미 대기/받는 중/확인 대기/저장됨이면 넣지 않는다 (테라박스 하위 폴더용).
     * 실패한 것만 다시 넣는다.
     */
    suspend fun enqueueIfNew(url: String): Boolean {
        val dao = database.postDao()
        if (dao.countNotFailedWithUrl(url) > 0) return false
        dao.insert(PostEntity(url = url))
        DownloadService.start(this)
        return true
    }

    companion object {
        fun from(context: Context): ArcaApp = context.applicationContext as ArcaApp
    }
}
