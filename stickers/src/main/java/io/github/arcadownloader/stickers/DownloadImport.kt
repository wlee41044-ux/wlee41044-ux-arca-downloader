package io.github.arcadownloader.stickers

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 웹에서 받은 짤 가져오기: 다운로드 폴더(하위 폴더 포함)에 새로 생긴 사진을 MediaStore 로 찾음.
 * "어디까지 봤는지" = 마지막으로 본 사진의 MediaStore _ID (새 사진은 _ID 가 더 큼).
 */
object DownloadImport {
    private const val PREFS = "download_import"
    private const val KEY_LAST_ID = "last_id"
    private const val KEY_AUTO = "auto"

    /** Android 13+ 는 사진 읽기, 그 아래는 저장소 읽기 */
    val permission: String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasAccess(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 자동으로 붙이기 (기본 켬) */
    fun isAuto(context: Context) = prefs(context).getBoolean(KEY_AUTO, true)
    fun setAuto(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_AUTO, on).apply()

    /** 아직 한 번도 안 봤는지 (처음엔 이미 있던 사진을 다 붙일지 물어봄) */
    fun isFirstTime(context: Context) = prefs(context).getLong(KEY_LAST_ID, -1L) < 0

    data class Found(val uris: List<Uri>, val maxId: Long)

    /** [afterId] 보다 새 다운로드 폴더 사진들 (오래된 것부터) */
    suspend fun find(context: Context, afterId: Long = prefs(context).getLong(KEY_LAST_ID, -1L)): Found = withContext(Dispatchers.IO) {
        val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val (where, args) = if (Build.VERSION.SDK_INT >= 29)
            "${MediaStore.Images.Media._ID} > ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf(afterId.toString(), "Download/%")
        else
            @Suppress("DEPRECATION")
            "${MediaStore.Images.Media._ID} > ? AND ${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf(afterId.toString(), "%/Download/%")
        val uris = mutableListOf<Uri>()
        var max = afterId
        runCatching {
            context.contentResolver.query(base, arrayOf(MediaStore.Images.Media._ID), where, args, "${MediaStore.Images.Media._ID} ASC")?.use { c ->
                val col = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (c.moveToNext()) {
                    val id = c.getLong(col)
                    uris += ContentUris.withAppendedId(base, id)
                    if (id > max) max = id
                }
            }
        }
        Found(uris, maxOf(max, 0L))
    }

    fun markSeen(context: Context, maxId: Long) {
        val p = prefs(context)
        if (maxId > p.getLong(KEY_LAST_ID, -1L)) p.edit().putLong(KEY_LAST_ID, maxId).apply()
    }
}
