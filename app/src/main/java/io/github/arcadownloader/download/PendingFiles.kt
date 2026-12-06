package io.github.arcadownloader.download

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * 확인 대기 중인 글의 임시 폴더: filesDir/pending/<글ID>/
 * (앱이 재시작돼도 남아 있어야 하므로 cacheDir 가 아니라 filesDir)
 */
object PendingFiles {
    fun dir(context: Context, postId: Long): File = File(context.filesDir, "pending/$postId")

    /** 완성된 파일들 (이름 순 = 게시글 순서) */
    fun list(context: Context, postId: Long): List<File> =
        dir(context, postId).listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0 }
            ?.sortedBy { it.name }
            .orEmpty()

    fun totalBytes(context: Context, postId: Long): Long = list(context, postId).sumOf { it.length() }

    fun delete(context: Context, postId: Long) {
        dir(context, postId).deleteRecursively()
    }
}

/** 임시 폴더에 받기: .part 로 쓰고 다 받으면 이름 바꾸기 */
class PendingTarget(private val dir: File) : DownloadTarget {
    override suspend fun exists(name: String): Boolean = withContext(Dispatchers.IO) {
        File(dir, name).let { it.isFile && it.length() > 0 }
    }

    override suspend fun write(name: String, block: suspend (OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("임시 폴더를 만들 수 없음")
        val part = File(dir, "$name.part")
        val target = File(dir, name)
        var ok = false
        try {
            part.outputStream().use { block(it) }
            if (!part.renameTo(target)) throw IOException("파일 이름을 바꿀 수 없음")
            ok = true
        } finally {
            if (!ok) part.delete()
        }
    }
}
