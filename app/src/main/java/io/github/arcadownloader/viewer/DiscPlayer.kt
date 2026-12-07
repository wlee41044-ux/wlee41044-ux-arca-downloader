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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.ui.ArchiveViewModel
import io.github.arcadownloader.ui.Disc
import io.github.arcadownloader.ui.DiscArt
import io.github.arcadownloader.ui.DiscCaseArt
import io.github.arcadownloader.ui.rememberDiscSpin
import kotlinx.coroutines.launch
import java.io.File

/**
 * 영상 글 (서재 모드의 디스크 케이스 [열기]).
 * 케이스가 펼쳐지면 왼쪽은 표지 안쪽(첫 영상 썸네일 + 제목), 오른쪽은 영상마다 디스크 한 장 (한 면 6장, 넘으면 다음 장).
 * 디스크를 누르면 그 영상 하나만 받으며 디스크가 돌고, 다 받으면 디스크가 영상 화면으로 커짐.
 */
@Composable
fun DiscPlayer(
    archiveVm: ArchiveViewModel,
    viewer: ViewerViewModel,
    archiveId: Long,
    onClose: () -> Unit,
) {
    // 만들자마자 정해야 처음부터 아무것도 안 받음 (고른 디스크만)
    remember { viewer.onlyVisible = true }
    val post by archiveVm.observe(archiveId).collectAsState(initial = null)
    val images by archiveVm.observeImages(archiveId).collectAsState(initial = emptyList())
    val loads by viewer.loads.collectAsStateWithLifecycle()
    val tracks = images.filter { FileNames.isVideo(it.fileName) }
    val sheets = tracks.chunked(Disc.PER_PAGE).ifEmpty { listOf(emptyList()) }
    val p = post
    val local = p != null && !ArchiveStorage.isDrive(p.storage) && p.storage != ArchiveStorage.CLOUD
    /** 재생 중인 영상 (ArchiveImage.idx), 없으면 케이스 화면 */
    var playing by rememberSaveable { mutableStateOf<Int?>(null) }
    var opened by rememberSaveable { mutableStateOf(false) }
    /** 디스크 고르기·빼기 (꾹 누른 디스크가 골라진 채로 열림) */
    var picking by remember { mutableStateOf<ArchiveImage?>(null) }
    var pickingAll by remember { mutableStateOf(false) }
    var thumbing by rememberSaveable { mutableStateOf(false) }
    val open = remember { Animatable(if (opened) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!opened) {
            open.animateTo(1f, tween(750, easing = FastOutSlowInEasing))
            opened = true
        }
    }
    LaunchedEffect(playing) { viewer.setVisible(playing?.let { it..it } ?: IntRange.EMPTY) }
    BackHandler { if (playing != null) playing = null else onClose() }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF2A2522), Color(0xFF15110F)))),
    ) {
        val pageW = minOf(maxWidth * 0.48f, (maxHeight - 120.dp) * Disc.CASE_ASPECT)
        val pageH = pageW / Disc.CASE_ASPECT
        val spreadX = (maxWidth - pageW * 2) / 2
        val spreadY = (maxHeight - pageH) / 2
        val pager = rememberPagerState { sheets.size }
        val scope = rememberCoroutineScope()
        val o = open.value
        // 펼친 케이스 (닫혀 있을 땐 오른쪽 면만 가운데로)
        Box(
            Modifier.offset(spreadX, spreadY).size(pageW * 2, pageH)
                .graphicsLayer { translationX = -size.width / 4f * (1f - o) },
        ) {
            // 오른쪽: 디스크 꽂는 판
            Box(
                Modifier.offset(pageW, 0.dp).size(pageW, pageH).shadow(10.dp, RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF1A1B1E), Color(0xFF2A2C30)))),
            ) {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { s ->
                    DiscTray(sheets[s], s * Disc.PER_PAGE, archiveId, onPick = { playing = it.idx }, onLong = { picking = it })
                }
            }
            // 왼쪽: 표지 안쪽 (뚜껑이 반 넘게 열리면 보임)
            if (o > 0.5f) {
                Box(
                    Modifier.size(pageW, pageH)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(1f, 0.5f)
                            rotationY = 180f * (1f - o)
                            cameraDistance = 16f * density
                        }
                        .shadow(10.dp, RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFF2A2C30), Color(0xFF1A1B1E)))),
                ) {
                    CoverInside(p?.title.orEmpty(), tracks.firstOrNull()?.thumbPath ?: images.firstOrNull()?.thumbPath, tracks.size)
                }
            } else {
                // 뚜껑 앞면: 가운데(등)를 축으로 왼쪽으로 넘어감
                Box(
                    Modifier.offset(pageW, 0.dp).size(pageW, pageH)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            rotationY = -180f * o
                            cameraDistance = 16f * density
                        }
                        .shadow(12.dp, RoundedCornerShape(6.dp)),
                ) {
                    DiscCaseArt(p?.title.orEmpty(), archiveId, Modifier.fillMaxSize(), thumb = tracks.firstOrNull()?.thumbPath ?: images.firstOrNull()?.thumbPath, titleSize = 13.sp)
                }
            }
        }
        // 위: 닫기 + 제목
        Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "닫기", tint = Color.White) }
            Text(p?.title.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (tracks.size > 1) TextButton(onClick = { pickingAll = true }) { Text("디스크 고르기·빼기", color = Color.White, fontSize = 13.sp) }
        }
        // 아래: 장 넘기기
        if (sheets.size > 1) {
            Row(
                Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 8.dp)
                    .graphicsLayer { alpha = o },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }, enabled = pager.currentPage > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "앞 장", tint = Color.White)
                }
                Text("${pager.currentPage + 1} / ${sheets.size}장", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }, enabled = pager.currentPage < sheets.size - 1) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "다음 장", tint = Color.White)
                }
            }
        }
        // 예전에 저장해서 썸네일이 없는 영상: 받아서 만들기 (한 번 받으면 다음부터는 바로 보임)
        val noThumb = tracks.filter { it.thumbPath == null }
        if (o >= 1f && !local && p != null && noThumb.isNotEmpty() && playing == null) {
            val busy = noThumb.count { loads[it.idx]?.loading == true }
            Column(
                Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 44.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (thumbing) {
                    Text(
                        "썸네일 만드는 중 · 남은 영상 ${noThumb.size}개" + if (busy > 0) " (받는 중)" else "",
                        color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp,
                    )
                } else {
                    TextButton(onClick = { thumbing = true; viewer.fetchForThumbs(noThumb.map { it.idx }) }) {
                        Text(
                            "썸네일 없는 영상 ${noThumb.size}개 · 받아서 만들기 (${io.github.arcadownloader.core.Sizes.human(noThumb.sumOf { it.size })})",
                            color = Color.White, fontSize = 12.sp,
                        )
                    }
                }
            }
        }
        if (o >= 1f && p != null && tracks.isEmpty()) {
            Text("이 글에는 영상이 없어요", color = Color.White, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 60.dp))
        }

        // 고른 디스크 재생
        val chosen = playing?.let { idx -> tracks.firstOrNull { it.idx == idx } }
        if (chosen != null) {
            key(chosen.idx) {
                Playing(
                    track = chosen,
                    number = tracks.indexOf(chosen) + 1,
                    total = tracks.size,
                    archiveId = archiveId,
                    load = loads[chosen.idx],
                    local = local,
                    onRetry = { viewer.retry(chosen.idx) },
                    onPrev = { tracks.getOrNull(tracks.indexOf(chosen) - 1)?.let { playing = it.idx } },
                    onNext = { tracks.getOrNull(tracks.indexOf(chosen) + 1)?.let { playing = it.idx } },
                    onBack = { playing = null },
                )
            }
        }
    }
    if (pickingAll || picking != null) {
        val first = picking
        PagePicker(
            items = tracks, unit = "개", startAt = first?.let { tracks.indexOf(it) } ?: 0,
            initial = setOfNotNull(first?.id), aspect = 1f,
            onOpen = { i -> picking = null; pickingAll = false; tracks.getOrNull(i)?.let { playing = it.idx } },
            onRemove = { archiveVm.removePages(archiveId, it) },
            onClose = { picking = null; pickingAll = false },
        )
    }
}

