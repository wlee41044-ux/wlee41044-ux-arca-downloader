package io.github.arcadownloader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import io.github.arcadownloader.R
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/**
 * 책장: 진짜 책장 3D 모델(Poly Haven "Wooden Display Shelves 01", CC0)을 바로 앞에서 찍은 그림 위에
 * 칸마다 만화책을 꽂음. 칸이 다 차면 아래에 책장을 하나 더.
 */
object Bookshelf {
    /** 그림 가로 : 세로 */
    const val ASPECT = 1158f / 1617f

    /** 칸 9개 (위 단부터 왼쪽부터): 책 앞면 기준 가로 시작·끝, 칸 바닥, 칸 천장 (그림 비율) */
    val SLOTS: List<FloatArray> = listOf(
        floatArrayOf(0.0675f, 0.3348f, 0.2774f, 0.0476f), floatArrayOf(0.3655f, 0.6345f, 0.2774f, 0.0476f), floatArrayOf(0.6652f, 0.9325f, 0.2774f, 0.0476f),
        floatArrayOf(0.0675f, 0.3348f, 0.5061f, 0.2866f), floatArrayOf(0.3655f, 0.6345f, 0.5061f, 0.2866f), floatArrayOf(0.6652f, 0.9325f, 0.5061f, 0.2866f),
        floatArrayOf(0.0675f, 0.3348f, 0.7354f, 0.5152f), floatArrayOf(0.3655f, 0.6345f, 0.7354f, 0.5152f), floatArrayOf(0.6652f, 0.9325f, 0.7354f, 0.5152f),
    )
    val SLOTS_PER_CASE = SLOTS.size

    /** 책 높이 = 칸 높이의 72% (만화책 단행본) */
    const val BOOK_HEIGHT = 0.72f
    val GAP = 1.dp

    /** 띠 색 (만화책 책등처럼 또렷한 색) */
    private val BANDS = listOf(
        Color(0xFFD6336C), Color(0xFF1971C2), Color(0xFFE8590C), Color(0xFF2B8A3E), Color(0xFF7048E8),
        Color(0xFFC92A2A), Color(0xFF0B7285), Color(0xFF5F3DC4), Color(0xFFE67700), Color(0xFF343A40),
    )

    fun hash(p: io.github.arcadownloader.data.ArchivePost) = abs((p.id * 2654435761L + p.title.hashCode()).toInt())

    fun band(p: io.github.arcadownloader.data.ArchivePost): Color = BANDS[hash(p) % BANDS.size]

    /** 책 두께: 장수가 많을수록 두껍게 (11~22dp) */
    fun thickness(p: io.github.arcadownloader.data.ArchivePost): Dp = (11 + p.imageCount.coerceIn(1, 150) * 11 / 150).dp

    /** 칸 너비 (책장 그림 너비 기준, 가장 좁은 칸) */
    fun slotWidth(caseWidth: Dp): Dp = caseWidth * SLOTS.minOf { it[1] - it[0] } - 4.dp

    /** 칸 너비에 맞게 책을 칸별로 나누기 */
    fun pack(rows: List<ArchiveRow>, slotWidth: Dp): List<List<ArchiveRow>> {
        val slots = mutableListOf<MutableList<ArchiveRow>>()
        var cur = mutableListOf<ArchiveRow>()
        var used = 0.dp
        for (r in rows) {
            val w = thickness(r.post) + GAP
            if (cur.isNotEmpty() && used + w > slotWidth) {
                slots += cur
                cur = mutableListOf()
                used = 0.dp
            }
            cur += r
            used += w
        }
        if (cur.isNotEmpty()) slots += cur
        return slots
    }
}

/** 책장 하나: 책장 사진 위에 칸마다 책 */
@Composable
fun BookCase(
    number: Int,
    slots: List<List<ArchiveRow>>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text("책장 $number", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(
            Modifier
                .padding(top = 4.dp)
                .fillMaxWidth()
                .aspectRatio(Bookshelf.ASPECT)
                .clip(RoundedCornerShape(6.dp)),
        ) {
            Image(
                painterResource(R.drawable.bookcase_front), contentDescription = null,
                contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize(),
            )
            Layout(content = {
                for (i in 0 until Bookshelf.SLOTS_PER_CASE) {
                    val books = slots.getOrNull(i).orEmpty()
                    Box(Modifier.layoutId(i)) {
                        if (books.isNotEmpty()) Cubby(books, selected, pulledId, onTap, onLongPress)
                    }
                }
            }) { measurables, constraints ->
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                val placeables = measurables.map { m ->
                    val r = Bookshelf.SLOTS[m.layoutId as Int]
                    val sw = ((r[1] - r[0]) * w).toInt()
                    val sh = ((r[2] - r[3]) * h).toInt()
                    m.measure(Constraints.fixed(sw, sh))
                }
                layout(w, h) {
                    placeables.forEachIndexed { i, pl ->
                        val r = Bookshelf.SLOTS[i]
                        pl.place((r[0] * w).toInt(), (r[3] * h).toInt())
                    }
                }
            }
        }
    }
}

