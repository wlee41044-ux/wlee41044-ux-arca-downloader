package io.github.arcadownloader.viewer

import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import io.github.arcadownloader.ui.thumbFile
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.drive.DriveApi
import io.github.arcadownloader.ui.openDriveUrl
import java.io.File
import kotlinx.coroutines.launch

/** 전체 화면 뷰어: 좌우로 넘기기, 핀치/두 번 탭 확대, [드라이브 앱에서 열기] */
@Composable
fun ViewerDialog(
    post: ArchivePost,
    images: List<ArchiveImage>,
    loads: Map<Int, ImageLoad>,
    startIndex: Int,
    onPageVisible: (IntRange) -> Unit,
    onRetry: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = io.github.arcadownloader.ArcaApp.from(context)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val version by Translations.version.collectAsState()
    /** 텔레그램 번역본으로 바꾼 쪽들 */
    val replaced by androidx.compose.runtime.produceState(emptySet<Long>(), version, images) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Translations.originals(app, post.id).keys.toSet() }
    }
    var restoring by remember { mutableStateOf(false) }
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, (images.size - 1).coerceAtLeast(0))) { images.size }
    LaunchedEffect(pager, images) {
        snapshotFlow { pager.currentPage }.collect { page ->
            val idx = images.getOrNull(page)?.idx ?: return@collect
            onPageVisible(idx - 1..idx + 1)
        }
    }
    io.github.arcadownloader.ui.FullScreenDialog(onDismiss = onDismiss, background = Color.Black, padInsets = false) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { images[it].id }) { page ->
                val img = images[page]
                val load = loads[img.idx]
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val file = load?.file
                    when {
                        file != null && FileNames.isVideo(file.name) -> VideoPage(file, playing = pager.currentPage == page)
                        file != null -> ZoomableImage(file)
                        else -> {
                            // 받는 동안은 썸네일을 흐리게 보여줌
                            img.thumbFile()?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.4f }) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                val err = load?.error
                                if (err != null) {
                                    Text(err, color = Color.White)
                                    Button(onClick = { onRetry(img.idx) }) { Text("다시 시도") }
                                } else {
                                    val pr = load?.progress
                                    if (pr != null && load?.loading == true) CircularProgressIndicator(progress = { pr }, color = Color.White)
                                    else CircularProgressIndicator(color = Color.White)
                                    Text("원본 불러오는 중", color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().safeDrawingPadding().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "닫기", tint = Color.White) }
                Text("${pager.currentPage + 1} / ${images.size}", color = Color.White, modifier = Modifier.weight(1f))
                val current = images.getOrNull(pager.currentPage)
                if (post.storage == io.github.arcadownloader.data.ArchiveStorage.CLOUD) {
                    val link = io.github.arcadownloader.ui.cloudItemUrl(post, current)
                    if (link != null) {
                        OutlinedButton(
                            onClick = { io.github.arcadownloader.ui.openUrl(context, link) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        ) { Text(if (link.contains("t.me")) "텔레그램에서 열기" else "메가에서 열기") }
                    }
                }
                val url = if (post.storage == io.github.arcadownloader.data.ArchiveStorage.CLOUD) null
                else current?.driveFileId?.let(DriveApi::fileUrl) ?: post.driveFolderId?.let(DriveApi::folderUrl)
                if (url != null) {
                    OutlinedButton(
                        onClick = { openDriveUrl(context, url, post.accountEmail) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    ) { Text("드라이브 앱에서 열기") }
                }
            }
            // 지금 보는 쪽이 번역본이면 바로 원본으로
            val shown = images.getOrNull(pager.currentPage)
            if (shown != null && shown.id in replaced) OutlinedButton(
                enabled = !restoring,
                onClick = {
                    restoring = true
                    scope.launch {
                        val note = try {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { TranslationUpload.restorePage(app, post.id, shown.id) }
                            "원본으로 돌렸어요"
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "못 돌렸어요: ${e.message?.take(60)}" }
                        restoring = false
                        android.widget.Toast.makeText(app, note, android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.Black.copy(alpha = 0.6f), contentColor = Color.White),
                modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp),
            ) { Text(if (restoring) "돌리는 중…" else "이 쪽 원본으로 되돌리기") }
        }
    }
}

@Composable
private fun VideoPage(file: File, playing: Boolean) {
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                setVideoPath(file.absolutePath)
                setOnPreparedListener { it.isLooping = true; if (playing) start() }
            }
        },
        update = { v -> if (playing) v.start() else v.pause() },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 핀치/두 번 탭으로 확대. 확대하지 않았을 때 한 손가락 밀기는 페이지 넘기기로 넘겨줌 */
@Composable
fun ZoomableImage(file: File) {
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(file) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                })
            }
            .pointerInput(file) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val multi = event.changes.count { it.pressed } > 1
                        if (multi || scale > 1f) {
                            val newScale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            val pan = event.calculatePan()
                            val maxX = size.width * (newScale - 1f) / 2f
                            val maxY = size.height * (newScale - 1f) / 2f
                            scale = newScale
                            offset = if (newScale == 1f) Offset.Zero
                            else Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = file,
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x; translationY = offset.y
            },
        )
    }
}

/** 그리드 썸네일 위 진행 표시 */
@Composable
fun LoadOverlay(load: ImageLoad?, modifier: Modifier = Modifier) {
    when {
        load == null -> {}
        load.error != null -> Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
            Text(load.error.orEmpty(), color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
        }
        load.file == null -> Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
            val pr = load.progress
            if (load.loading && pr != null) CircularProgressIndicator(progress = { pr }, modifier = Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
            else CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White.copy(alpha = 0.6f), strokeWidth = 2.dp)
        }
    }
}