/** 표지 안쪽: 첫 영상 썸네일 크게 + 제목 + 영상 수 */
@Composable
private fun CoverInside(title: String, thumb: String?, count: Int) {
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(3.dp)).background(Color(0xFF101114)),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) AsyncImage(model = File(thumb), contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text("썸네일 없음", color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
        }
        Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
        Text("영상 ${count}개", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
    }
}

/** 디스크 판 한 면: 2열 × 3줄 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DiscTray(list: List<ArchiveImage>, start: Int, seed: Long, onPick: (ArchiveImage) -> Unit, onLong: (ArchiveImage) -> Unit = {}) {
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.SpaceEvenly) {
        for (r in 0 until 3) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                for (c in 0 until 2) {
                    val k = r * 2 + c
                    val t = list.getOrNull(k)
                    Box(
                        Modifier.weight(1f).fillMaxHeight().padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.3f))
                            .then(if (t != null) Modifier.combinedClickable(onClick = { onPick(t) }, onLongClick = { onLong(t) }) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        // 디스크를 끼우는 가운데 돌기 자리
                        if (t != null) {
                            DiscArt(t.thumbPath, seed + start + k, Modifier.padding(3.dp), label = "${start + k + 1}")
                            Text(
                                "${start + k + 1}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.TopStart).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 디스크 하나 재생: 가운데서 돌며 받기 → 다 받으면 영상 화면으로 커짐 */