/** 칸 하나: 바닥에 책을 세우고, 위 LED 불빛과 양옆 그늘을 덧칠 */
@Composable
private fun Cubby(
    books: List<ArchiveRow>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .drawWithContent {
                drawContent()
                // LED 가 위에서 비추는 따뜻한 빛, 칸 옆판 그늘
                drawRect(Brush.verticalGradient(listOf(Color(0x33FFC27A), Color.Transparent), endY = size.height * 0.55f))
                drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.18f), Color.Transparent), endX = 10.dp.toPx()))
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.18f)), startX = size.width - 10.dp.toPx(), endX = size.width))
            }
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        val bookH = maxHeight * Bookshelf.BOOK_HEIGHT
        Row(horizontalArrangement = Arrangement.spacedBy(Bookshelf.GAP), verticalAlignment = Alignment.Bottom) {
            for (b in books) MangaSpine(b, bookH, b.post.id in selected, b.post.id == pulledId, onTap, onLongPress)
        }
    }
}

/** 만화책 책등: 흰 바탕, 위에 표지 그림 조각, 색 띠, 옆으로 누운 제목, 권 번호(장수), 아래 띠 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MangaSpine(
    row: ArchiveRow,
    height: Dp,
    isSelected: Boolean,
    pulled: Boolean,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    val p = row.post
    val band = Bookshelf.band(p)
    val w = Bookshelf.thickness(p)
    // 꺼낼 때: 위로 빠지면서 사라짐
    val lift by animateFloatAsState(if (pulled) 1f else 0f, tween(260, easing = FastOutSlowInEasing), label = "lift")
    val density = LocalDensity.current
    Column(
        Modifier
            .width(w)
            .height(height * (0.97f + (Bookshelf.hash(p) % 4) / 100f))
            .graphicsLayer {
                translationY = -with(density) { 26.dp.toPx() } * lift
                alpha = 1f - lift
            }
            .shadow(2.dp, RoundedCornerShape(1.dp))
            .background(Color(0xFFF6F2EA))
            .drawWithContent {
                drawContent()
                // 둥근 책등 음영
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.28f), 0.22f to Color.White.copy(alpha = 0.12f),
                        0.5f to Color.Transparent, 0.82f to Color.Black.copy(alpha = 0.06f), 1f to Color.Black.copy(alpha = 0.3f),
                    ),
                )
            }
            .then(if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary) else Modifier)
            .combinedClickable(onClick = { onTap(row) }, onLongClick = { onLongPress(row) }),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 표지 그림 조각
        Box(Modifier.fillMaxWidth().height(height * 0.17f).background(band.copy(alpha = 0.35f))) {
            row.thumb?.let {
                AsyncImage(model = File(it), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(band))
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 3.dp), contentAlignment = Alignment.Center) {
            Text(
                p.title, color = band, fontSize = 8.5.sp, fontWeight = FontWeight.Black, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.rotated90(),
            )
        }
        Box(
            Modifier.padding(bottom = 2.dp).size(minOf(w - 3.dp, 14.dp)).clip(CircleShape).background(band),
            contentAlignment = Alignment.Center,
        ) {
            Text("${p.imageCount}", color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        }
        Box(Modifier.fillMaxWidth().height(height * 0.06f).background(band))
    }
}

/** 글자를 90도 돌려 세로로 (책등 제목). 돌리기 전 가로 길이 = 책 높이까지 */
private fun Modifier.rotated90(): Modifier = this
    .layout { measurable, constraints ->
        val p = measurable.measure(Constraints(maxWidth = constraints.maxHeight, maxHeight = constraints.maxWidth))
        layout(p.height, p.width) { p.place(-(p.width - p.height) / 2, (p.width - p.height) / 2) }
    }
    .rotate(90f)

/** 꺼낸 책: 표지(첫 장 썸네일)가 펼쳐지듯 나타남 */
@Composable
fun PulledBook(
    row: ArchiveRow,
    category: String?,
    onOpen: () -> Unit,
    onPutBack: () -> Unit,
) {
    val p = row.post
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    LaunchedEffect(row.post.id) { progress.animateTo(1f, tween(420, easing = FastOutSlowInEasing)) }
    fun close() = scope.launch {
        progress.animateTo(0f, tween(260))
        onPutBack()
    }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f * progress.value))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth(0.78f)
                    .graphicsLayer {
                        val t = progress.value
                        // 책장에서 위로 빠져나와 돌면서 표지가 보임
                        translationY = (1f - t) * 600f
                        rotationY = (1f - t) * -85f
                        scaleX = 0.4f + 0.6f * t
                        scaleY = 0.4f + 0.6f * t
                        alpha = t.coerceIn(0f, 1f)
                        cameraDistance = 12f * density
                    }
                    .shadow(16.dp, RoundedCornerShape(4.dp, 10.dp, 10.dp, 4.dp))
                    .clip(RoundedCornerShape(4.dp, 10.dp, 10.dp, 4.dp))
                    .background(Color(0xFFE4E3DF))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
            ) {
                Box(Modifier.fillMaxWidth().aspectRatio(0.72f).background(Color(0xFF111111))) {
                    row.thumb?.let {
                        AsyncImage(model = File(it), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } ?: Text("썸네일 없음", color = Color.White, modifier = Modifier.align(Alignment.Center))
                    // 책 접히는 부분(책등 쪽) 음영
                    Box(
                        Modifier.fillMaxHeight().width(16.dp)
                            .background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.45f to Color.White.copy(alpha = 0.18f), 1f to Color.Transparent)),
                    )
                }
                val ink = Color(0xFF2A2622)
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(p.title, color = ink, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull("${p.imageCount}장", storageLabel(p), category?.let { "분류: $it" }).joinToString(" · "),
                        color = ink.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        Button(onClick = { onOpen() }) { Text("펼쳐 보기") }
                        OutlinedButton(onClick = { close() }) { Text("다시 꽂기", color = ink) }
                    }
                }
            }
        }
    }
}
