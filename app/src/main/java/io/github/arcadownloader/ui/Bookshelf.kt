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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Constraints
import io.github.arcadownloader.R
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
 * 책장: 진짜 책장 3D 모델(Poly Haven "Wooden Bookshelf", CC0)을 깨끗한 원목으로 다시 칠해 바로 앞에서 찍은 그림 위에
 * 선반마다 책을 표지가 보이게 세워 둠. 선반이 다 차면 아래에 책장을 하나 더.
 */
object Bookshelf {
    /** 그림 가로 : 세로 */
    const val ASPECT = 1163f / 1698f

    /** 선반 6단 (위부터): 책 앞면 기준 가로 시작·끝, 선반 윗면, 위 선반 아랫면 (그림 비율) */
    val SLOTS: List<FloatArray> = listOf(
        floatArrayOf(0.0983f, 0.9017f, 0.2189f, 0.0571f),
        floatArrayOf(0.0983f, 0.9017f, 0.3959f, 0.2391f),
        floatArrayOf(0.0983f, 0.9017f, 0.5413f, 0.4161f),
        floatArrayOf(0.0983f, 0.9017f, 0.6733f, 0.5614f),
        floatArrayOf(0.0983f, 0.9017f, 0.8017f, 0.6935f),
        floatArrayOf(0.0983f, 0.9017f, 0.9319f, 0.8219f),
    )
    val SHELVES_PER_CASE = SLOTS.size

    /** 한 선반에 책 수 (표지 가로 = 선반 너비를 이만큼 나눔) */
    const val BOOKS_PER_SHELF = 7

    /** 표지 가로 : 세로 (만화책 단행본) */
    const val COVER_ASPECT = 0.70f

    /** 선반별로 나누기 */
    fun pack(rows: List<ArchiveRow>): List<List<ArchiveRow>> = rows.chunked(BOOKS_PER_SHELF)

    /** 썸네일이 없을 때 표지 색 */
    private val COLORS = listOf(Color(0xFF3B4A5A), Color(0xFF5A3B3B), Color(0xFF3F5245), Color(0xFF4A4038), Color(0xFF2F2F35))
    fun color(p: io.github.arcadownloader.data.ArchivePost): Color = COLORS[abs(p.id.toInt()) % COLORS.size]
}

/** 책장 하나: 책장 사진 위에 선반마다 표지가 보이게 세운 책 */
@Composable
fun BookCase(
    number: Int,
    shelves: List<List<ArchiveRow>>,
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
                for (i in 0 until Bookshelf.SHELVES_PER_CASE) {
                    Box(Modifier.layoutId(i)) {
                        shelves.getOrNull(i)?.let { ShelfBooks(it, selected, pulledId, onTap, onLongPress) }
                    }
                }
            }) { measurables, constraints ->
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                // 표지 크기는 모든 선반에서 같게: 선반 너비 / 권 수, 가장 낮은 선반에도 들어가게
                val shelfW = (Bookshelf.SLOTS[0][1] - Bookshelf.SLOTS[0][0]) * w
                val minH = Bookshelf.SLOTS.minOf { it[2] - it[3] } * h * 0.86f
                val coverW = minOf(shelfW / Bookshelf.BOOKS_PER_SHELF * 0.86f, minH * Bookshelf.COVER_ASPECT)
                val coverH = coverW / Bookshelf.COVER_ASPECT
                val placeables = measurables.map { m ->
                    val r = Bookshelf.SLOTS[m.layoutId as Int]
                    m.measure(Constraints.fixed(((r[1] - r[0]) * w).toInt(), coverH.toInt()))
                }
                layout(w, h) {
                    placeables.forEachIndexed { i, pl ->
                        val r = Bookshelf.SLOTS[i]
                        pl.place((r[0] * w).toInt(), (r[2] * h - coverH).toInt())
                    }
                }
            }
        }
    }
}

/** 선반 한 단: 표지를 고르게 늘어놓음 */
@Composable
private fun ShelfBooks(
    books: List<ArchiveRow>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
        for (k in 0 until Bookshelf.BOOKS_PER_SHELF) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                books.getOrNull(k)?.let { Cover(it, it.post.id in selected, it.post.id == pulledId, onTap, onLongPress) }
            }
        }
    }
}

/** 세워 둔 책의 표지: 첫 장 썸네일, 왼쪽 책등 쪽 접힌 자국, 오른쪽 종이 단면, 그림자 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Cover(
    row: ArchiveRow,
    isSelected: Boolean,
    pulled: Boolean,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    val p = row.post
    // 꺼낼 때: 위로 빠지면서 사라짐
    val lift by animateFloatAsState(if (pulled) 1f else 0f, tween(260, easing = FastOutSlowInEasing), label = "lift")
    val density = LocalDensity.current
    Box(
        Modifier
            .fillMaxHeight()
            .aspectRatio(Bookshelf.COVER_ASPECT)
            .graphicsLayer {
                translationY = -with(density) { 20.dp.toPx() } * lift
                alpha = 1f - lift
            }
            .shadow(4.dp, RoundedCornerShape(topStart = 1.dp, bottomStart = 1.dp, topEnd = 2.dp, bottomEnd = 2.dp))
            .background(Color(0xFFF1ECE2))
            .then(if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary) else Modifier)
            .combinedClickable(onClick = { onTap(row) }, onLongClick = { onLongPress(row) }),
    ) {
        Box(Modifier.fillMaxSize().padding(end = 1.5.dp).background(Bookshelf.color(p))) {
            row.thumb?.let {
                AsyncImage(model = File(it), contentDescription = p.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } ?: Text(
                p.title, color = Color(0xFFEDE6D8), fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 4,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(3.dp),
            )
            // 책등 쪽 접힌 자국과 표지 광택
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.35f), 0.05f to Color.White.copy(alpha = 0.22f), 0.09f to Color.Black.copy(alpha = 0.12f),
                        0.14f to Color.Transparent, 0.7f to Color.White.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.1f),
                    ),
                ),
            )
        }
        // 종이 단면
        Box(
            Modifier.align(Alignment.CenterEnd).width(1.5.dp).fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(Color(0xFFD8D0C0), Color(0xFFFFFFFF), Color(0xFFCFC6B4)))),
        )
    }
}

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
