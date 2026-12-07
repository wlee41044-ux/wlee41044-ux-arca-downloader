package io.github.arcadownloader.viewer

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.ui.ArchiveViewModel
import io.github.arcadownloader.ui.Cassette
import io.github.arcadownloader.ui.CassetteArt
import io.github.arcadownloader.ui.rememberReelSpin
import java.io.File

/**
 * 영상 글 재생 (서재 모드의 카세트테이프 [재생]).
 * 카세트가 화면 가운데 나오고, 영상을 받는 동안 릴이 돌며 테이프가 감김 → 다 받으면
 * 카세트 창(사각형)이 커지면서 그대로 영상 화면이 됨. 영상이 여러 개면 [이전]/[다음].
 */
@Composable
fun TapePlayer(
    archiveVm: ArchiveViewModel,
    viewer: ViewerViewModel,
    archiveId: Long,
    onClose: () -> Unit,
) {
    val post by archiveVm.observe(archiveId).collectAsState(initial = null)
    val images by archiveVm.observeImages(archiveId).collectAsState(initial = emptyList())
    val loads by viewer.loads.collectAsStateWithLifecycle()
    val tracks = images.filter { FileNames.isVideo(it.fileName) }
    var track by rememberSaveable { mutableIntStateOf(0) }
    /** 0 = 카세트, 1 = 창이 영상 화면으로 다 커짐 */
    val expand = remember { Animatable(0f) }
    var expanded by rememberSaveable { mutableStateOf(false) }

    BackHandler(onBack = onClose)
    val current = tracks.getOrNull(track)
    val load = current?.let { loads[it.idx] }
    val file = load?.file
    val p = post
    val local = p != null && !ArchiveStorage.isDrive(p.storage) && p.storage != ArchiveStorage.CLOUD

    LaunchedEffect(current?.idx) { current?.let { viewer.setVisible(it.idx..it.idx) } }
    // 받고 나면 창이 커짐 (한 번만; 다음 트랙은 화면 안에서 바뀜)
    LaunchedEffect(file != null) {
        if (expanded) { expand.snapTo(1f); return@LaunchedEffect }
        if (file != null) {
            expand.animateTo(1f, tween(850, easing = FastOutSlowInEasing))
            expanded = true
        }
    }
    val spin by rememberReelSpin(file == null && !local && load?.error == null)

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF111111))) {
        val sw = maxWidth
        val sh = maxHeight
        val e = expand.value
        // 처음 카세트 크기와 자리 (화면 가운데)
        val cw = minOf(sw * 0.86f, sh * 0.45f * Cassette.ASPECT)
        val ch = cw / Cassette.ASPECT
        val cx = (sw - cw) / 2
        val cy = (sh - ch) / 2
        // 카세트 창 → 영상 화면 (화면 너비, 16:9, 가운데)
        val winW = cw * (Cassette.WIN_R - Cassette.WIN_L)
        val winH = ch * (Cassette.WIN_B - Cassette.WIN_T)
        val winX = cx + cw * Cassette.WIN_L
        val winY = cy + ch * Cassette.WIN_T
        val tw = sw
        val th = minOf(sw * 9f / 16f, sh)
        val tx = 0.dp
        val ty = (sh - th) / 2

        // 카세트: 창을 중심으로 커지면서 사라짐
        if (e < 1f) {
            val grow = 1f + (tw / winW - 1f) * e
            Box(
                Modifier
                    .offset(cx, cy)
                    .size(cw, ch)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0.5f, (Cassette.WIN_T + Cassette.WIN_B) / 2f)
                        scaleX = grow
                        scaleY = grow
                        translationY = ((sh / 2 - (winY + winH / 2)) * e).toPx()
                        alpha = 1f - e * e
                    },
            ) {
                CassetteArt(p?.title.orEmpty(), archiveId, Modifier.fillMaxSize(), spin = spin, wound = 0.65f - 0.4f * (load?.progress ?: 0f), titleSize = 13.sp, thumb = images.firstOrNull()?.thumbPath)
            }
        }

        // 영상 화면 (창에서 시작해 커짐)
        if (file != null || expanded) {
            val x = lerp(winX, tx, e)
            val y = lerp(winY, ty, e)
            val w = lerp(winW, tw, e)
            val h = lerp(winH, th, e)
            Box(
                Modifier
                    .offset(x, y)
                    .size(w, h)
                    .clip(RoundedCornerShape(lerp(8.dp, 0.dp, e)))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (file != null && FileNames.isVideo(file.name)) {
                    key(file) { TapeVideo(file, controls = expanded) }
                } else {
                    TrackStatus(load, onRetry = { current?.let { viewer.retry(it.idx) } })
                }
            }
        } else {
            // 받는 중 / 못 여는 이유 (카세트 아래)
            Column(
                Modifier.offset(0.dp, cy + ch + 20.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when {
                    p == null -> {}
                    local -> Text("기기에 저장한 영상은 갤러리에서 봐 주세요", color = Color.White, textAlign = TextAlign.Center)
                    tracks.isEmpty() -> Text("이 글에는 영상이 없어요", color = Color.White)
                    else -> TrackStatus(load, onRetry = { current?.let { viewer.retry(it.idx) } })
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "닫기", tint = Color.White) }
            Text(p?.title.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (tracks.size > 1) {
                TextButton(onClick = { track-- }, enabled = track > 0) { Text("이전", color = Color.White) }
                Text("${track + 1} / ${tracks.size}", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                TextButton(onClick = { track++ }, enabled = track < tracks.size - 1) { Text("다음", color = Color.White) }
            }
        }
    }
}

@Composable
private fun TrackStatus(load: ImageLoad?, onRetry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val err = load?.error
        if (err != null) {
            Text(err, color = Color.White, textAlign = TextAlign.Center)
            Button(onClick = onRetry) { Text("다시 시도") }
        } else {
            val pr = load?.progress
            if (load?.loading == true && pr != null) {
                CircularProgressIndicator(progress = { pr }, color = Color.White, modifier = Modifier.size(28.dp))
                Text("테이프 감는 중 ${(pr * 100).toInt()}%", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
            } else {
                Text("테이프 감는 중", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
            }
        }
    }
}

/** 영상: 비율을 지키며 가운데. 다 커진 뒤엔 누르면 재생 막대(멈춤·되감기) */
@Composable
private fun TapeVideo(file: File, controls: Boolean) {
    AndroidView(
        factory = { ctx ->
            FrameLayout(ctx).apply {
                val v = VideoView(ctx)
                addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                v.setVideoPath(file.absolutePath)
                v.setOnPreparedListener { v.start() }
                tag = VideoHolder(v)
            }
        },
        update = { fl ->
            val h = fl.tag as VideoHolder
            if (controls && !h.controls) {
                h.video.setMediaController(MediaController(fl.context).also { it.setAnchorView(fl) })
                h.controls = true
            }
        },
        onRelease = { fl -> (fl.tag as? VideoHolder)?.video?.stopPlayback() },
        modifier = Modifier.fillMaxSize(),
    )
}

private class VideoHolder(val video: VideoView) {
    var controls = false
}
