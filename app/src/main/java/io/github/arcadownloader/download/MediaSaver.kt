package io.github.arcadownloader.download

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import io.github.arcadownloader.core.FileNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.resume

/** 갤러리(Pictures/<루트>/<앨범>/)에 파일 저장. */
interface MediaSaver {
    /** 같은 이름의 "완성된" 파일이 있으면 그 주소, 없으면 null. [size] 를 주면 크기도 같아야 함 (내용이 바뀐 쪽은 새로 쓰게) */
    suspend fun findComplete(album: String, name: String, size: Long? = null): Uri?

    /** 파일을 쓴다. 중간에 실패/취소되면 쓰다 만 파일은 지운다. */
    suspend fun write(album: String, name: String, block: suspend (OutputStream) -> Unit): Uri

    companion object {
        fun create(context: Context, rootFolder: String): MediaSaver =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStoreSaver(context, rootFolder)
            else LegacyFileSaver(context, rootFolder)
    }
}

/** Android 10 이상: MediaStore + RELATIVE_PATH (저장소 권한 불필요) */
@RequiresApi(Build.VERSION_CODES.Q)
class MediaStoreSaver(private val context: Context, private val rootFolder: String) : MediaSaver {
    private val resolver get() = context.contentResolver

    /** 사진/영상은 Pictures/, 그 밖의 파일(테라박스의 zip 등)은 Download/ 아래 같은 폴더 이름으로 */
    private fun relativePath(album: String, name: String) =
        if (isMedia(name)) "${Environment.DIRECTORY_PICTURES}/$rootFolder/$album/"
        else "${Environment.DIRECTORY_DOWNLOADS}/$rootFolder/$album/"

    private fun isMedia(name: String) = FileNames.isVideo(name) || FileNames.isImage(name)

    private fun collection(name: String): Uri = when {
        FileNames.isVideo(name) -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        FileNames.isImage(name) -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }

    private data class Row(val uri: Uri, val pending: Boolean, val size: Long)

    private fun query(album: String, name: String): List<Row> {
        val coll = collection(name)
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.IS_PENDING,
            MediaStore.MediaColumns.SIZE,
        )
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        val args = arrayOf(relativePath(album, name), name)
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bundle = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            resolver.query(coll, projection, bundle, null)
        } else {
            @Suppress("DEPRECATION")
            resolver.query(MediaStore.setIncludePending(coll), projection, selection, args, null)
        }
        val rows = mutableListOf<Row>()
        cursor?.use {
            while (it.moveToNext()) {
                rows += Row(
                    uri = ContentUris.withAppendedId(coll, it.getLong(0)),
                    pending = it.getInt(1) != 0,
                    size = it.getLong(2),
                )
            }
        }
        return rows
    }

    override suspend fun findComplete(album: String, name: String, size: Long?): Uri? = withContext(Dispatchers.IO) {
        query(album, name).firstOrNull { !it.pending && it.size > 0 && (size == null || it.size == size) }?.uri
    }

    override suspend fun write(album: String, name: String, block: suspend (OutputStream) -> Unit): Uri =
        withContext(Dispatchers.IO) {
            // 지난번에 쓰다 만 파일(pending)이나 0바이트 파일은 지우고 새로 쓴다 (안 지우면 "001 (1).jpg" 가 생김)
            for (row in query(album, name)) runCatching { resolver.delete(row.uri, null, null) }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, FileNames.mimeType(name))
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath(album, name))
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection(name), values)
                ?: throw IOException("갤러리에 파일을 만들 수 없음")
            var ok = false
            try {
                val out = resolver.openOutputStream(uri, "w") ?: throw IOException("파일을 열 수 없음")
                out.use { block(it) }
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                ok = true
                uri
            } finally {
                if (!ok) withContext(NonCancellable) { runCatching { resolver.delete(uri, null, null) } }
            }
        }
}

/** Android 8~9: 공용 Pictures 폴더에 직접 쓰고 미디어 스캔 (WRITE_EXTERNAL_STORAGE 필요) */
class LegacyFileSaver(private val context: Context, private val rootFolder: String) : MediaSaver {
    @Suppress("DEPRECATION")
    private fun dir(album: String) =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "$rootFolder/$album")

    override suspend fun findComplete(album: String, name: String, size: Long?): Uri? = withContext(Dispatchers.IO) {
        val f = File(dir(album), name)
        if (f.isFile && f.length() > 0 && (size == null || f.length() == size)) scan(f) else null
    }

    override suspend fun write(album: String, name: String, block: suspend (OutputStream) -> Unit): Uri =
        withContext(Dispatchers.IO) {
            val d = dir(album)
            if (!d.isDirectory && !d.mkdirs()) throw IOException("폴더를 만들 수 없음 (저장소 권한을 확인하세요)")
            val target = File(d, name)
            val part = File(d, "$name.part")
            var ok = false
            try {
                part.outputStream().use { block(it) }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IOException("파일 이름을 바꿀 수 없음")
                ok = true
            } finally {
                if (!ok) part.delete()
            }
            scan(target)
        }

    private suspend fun scan(file: File): Uri {
        val uri = withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine { cont ->
                MediaScannerConnection.scanFile(
                    context, arrayOf(file.absolutePath), arrayOf(FileNames.mimeType(file.name))
                ) { _, uri -> if (cont.isActive) cont.resume(uri) }
            }
        }
        return uri ?: Uri.fromFile(file)
    }
}
