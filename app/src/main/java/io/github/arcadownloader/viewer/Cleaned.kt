package io.github.arcadownloader.viewer

import android.content.Context
import io.github.arcadownloader.core.Telegram
import io.github.arcadownloader.data.ArchiveImage
import java.io.File

/**
 * 워터마크를 지운 쪽: filesDir/cleaned/a<글>/<쪽ID>-<파일 표시>.jpg
 * 번역본과 따로 두고, 원본을 꺼내는 곳(뷰어·[PageFetch])이 원본 대신 이것을 씀 → 읽기·자동 역식·앱에 받아 두기에 모두 적용.
 * <파일 표시>가 지금 쪽의 파일과 다르면(번역본이 텔레그램에 올라가 바뀐 쪽 등) 안 씀.
 */
object Cleaned {
    private const val BACKUP = ".before"

    fun dir(context: Context, archiveId: Long) = File(context.filesDir, "cleaned/a$archiveId")

    private fun key(img: ArchiveImage): String {
        val ref = img.driveFileId
        // 텔레그램은 파일 번호가 봇마다 달라서 메시지 번호로
        val k = Telegram.parseRef(ref)?.first?.let { "tg$it" } ?: ref ?: "zip"
        return Integer.toHexString(k.hashCode())
    }

    fun file(context: Context, img: ArchiveImage) = File(dir(context, img.archiveId), "${img.id}-${key(img)}.jpg")

    /** 지운 그림이 있으면 [target] 자리에 놓음 */
    fun use(context: Context, img: ArchiveImage, target: File): Boolean {
        val f = file(context, img).takeIf { it.isFile && it.length() > 0 } ?: return false
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, ".cl-" + System.nanoTime().toString(36) + ".part")
        try {
            f.copyTo(part, overwrite = true)
            if (!part.renameTo(target)) part.copyTo(target, overwrite = true)
        } finally { part.delete() }
        return true
    }

    fun has(context: Context, archiveId: Long) = dir(context, archiveId).list()?.isNotEmpty() == true

    /** 폰에 있는 번역본 그림을 바꾸기 전에 남겨 둠 (처음 것만). [done] = 바꾼 뒤에 부를 것 */
    fun backup(context: Context, archiveId: Long, rendered: File): () -> Unit {
        val b = File(dir(context, archiveId).apply { mkdirs() }, rendered.name + BACKUP)
        // 그 뒤 새로 식자한 그림이면 예전 백업은 쓸모없음
        if (b.isFile && b.lastModified() != rendered.lastModified()) b.delete()
        if (!b.isFile) rendered.copyTo(b)
        return { val t = System.currentTimeMillis() / 1000 * 1000; rendered.setLastModified(t); b.setLastModified(t) }
    }

    /** 모두 원래대로 (뷰어 저장소의 지운 그림도 치워 원본을 새로 받게) */
    fun undo(context: Context, archiveId: Long, images: List<ArchiveImage>) {
        val d = dir(context, archiveId)
        for (img in images) if (file(context, img).isFile) File(ViewCache.dir(context, archiveId), img.fileName).delete()
        for (b in d.listFiles().orEmpty().filter { it.name.endsWith(BACKUP) }) {
            val r = File(Translations.dir(context, archiveId), b.name.removeSuffix(BACKUP))
            if (r.isFile && r.lastModified() == b.lastModified()) b.copyTo(r, overwrite = true)
        }
        d.deleteRecursively()
        for (id in Translations.localIds(context, archiveId)) Translations.makeThumb(context, archiveId, id)
        Translations.version.value++
    }

    /** 책 나누기 */
    fun move(context: Context, from: Long, to: Long, ids: Set<Long>) {
        for (f in dir(context, from).listFiles().orEmpty()) {
            if (f.name.takeWhile(Char::isDigit).toLongOrNull() !in ids) continue
            val t = File(dir(context, to).apply { mkdirs() }, f.name)
            if (!f.renameTo(t)) { f.copyTo(t, true); f.delete() }
        }
    }
}