@Composable
private fun Playing(
    track: ArchiveImage,
    number: Int,
    total: Int,
    archiveId: Long,
    load: ImageLoad?,
    local: Boolean,
    onRetry: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
) {
    val enter = remember { Animatable(0f) }
    val expand = remember { Animatable(0f) }
    val file = load?.file?.takeIf { FileNames.isVideo(it.name) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
    LaunchedEffect(file != null) { if (file != null) expand.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
    val spin by rememberDiscSpin(file == null && !local && load?.error == null)
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f * enter.value))
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {},
    ) {
        val e = expand.value
        val discD = minOf(maxWidth, maxHeight) * 0.6f
        val vw = maxWidth
        val vh = minOf(maxWidth * 9f / 16f, maxHeight)
        val w = lerp(discD, vw, e)
        val h = lerp(discD, vh, e)
        Box(
            Modifier.offset((maxWidth - w) / 2, (maxHeight - h) / 2).size(w, h)
                .graphicsLayer {
                    val sc = 0.4f + 0.6f * enter.value
                    scaleX = sc
                    scaleY = sc
                    alpha = enter.value
                }
                .clip(RoundedCornerShape(percent = (50 * (1f - e)).toInt()))
                .background(if (e > 0f) Color.Black else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            if (e < 1f) DiscArt(track.thumbPath, archiveId + number - 1, Modifier.size(discD).graphicsLayer { alpha = 1f - e }, label = "$number", spin = spin)
            if (file != null) key(file) { DiscVideo(file, controls = e >= 1f, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = e }) }
        }
        // 받는 상태
        if (file == null) {
            Column(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp).safeDrawingPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val err = load?.error
                when {
                    local -> Text("기기에 저장한 영상은 갤러리에서 봐 주세요", color = Color.White, textAlign = TextAlign.Center)
                    err != null -> {
                        Text(err, color = Color.White, textAlign = TextAlign.Center)
                        Button(onClick = onRetry) { Text("다시 시도") }
                    }
                    else -> {
                        val pr = load?.progress
                        if (pr != null) CircularProgressIndicator(progress = { pr }, color = Color.White, modifier = Modifier.size(28.dp))
                        Text(
                            if (pr != null) "디스크 읽는 중 ${(pr * 100).toInt()}%" else "디스크 읽는 중",
                            color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp,
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.Close, "케이스로", tint = Color.White) }
            Text("디스크 $number / $total", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (total > 1) {
                TextButton(onClick = onPrev, enabled = number > 1) { Text("이전", color = Color.White) }
                TextButton(onClick = onNext, enabled = number < total) { Text("다음", color = Color.White) }
            }
        }
    }
}

/** 영상: 비율을 지키며 가운데. 다 커진 뒤엔 누르면 재생 막대 */
@Composable
private fun DiscVideo(file: File, controls: Boolean, modifier: Modifier) {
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
        modifier = modifier,
    )
}

private class VideoHolder(val video: VideoView) {
    var controls = false
}
