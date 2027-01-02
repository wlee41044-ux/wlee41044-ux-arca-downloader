package io.github.arcadownloader.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.arcadownloader.R
import io.github.arcadownloader.ui.MainActivity

object Notifications {
    const val CHANNEL_PROGRESS = "progress"
    const val CHANNEL_RESULT = "result"
    const val CHANNEL_UPDATE = "update"
    const val ID_UPDATE = 3
    const val ID_SAVE_BASE = 20000
    const val ID_GALLERY_BASE = 30000
    private const val ID_GALLERY_DONE_BASE = 40000
    const val ID_DRIVE_SWITCH = 5
    private const val ID_REVIEW_BASE = 10000
    const val EXTRA_SHOW_UPDATE = "show_update"
    const val ID_PROGRESS = 1
    const val ID_ALL_DONE = 2
    private const val ID_RESULT_BASE = 1000

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "다운로드 진행", NotificationManager.IMPORTANCE_LOW).apply {
                description = "받는 중인 게시글과 파일 진행 상황"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, "다운로드 완료/실패", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "게시글 하나가 끝날 때마다 알림"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATE, "앱 업데이트", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "새 버전이 나왔을 때 알림"
            }
        )
    }

    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notify(context: Context, id: Int, n: Notification) {
        if (!canNotify(context)) return
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (_: SecurityException) {
        }
    }

    private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 진행 알림 (포그라운드 서비스용) */
    fun progress(context: Context, s: DownloadState): Notification {
        val queueText = if (s.queued > 0) " · 대기 ${s.queued}개" else ""
        val title = when (s.phase) {
            Phase.COOLDOWN ->
                if (s.rateLimited) "차단돼서 쉬는 중... ${s.cooldownSeconds}초 (${s.nextRound}회차)"
                else "잠시 쉬는 중... ${s.cooldownSeconds}초 (${s.nextRound}회차)"
            Phase.ANALYZING -> "게시글 분석 중...$queueText"
            Phase.API_BLOCKED -> "게시글 여는 중 차단됨, ${s.cooldownSeconds}초 후 재시도"
            Phase.DOWNLOADING -> "다운로드 중 ${s.done}/${s.total}장$queueText"
            Phase.IDLE -> "다운로드 준비 중..."
        }.let { t ->
            // 사이트에서 받는 파일은 따로 동시에 → 따로 표시
            val site = SiteProgress.state.value.size
            when {
                site == 0 -> t
                s.phase == Phase.IDLE -> "사이트 파일 ${site}개 받는 중"
                else -> "$t · 사이트 ${site}개"
            }
        }
        val text = s.title ?: s.url ?: ""
        val b = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent(context))
        when {
            s.total > 0 -> b.setProgress(s.total, s.done, false)
            s.phase != Phase.COOLDOWN -> b.setProgress(0, 0, true)
        }
        if (s.files.isNotEmpty() || s.phase == Phase.COOLDOWN) {
            val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
            if (s.phase == Phase.COOLDOWN && s.total > 0) style.addLine("받은 것 ${s.done}/${s.total}장$queueText")
            for (f in s.files) {
                val pct = f.percent?.let { "$it%" } ?: "${f.bytes / 1024}KB"
                style.addLine("${f.name}  $pct  ${formatSpeed(f.bytesPerSec)}")
            }
            style.setSummaryText(text)
            b.setStyle(style)
        }
        return b.build()
    }

    /** 게시글 하나 완료: 누르면 갤러리에서 앨범(첫 사진) 열기 */
    fun postDone(context: Context, postId: Long, title: String, downloaded: Int, total: Int, albumUri: Uri?) {
        val content = albumUri?.let { uri ->
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, context.contentResolver.getType(uri) ?: "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            PendingIntent.getActivity(
                context, postId.toInt(), view,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } ?: openAppIntent(context)
        val head = if (downloaded == total) "완료" else "일부 완료"
        val n = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("$head: $downloaded/${total}장 · $title")
            .setContentText(
                if (downloaded == total) "눌러서 갤러리에서 보기"
                else "${total - downloaded}장 실패 · 다시 공유하면 빠진 것만 받아요"
            )
            .setAutoCancel(true)
            .setContentIntent(content)
            .build()
        notify(context, ID_RESULT_BASE + postId.toInt(), n)
    }

    fun postFailed(context: Context, postId: Long, url: String, title: String?, message: String, offerBrowser: Boolean, offerArcaLogin: Boolean = false) {
        val b = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("실패: ${title ?: url}")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
        if (offerBrowser) {
            val browser = PendingIntent.getActivity(
                context, postId.toInt(),
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.addAction(0, "브라우저로 열기", browser)
            b.setContentIntent(browser)
        }
        if (offerArcaLogin) {
            val login = routeIntent(context, 5, "arca-login")
            b.addAction(0, "아카라이브 로그인", login)
            b.setContentIntent(login)
        }
        notify(context, ID_RESULT_BASE + postId.toInt(), b.build())
    }

    private fun routeIntent(context: Context, requestCode: Int, route: String): PendingIntent = PendingIntent.getActivity(
        context, requestCode,
        Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, route)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** "N장 다운 완료 — 확인하기" → 누르면 확인 화면 */
    fun reviewReady(context: Context, postId: Long, title: String, downloaded: Int, total: Int) {
        val text = if (downloaded < total) "${total - downloaded}장은 받지 못했어요 · $title" else title
        val n = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("${downloaded}장 다운 완료 — 확인하기")
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(routeIntent(context, ID_REVIEW_BASE + postId.toInt(), "review/$postId"))
            .build()
        notify(context, ID_RESULT_BASE + postId.toInt(), n)
    }

    /** 저장(WorkManager) 진행 알림. [stop] 이 있으면 [멈추기] 버튼 */
    fun saveProgress(context: Context, title: String, done: Int, total: Int, text: String?, stop: PendingIntent? = null): Notification =
        NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text ?: "")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(total, done, total == 0)
            .setContentIntent(openAppIntent(context))
            .apply { if (stop != null) addAction(0, "멈추기", stop) }
            .build()

    /** 보관함 책을 갤러리로 보낸 결과. 누르면 갤러리에서 첫 장 */
    fun galleryDone(context: Context, archiveId: Long, title: String, saved: Int, missed: Int, album: String?, openUri: Uri?, why: String?) {
        val content = openSavedIntent(context, io.github.arcadownloader.data.SaveMode.GALLERY.name, openUri)?.let { view ->
            PendingIntent.getActivity(context, ID_GALLERY_DONE_BASE + archiveId.toInt(), view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } ?: openAppIntent(context)
        val head = when {
            saved == 0 -> "갤러리에 저장하지 못했어요"
            missed == 0 -> "갤러리에 저장했어요 · ${saved}장"
            else -> "갤러리에 ${saved}장 저장 · ${missed}장은 못 받았어요"
        }
        val text = when {
            saved == 0 -> listOfNotNull(title, why).joinToString("\n")
            missed == 0 -> "앨범 「$album」 — 눌러서 보기"
            else -> listOfNotNull("앨범 「$album」", why, "다시 저장하면 빠진 것만 채워요").joinToString("\n")
        }
        val n = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(head)
            .setContentText(text.replace("\n", " · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(content)
            .build()
        notify(context, ID_GALLERY_DONE_BASE + archiveId.toInt(), n)
    }

    /** 저장 위치 열기: ZIP 이면 다운로드 폴더, 갤러리면 첫 사진 */
    fun openSavedIntent(context: Context, mode: String?, uri: Uri?): Intent? = when {
        mode == io.github.arcadownloader.data.SaveMode.ZIP.name ->
            Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        (mode == io.github.arcadownloader.data.SaveMode.DRIVE.name || mode == io.github.arcadownloader.data.SaveMode.CLOUD.name) && uri != null ->
            Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        uri != null -> Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, context.contentResolver.getType(uri) ?: "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        else -> null
    }

    fun saveDone(
        context: Context, postId: Long, mode: io.github.arcadownloader.data.SaveMode, title: String, saved: Int,
        openUri: Uri?, location: String? = null,
    ) {
        val content = openSavedIntent(context, mode.name, openUri)?.let { view ->
            PendingIntent.getActivity(context, postId.toInt(), view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } ?: openAppIntent(context)
        val n = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("${mode.label} 저장 완료: ${saved}장 · $title")
            .setContentText(location ?: "눌러서 보기")
            .setAutoCancel(true)
            .setContentIntent(content)
            .build()
        notify(context, ID_RESULT_BASE + postId.toInt(), n)
    }

    fun saveFailed(context: Context, postId: Long, title: String, message: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("저장 실패: $title")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$message\n눌러서 다시 저장할 수 있어요."))
            .setAutoCancel(true)
            .setContentIntent(routeIntent(context, ID_REVIEW_BASE + postId.toInt(), "review/$postId"))
            .build()
        notify(context, ID_RESULT_BASE + postId.toInt(), n)
    }

    /** "○○ 계정 용량이 가득 차서 △△ 계정으로 저장합니다" */
    fun driveSwitched(context: Context, fromEmail: String, toEmail: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("드라이브 계정 변경")
            .setContentText("$fromEmail 계정 용량이 가득 차서 $toEmail 계정으로 저장합니다")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$fromEmail 계정 용량이 가득 차서 $toEmail 계정으로 저장합니다"))
            .setAutoCancel(true)
            .setContentIntent(routeIntent(context, 4, "accounts"))
            .build()
        notify(context, ID_DRIVE_SWITCH, n)
    }

    /** 모든 계정이 가득 참 */
    fun driveFull(context: Context, postId: Long, title: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("드라이브 용량 부족")
            .setContentText("업로드를 멈췄어요 · $title")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "연결된 드라이브 계정이 모두 가득 찼어요. 파일은 폰에 보관 중이에요.\n" +
                        "계정을 추가하거나 공간을 비운 뒤 확인 화면에서 다시 저장하세요. · $title"
                )
            )
            .setAutoCancel(true)
            .setContentIntent(routeIntent(context, ID_REVIEW_BASE + postId.toInt(), "review/$postId"))
            .build()
        notify(context, ID_RESULT_BASE + postId.toInt(), n)
    }

    fun updateAvailable(context: Context, release: io.github.arcadownloader.core.ReleaseInfo) {
        val intent = PendingIntent.getActivity(
            context, 3,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_SHOW_UPDATE, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_UPDATE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("업데이트 있음: ${release.tag}")
            .setContentText(release.notes.lineSequence().firstOrNull { it.startsWith("-") }?.removePrefix("-")?.trim() ?: "눌러서 변경 내용 보기")
            .setStyle(NotificationCompat.BigTextStyle().bigText(release.notes.ifBlank { "눌러서 업데이트" }))
            .setAutoCancel(true)
            .setContentIntent(intent)
            .build()
        notify(context, ID_UPDATE, n)
    }

    fun allDone(context: Context, count: Int) {
        val n = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("대기열 전부 완료")
            .setContentText("게시글 ${count}개 처리함")
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        notify(context, ID_ALL_DONE, n)
    }
}
