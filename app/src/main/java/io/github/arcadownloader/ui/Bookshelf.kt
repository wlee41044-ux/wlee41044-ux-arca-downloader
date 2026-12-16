package io.github.arcadownloader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import io.github.arcadownloader.R
import io.github.arcadownloader.data.ArchivePost
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 서재 모드: 거치형 2단 책 진열대(원목 무늬 텍스처로 렌더링한 그림) 위에 표지가 보이게 책을 기대 세움.
 * 한 단에 5권, 진열대 하나에 10권. 방 전체 화면과 넘기기는 ShelfRoom.kt.
 */
object Bookshelf {
    /** 진열대 그림 가로 : 세로 */
    const val ASPECT = 1260f / 891f

    /** 단 2개 (위부터): 책 자리 가로 시작·끝, 책 바닥, 책 꼭대기 (그림 비율, 렌더링할 때 투영해서 잼) */
    val TIERS: List<FloatArray> = listOf(
        floatArrayOf(0.1386f, 0.8524f, 0.5253f, 0.2983f),
        floatArrayOf(0.1200f, 0.8700f, 0.8991f, 0.6509f),
    )

    /** 단 앞 턱 (책 아래쪽을 가림): 가로 시작·끝, 위, 아래 (그림 비율) */
    val LIPS: List<FloatArray> = listOf(
        floatArrayOf(0.1213f, 0.8787f, 0.4983f, 0.5411f),
        floatArrayOf(0.1015f, 0.8985f, 0.8762f, 0.9212f),
    )

    const val PER_TIER = 5
    val PER_RACK = PER_TIER * TIERS.size

    /** 받침판이 뒤로 기운 각도 (책도 같이 기댐) */
    const val LEAN = 15f

    /** 표지 가로 : 세로 (만화책 단행본) */
    const val COVER_ASPECT = 0.70f

    /** 썸네일이 없을 때 표지 색 */
    private val COLORS = listOf(Color(0xFF3B4A5A), Color(0xFF5A3B3B), Color(0xFF3F5245), Color(0xFF4A4038), Color(0xFF2F2F35))
    fun color(p: ArchivePost): Color = COLORS[abs(p.id.toInt()) % COLORS.size]
}

