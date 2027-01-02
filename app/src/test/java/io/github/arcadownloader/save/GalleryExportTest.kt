package io.github.arcadownloader.save

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveState
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.download.MediaSaver
import io.github.arcadownloader.viewer.Cleaned
import io.github.arcadownloader.viewer.Translations
import io.github.arcadownloader.viewer.ViewCache
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/** 보관함 책을 갤러리로: 읽을 때 보이는 그림이 쪽 순서대로 들어가고, 다시 눌러도 겹치지 않음 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GalleryExportTest {
    private val app = ApplicationProvider.getApplicationContext<ArcaApp>()
    private val gallery = Gallery()

    private class Gallery : MediaSaver {
        val files = linkedMapOf<String, String>()
        var writes = 0
        override suspend fun findComplete(album: String, name: String, size: Long?): Uri? =
            files["$album/$name"]?.takeIf { size == null || it.toByteArray().size.toLong() == size }?.let { Uri.parse("content://gallery/$album/$name") }
        override suspend fun write(album: String, name: String, block: suspend (OutputStream) -> Unit): Uri {
            writes++
            files["$album/$name"] = String(ByteArrayOutputStream().also { block(it) }.toByteArray())
            return Uri.parse("content://gallery/$album/$name")
        }
    }

    /** [onPhone] 쪽은 이미 폰(앱 안)에 받아 둔 것으로 */
    private suspend fun book(title: String, pages: List<String>, onPhone: List<String> = pages): Pair<ArchivePost, List<ArchiveImage>> {
        val dao = app.database.archiveDao()
        val id = dao.insert(
            ArchivePost(
                sourcePostId = null, postUrl = "https://arca.live/b/ch/1", title = title, channel = "ch",
                storage = ArchiveStorage.CLOUD, state = ArchiveState.DONE, imageCount = pages.size, totalBytes = 0,
            )
        )
        dao.insertImages(pages.mapIndexed { i, n -> ArchiveImage(archiveId = id, idx = i + 1, fileName = n, driveFileId = "tg:${100 + i}:file$i", size = "원본 $n".toByteArray().size.toLong()) })
        val dir = ViewCache.dir(app, id).apply { mkdirs() }
        for (n in onPhone) File(dir, n).writeText("원본 $n")
        return dao.get(id)!! to dao.images(id)
    }

    @Test
    fun originalsGoInOrderAndOnlyOnce() = runBlocking {
        val (post, _) = book("어떤 책: 1화", listOf("001.jpg", "002.png", "003.webp"))
        val export = GalleryExport(app, gallery)
        val steps = mutableListOf<Int>()
        val done = export.run(post) { i, _ -> steps += i }
        assertEquals(listOf("어떤 책_ 1화/001.jpg", "어떤 책_ 1화/002.png", "어떤 책_ 1화/003.webp"), gallery.files.keys.toList())
        assertEquals("원본 002.png", gallery.files["어떤 책_ 1화/002.png"])
        assertEquals(3, done.saved)
        assertEquals(0, done.missed)
        assertEquals("content://gallery/어떤 책_ 1화/001.jpg", done.first.toString())
        assertEquals(listOf(0, 1, 2), steps)
        // 다시 눌러도 새로 쓰지 않음
        assertEquals(3, export.run(post).saved)
        assertEquals(3, gallery.writes)
    }

    @Test
    fun translatedAndCleanedPagesGoAsShown() = runBlocking {
        val (post, images) = book("번역한 책", listOf("001.png", "002.png", "003.png"))
        val tr = Translations.dir(app, post.id).apply { mkdirs() }
        File(tr, "${images[1].id}.jpg").writeText("번역본")
        Cleaned.file(app, images[2]).apply { parentFile!!.mkdirs() }.writeText("지운 그림")
        val done = GalleryExport(app, gallery).run(post)
        assertEquals("번역한 책 (번역)", done.album)
        assertEquals(
            mapOf("번역한 책 (번역)/001.png" to "원본 001.png", "번역한 책 (번역)/002.jpg" to "번역본", "번역한 책 (번역)/003.jpg" to "지운 그림"),
            gallery.files.toMap(),
        )
        // 다시 번역하면 그 쪽만 새 그림으로
        File(tr, "${images[1].id}.jpg").writeText("새로 번역한 그림")
        GalleryExport(app, gallery).run(post)
        assertEquals("새로 번역한 그림", gallery.files["번역한 책 (번역)/002.jpg"])
        assertEquals(4, gallery.writes)
    }

    @Test
    fun pagesThatCannotBeFetchedAreReported() = runBlocking {
        // 텔레그램 연결이 없으면 폰에 없는 쪽은 못 받음 → 있는 쪽은 저장하고 이유를 알려 줌
        val (post, _) = book("못 받는 책", listOf("001.jpg", "002.jpg"), onPhone = listOf("002.jpg"))
        val done = GalleryExport(app, gallery).run(post)
        assertEquals(1, done.saved)
        assertEquals(1, done.missed)
        assertNotNull(done.why)
        assertEquals(setOf("못 받는 책/002.jpg"), gallery.files.keys)
        assertTrue(!File(app.cacheDir, "gallery/${post.id}").exists())
    }
}
