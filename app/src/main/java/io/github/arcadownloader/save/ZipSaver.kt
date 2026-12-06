package io.github.arcadownloader.save

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 다운로드 폴더에 <제목>.zip 으로 저장 (안의 파일은 001.jpg 부터 순서대로) */
object ZipSaver {
    suspend fun save(
        context: Context,
        title: String,
        files: List<File>,
        onProgress: suspend (done: Int) -> Unit,
    ): Uri = withContext(Dispatchers.IO) {
        val name = "$title.zip"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("다운로드 폴더에 파일을 만들 수 없음")
            var ok = false
            try {
                (resolver.openOutputStream(uri, "w") ?: throw IOException("파일을 열 수 없음")).use { writeZip(it, files, onProgress) }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                ok = true
                uri
            } finally {
                if (!ok) withContext(NonCancellable) { runCatching { resolver.delete(uri, null, null) } }
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("다운로드 폴더를 만들 수 없음")
            var target = File(dir, name)
            var n = 1
            while (target.exists()) target = File(dir, "$title ($n).zip").also { n++ }
            var ok = false
            try {
                target.outputStream().use { writeZip(it, files, onProgress) }
                ok = true
            } finally {
                if (!ok) target.delete()
            }
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf("application/zip"), null)
            Uri.fromFile(target)
        }
    }

    /** 앱 내부 파일로 ZIP 만들기 (드라이브에 ZIP 하나로 올릴 때) */
    suspend fun writeZipFile(target: File, files: List<File>, onProgress: suspend (done: Int) -> Unit) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        var ok = false
        try {
            target.outputStream().use { writeZip(it, files, onProgress) }
            ok = true
        } finally {
            if (!ok) target.delete()
        }
    }

    private suspend fun writeZip(out: OutputStream, files: List<File>, onProgress: suspend (Int) -> Unit) {
        ZipOutputStream(out.buffered(256 * 1024)).use { zip ->
            // 사진/영상은 이미 압축돼 있어서 다시 압축하지 않음 (빠르게)
            zip.setLevel(Deflater.NO_COMPRESSION)
            files.forEachIndexed { i, f ->
                onProgress(i)
                zip.putNextEntry(ZipEntry(f.name).apply { time = f.lastModified() })
                f.inputStream().use { it.copyTo(zip, 64 * 1024) }
                zip.closeEntry()
            }
        }
    }
}