/** 진열대 하나: 그림 위에 단마다 책 5권을 기대 세우고, 앞 턱을 다시 그려 책 아래를 가림 */
@Composable
internal fun BookRack(
    books: List<ArchiveRow>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    val rack = ImageBitmap.imageResource(R.drawable.display_rack)
    Box(Modifier.fillMaxSize()) {
        Image(rack, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        Layout(content = {
            for (t in Bookshelf.TIERS.indices) {
                val tier = books.drop(t * Bookshelf.PER_TIER).take(Bookshelf.PER_TIER)
                Row(Modifier.layoutId(t), verticalAlignment = Alignment.Bottom) {
                    for (k in 0 until Bookshelf.PER_TIER) {
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                            tier.getOrNull(k)?.let {
                                if (it.video) RackDisc(it, it.post.id in selected, it.post.id == pulledId, onTap, onLongPress)
                                else RackCover(it, it.post.id in selected, it.post.id == pulledId, onTap, onLongPress)
                            }
                        }
                    }
                }
            }
        }) { measurables, constraints ->
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val placeables = measurables.map { m ->
                val r = Bookshelf.TIERS[m.layoutId as Int]
                // 뒤로 기운 책은 앞에서 보면 cos(15°)만큼 짧아 보이므로 원래 높이로 잡고 기울임
                val tierH = (r[2] - r[3]) * h / 0.966f
                m.measure(Constraints.fixed(((r[1] - r[0]) * w).roundToInt(), tierH.roundToInt()))
            }
            layout(w, h) {
                placeables.forEachIndexed { i, pl ->
                    val r = Bookshelf.TIERS[i]
                    pl.place((r[0] * w).roundToInt(), (r[2] * h).roundToInt() - pl.height)
                }
            }
        }
        // 앞 턱: 같은 그림의 그 부분만 책 위에 다시 그림
        Canvas(Modifier.fillMaxSize()) {
            for (l in Bookshelf.LIPS) {
                drawImage(
                    rack,
                    srcOffset = IntOffset((l[0] * rack.width).roundToInt(), (l[2] * rack.height).roundToInt()),
                    srcSize = IntSize(((l[1] - l[0]) * rack.width).roundToInt(), ((l[3] - l[2]) * rack.height).roundToInt()),
                    dstOffset = IntOffset((l[0] * size.width).roundToInt(), (l[2] * size.height).roundToInt()),
                    dstSize = IntSize(((l[1] - l[0]) * size.width).roundToInt(), ((l[3] - l[2]) * size.height).roundToInt()),
                )
            }
        }
        // 앞 턱에 붙인 제목 스티커 (책마다 그 아래)
        Layout(content = {
            for (t in Bookshelf.TIERS.indices) {
                val tier = books.drop(t * Bookshelf.PER_TIER).take(Bookshelf.PER_TIER)
                Row(Modifier.layoutId(t), verticalAlignment = Alignment.CenterVertically) {
                    for (k in 0 until Bookshelf.PER_TIER) {
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            tier.getOrNull(k)?.let { TitleSticker(it, onTap) }
                        }
                    }
                }
            }
        }) { measurables, constraints ->
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val placeables = measurables.map { m ->
                val r = Bookshelf.TIERS[m.layoutId as Int]
                val lip = Bookshelf.LIPS[m.layoutId as Int]
                m.measure(Constraints.fixed(((r[1] - r[0]) * w).roundToInt(), ((lip[3] - lip[2]) * h).roundToInt()))
            }
            layout(w, h) {
                placeables.forEachIndexed { i, pl ->
                    pl.place((Bookshelf.TIERS[i][0] * w).roundToInt(), (Bookshelf.LIPS[i][2] * h).roundToInt())
                }
            }
        }
    }
}

/** 앞 턱에 붙인 종이 스티커: 제목 한 줄 (조금씩 삐뚤게) */
@Composable
private fun TitleSticker(row: ArchiveRow, onTap: (ArchiveRow) -> Unit) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth(0.84f)
            .fillMaxHeight(0.8f)
            .graphicsLayer { rotationZ = ((row.post.id * 37 % 7) - 3) * 0.5f }
            .shadow(1.dp, RoundedCornerShape(1.dp))
            .background(Color(0xFFFBF7EC))
            .clickable { onTap(row) }
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        val fs = (maxHeight.value * 0.62f).coerceIn(5f, 12f).sp
        Text(
            row.post.title, color = Color(0xFF2B2622), fontSize = fs, lineHeight = fs, maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            style = androidx.compose.ui.text.TextStyle(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)),
        )
    }
}

