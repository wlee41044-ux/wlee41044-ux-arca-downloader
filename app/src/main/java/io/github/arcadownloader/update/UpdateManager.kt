package io.github.arcadownloader.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.BuildConfig
import io.github.arcadownloader.core.ReleaseInfo
import io.github.arcadownloader.core.Releases
import io.github.arcadownloader.download.Notifications
import io.github.arcadownloader.download.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val release: ReleaseInfo) : UpdateStatus
    data class Downloading(val release: ReleaseInfo, val bytes: Long, val total: Long) : UpdateStatus
    data class ReadyToInstall(val release: ReleaseInfo, val file: File) : UpdateStatus
    data class Error(val message: String, val release: ReleaseInfo? = null) : UpdateStatus
}

/** GitHub Releases 로 새 버전 확인 → APK 받기 → 설치 화면 띄우기 */
object UpdateManager {
    private const val TAG = "UpdateManager"
    private const val DAY = 24 * 60 * 60 * 1000L

    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)
    val status: StateFlow<UpdateStatus> = _status

    val currentVersion: String get() = "${BuildConfig.VERSION_NAME} (빌드 ${BuildConfig.VERSION_CODE})"

    /** 앱 시작 시: 하루에 한 번만 확인 */
    suspend fun checkIfDue(context: Context) {
        val settings = ArcaApp.from(context).settings
        if (System.currentTimeMillis() - settings.lastUpdateCheck() < DAY) return
        check(context, manual = false)
    }

    suspend fun check(context: Context, manual: Boolean) {
        val app = ArcaApp.from(context)
        // 시험판은 정식판 업데이트를 받지 않음 (받으면 정식판이 따로 깔림)
        if (BuildConfig.IS_TEST) { if (manual) _status.value = UpdateStatus.Error("시험판은 앱 안 업데이트가 없어요. 새 시험판 APK 를 받아 설치해 주세요"); return }
        if (_status.value is UpdateStatus.Downloading) return
        _status.value = UpdateStatus.Checking
        val result = try {
            fetchLatest(app)
        } catch (e: Exception) {
            Log.w(TAG, "업데이트 확인 실패", e)
            _status.value = if (manual) UpdateStatus.Error(e.message ?: "업데이트 확인 실패") else UpdateStatus.Idle
            return
        }
        app.settings.setLastUpdateCheck(System.currentTimeMillis())
        if (result != null && Releases.isNewer(result, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)) {
            _status.value = UpdateStatus.Available(result)
            val build = result.buildNumber ?: result.versionName.hashCode()
            if (!manual && app.settings.notifiedUpdateBuild() != build) {
                Notifications.updateAvailable(context, result)
                app.settings.setNotifiedUpdateBuild(build)
            }
        } else {
            _status.value = UpdateStatus.UpToDate
        }
    }

    private suspend fun fetchLatest(app: ArcaApp): ReleaseInfo? {
        val request = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ArcaDownloader/${BuildConfig.VERSION_NAME}")
            .build()
        return withContext(Dispatchers.IO) {
            app.http.newCall(request).await().use { r ->
                when {
                    r.code == 404 -> throw IOException("릴리스를 찾을 수 없음 (저장소가 비공개이거나 아직 릴리스가 없음)")
                    !r.isSuccessful -> throw IOException("업데이트 확인 실패 (HTTP ${r.code})")
                    else -> Releases.parseLatest(r.body?.string().orEmpty())
                }
            }
        }
    }

    /** APK 받기. 끝나면 ReadyToInstall 상태가 되고 바로 설치 화면을 띄운다 */
    suspend fun download(context: Context, release: ReleaseInfo) {
        val app = ArcaApp.from(context)
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, release.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        _status.value = UpdateStatus.Downloading(release, 0, release.apkSize)
        try {
            withContext(Dispatchers.IO) {
                val req = Request.Builder().url(release.apkUrl).header("User-Agent", "ArcaDownloader").build()
                app.http.newCall(req).await().use { r ->
                    if (!r.isSuccessful) throw IOException("APK 다운로드 실패 (HTTP ${r.code})")
                    val body = r.body ?: throw IOException("빈 응답")
                    val total = body.contentLength().takeIf { it > 0 } ?: release.apkSize
                    file.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            var last = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                read += n
                                if (read - last > 256 * 1024) {
                                    last = read
                                    _status.update { UpdateStatus.Downloading(release, read, total) }
                                }
                            }
                        }
                    }
                }
            }
            _status.value = UpdateStatus.ReadyToInstall(release, file)
            install(context, file)
        } catch (e: Exception) {
            file.delete()
            _status.value = UpdateStatus.Error(e.message ?: "다운로드 실패", release)
        }
    }

    /** 설치 화면 띄우기. "이 출처 허용" 이 꺼져 있으면 그 설정 화면을 먼저 연다 */
    fun install(context: Context, file: File) {
        val pm = context.packageManager
        if (!pm.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