/** 진열대에 기대 세운 책: 아래를 축으로 뒤로 기울임 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RackCover(
    row: ArchiveRow,
    isSelected: Boolean,
    pulled: Boolean,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    // 꺼낼 때: 똑바로 일어서며 위로 빠지고 사라짐
    val lift by animateFloatAsState(if (pulled) 1f else 0f, tween(260, easing = FastOutSlowInEasing), label = "lift")
    val density = LocalDensity.current
    Box(
        Modifier
            .padding(horizontal = 3.dp)
            .fillMaxHeight()
            .aspectRatio(Bookshelf.COVER_ASPECT, matchHeightConstraintsFirst = true)
            .graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 1f)
                rotationX = Bookshelf.LEAN * (1f - lift)
                cameraDistance = 14f * density.density
                translationY = -with(density) { 22.dp.toPx() } * lift
                alpha = 1f - lift
            }
            .shadow(5.dp, RoundedCornerShape(topStart = 1.dp, bottomStart = 1.dp, topEnd = 2.dp, bottomEnd = 2.dp))
            .background(Color(0xFFF1ECE2))
            .then(if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary) else Modifier)
            .combinedClickable(onClick = { onTap(row) }, onLongClick = { onLongPress(row) }),
    ) {
        CoverFace(row, Modifier.fillMaxSize().padding(end = 1.5.dp))
        // 종이 단면
        Box(
            Modifier.align(Alignment.CenterEnd).width(1.5.dp).fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(Color(0xFFD8D0C0), Color(0xFFFFFFFF), Color(0xFFCFC6B4)))),
        )
    }
}

/** 영상 글: 진열대에 기대 세운 디스크 케이스 (표지에 첫 영상 썸네일) */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RackDisc(
    row: ArchiveRow,
    isSelected: Boolean,
    pulled: Boolean,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    val lift by animateFloatAsState(if (pulled) 1f else 0f, tween(260, easing = FastOutSlowInEasing), label = "lift")
    val density = LocalDensity.current
    Box(
        Modifier
            .padding(horizontal = 3.dp)
            .fillMaxHeight()
            .aspectRatio(Disc.CASE_ASPECT, matchHeightConstraintsFirst = true)
            .graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 1f)
                rotationX = Bookshelf.LEAN * (1f - lift)
                cameraDistance = 14f * density.density
                translationY = -with(density) { 22.dp.toPx() } * lift
                alpha = 1f - lift
            }
            .shadow(5.dp, RoundedCornerShape(2.dp))
            .then(if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)) else Modifier)
            .combinedClickable(onClick = { onTap(row) }, onLongClick = { onLongPress(row) }),
    ) {
        // 디스크 케이스: 표지에 첫 영상 썸네일
        DiscCaseArt(row.post.title, row.post.id, Modifier.fillMaxSize(), thumb = row.thumb, titleSize = 5.sp)
    }
}

/** 표지: 첫 장 썸네일 + 책등 쪽 접힌 자국과 광택 */
@Composable
private fun CoverFace(row: ArchiveRow, modifier: Modifier, titleSize: Int = 8) {
    val p = row.post
    Box(modifier.background(Bookshelf.color(p))) {
        row.thumb?.let {
            AsyncImage(model = File(it), contentDescription = p.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } ?: Text(
            p.title, color = Color(0xFFEDE6D8), fontSize = titleSize.sp, fontWeight = FontWeight.Bold, maxLines = 4,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(4.dp),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.35f), 0.05f to Color.White.copy(alpha = 0.22f), 0.09f to Color.Black.copy(alpha = 0.12f),
                    0.14f to Color.Transparent, 0.7f to Color.White.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.1f),
                ),
            ),
        )
    }
}

/**
 * 꺼낸 책: 진열대에서 기운 채로 빠져나와 똑바로 서며 다가옴.
 * [읽기](또는 표지 누르기) → 책이 다가오며 읽기 화면으로 (읽기 화면은 덮인 책 표지부터).
 * 영상 글은 디스크 케이스: [열기] → 커지며 디스크 화면으로 (onRead 를 부르는 쪽이 화면을 고름).
 */
@Composable
fun PulledBook(
    row: ArchiveRow,
    category: String?,
    onRead: () -> Unit,
    onInfo: () -> Unit,
    onPutBack: () -> Unit,
    /** [번역하기] (번역할 수 있는 책만, 없으면 버튼 안 보임) */
    onTranslate: (() -> Unit)? = null,
) {
    val p = row.post
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    val open = remember { Animatable(0f) }
    var opening by remember { mutableStateOf(false) }
    LaunchedEffect(row.post.id) { pull.animateTo(1f, tween(480, easing = FastOutSlowInEasing)) }
    fun close() {
        if (opening) return
        scope.launch {
            pull.animateTo(0f, tween(280))
            onPutBack()
        }
    }
    fun read() {
        if (opening) return
        opening = true
        scope.launch {
            open.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
            onRead()
        }
    }
    FullScreenDialog(onDismiss = { close() }, padInsets = false) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f * pull.value))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (row.video) {
                    // 디스크 케이스: 빠져나와 다가오고, [열기]하면 커지며 들어감 (펼치는 건 디스크 화면에서)
                    Box(
                        Modifier
                            .fillMaxWidth(0.62f)
                            .aspectRatio(Disc.CASE_ASPECT)
                            .graphicsLayer {
                                val t = pull.value
                                translationY = (1f - t) * 700f
                                rotationX = (1f - t) * Bookshelf.LEAN * 2
                                rotationZ = (1f - t) * -6f
                                val sc = (0.35f + 0.65f * t) * (1f + 0.35f * open.value)
                                scaleX = sc
                                scaleY = sc
                                alpha = t * (1f - open.value * 0.6f)
                                cameraDistance = 14f * density
                            }
                            .shadow(14.dp, RoundedCornerShape(4.dp))
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { read() },
                    ) {
                        DiscCaseArt(p.title, p.id, Modifier.fillMaxSize(), thumb = row.thumb, titleSize = 13.sp)
                    }
                } else {
                    Box(
                        Modifier
                            .fillMaxWidth(0.62f)
                            .aspectRatio(Bookshelf.COVER_ASPECT)
                            .graphicsLayer {
                                val t = pull.value
                                translationY = (1f - t) * 700f
                                rotationX = (1f - t) * Bookshelf.LEAN * 2
                                rotationZ = (1f - t) * -6f
                                scaleX = 0.35f + 0.65f * t
                                scaleY = 0.35f + 0.65f * t
                                alpha = t
                                cameraDistance = 14f * density
                            },
                    ) {
                        // 표지 밑의 첫 장 (표지가 펼쳐지면 보임)
                        Box(
                            Modifier.fillMaxSize().shadow(12.dp, RoundedCornerShape(2.dp)).background(Color(0xFFF7F3EA)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                p.title, color = Color(0xFF3A342C), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                                maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(16.dp),
                            )
                            Box(
                                Modifier.align(Alignment.CenterStart).fillMaxHeight().width(18.dp)
                                    .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.18f), Color.Transparent))),
                            )
                        }
                        // 표지: 왼쪽(책등)을 축으로 펼쳐짐. 반 넘게 넘어가면 뒷면이라 숨김
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    // 읽기 화면이 덮인 책(표지)부터 시작하니 여기서는 펼치지 않고 커지며 들어감
                                    val sc = 1f + 0.35f * open.value
                                    scaleX = sc
                                    scaleY = sc
                                    alpha = 1f - open.value * 0.6f
                                }
                                .shadow(14.dp, RoundedCornerShape(topStart = 2.dp, bottomStart = 2.dp, topEnd = 4.dp, bottomEnd = 4.dp))
                                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { read() },
                        ) {
                            CoverFace(row, Modifier.fillMaxSize(), titleSize = 16)
                        }
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer { alpha = (pull.value - open.value * 2f).coerceIn(0f, 1f) },
                ) {
                    Text(
                        p.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp),
                    )
                    Text(
                        listOfNotNull(if (row.video) "영상 디스크 · 파일 ${p.imageCount}개" else "${p.imageCount}장", storageLabel(p), category?.let { "분류: $it" }).joinToString(" · "),
                        color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Button(onClick = { read() }) { Text(if (row.video) "열기" else "읽기") }
                        OutlinedButton(onClick = { if (!opening) onInfo() }) { Text("글 정보", color = Color.White) }
                        if (onTranslate != null) OutlinedButton(onClick = { if (!opening) onTranslate() }) { Text("번역하기", color = Color.White) }
                    }
                    TextButton(onClick = { close() }) { Text("다시 꽂기", color = Color.White) }
                }
            }
        }
    }
}
