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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/** 책장: 어두운 서재의 긴 선반에 회색조 책을 빽빽하게. 선반이 다 차면 아래에 책장을 하나 더 */
object Bookshelf {
    const val SHELVES_PER_CASE = 5
    val POST = 9.dp
    val CROWN = 14.dp
    val BOARD = 10.dp
    val SHELF_HEIGHT = 124.dp
    val GAP = 1.dp

    /** 흑백 사진 같은 회색조 (어두운 책이 더 많게) */
    private val COLORS = listOf(
        Color(0xFF1C1C1C), Color(0xFF262626), Color(0xFF303030), Color(0xFF3B3B3B), Color(0xFF474747),
        Color(0xFF545454), Color(0xFF616161), Color(0xFF2A2A2A), Color(0xFF6F6F6F), Color(0xFF7E7E7E),
        Color(0xFF8E8E8E), Color(0xFF3F3F3F), Color(0xFFA0A0A0), Color(0xFFB3B3B3), Color(0xFF4F4F4F), Color(0xFFC9C9C7),
    )

    fun hash(p: io.github.arcadownloader.data.ArchivePost) = abs((p.id * 2654435761L + p.title.hashCode()).toInt())

    fun color(p: io.github.arcadownloader.data.ArchivePost): Color = COLORS[hash(p) % COLORS.size]

    fun ink(c: Color): Color = if (c.luminance() < 0.3f) Color(0xFFD9D9D6) else Color(0xFF1E1E1E)

    /** 책 두께: 장수가 많을수록 두껍게 (13~32dp) */
    fun thickness(p: io.github.arcadownloader.data.ArchivePost): Dp = (13 + (p.imageCount.coerceIn(1, 120) * 19 / 120)).dp

    /** 책 높이: 선반 높이의 72~94% */
    fun heightRatio(p: io.github.arcadownloader.data.ArchivePost): Float = 0.72f + (hash(p) / 7 % 23) / 100f

    /** 선반 안쪽 너비 (화면 너비 기준) */
    fun shelfWidth(caseWidth: Dp): Dp = caseWidth - POST * 2 - 6.dp

    /** 선반 너비에 맞게 책을 선반별로 나누기 */
    fun pack(rows: List<ArchiveRow>, shelfWidth: Dp): List<List<ArchiveRow>> {
        val shelves = mutableListOf<MutableList<ArchiveRow>>()
        var cur = mutableListOf<ArchiveRow>()
        var used = 0.dp
        for (r in rows) {
            val w = thickness(r.post) + GAP
            if (cur.isNotEmpty() && used + w > shelfWidth) {
                shelves += cur
                cur = mutableListOf()
                used = 0.dp
            }
            cur += r
            used += w
        }
        if (cur.isNotEmpty()) shelves += cur
        return shelves
    }
}

private val Wall = Color(0xFF1F1F1F)
private val WallLight = Color(0xFF333333)
private val PostLight = Color(0xFF5A5A5A)
private val PostDark = Color(0xFF2C2C2C)

/** 벽지처럼 은은한 무늬 (어두운 바탕 위 마름모·꽃잎) */
private fun Modifier.damask(): Modifier = drawBehind {
    drawRect(Color(0xFF2A2A2A))
    val step = 28.dp.toPx()
    val c = Color.White.copy(alpha = 0.035f)
    var y = 0f
    var odd = false
    while (y < size.height + step) {
        var x = if (odd) step / 2 else 0f
        while (x < size.width + step) {
            val r = step * 0.22f
            drawCircle(c, r, androidx.compose.ui.geometry.Offset(x, y - r))
            drawCircle(c, r, androidx.compose.ui.geometry.Offset(x, y + r))
            drawCircle(c, r * 0.8f, androidx.compose.ui.geometry.Offset(x - r, y))
            drawCircle(c, r * 0.8f, androidx.compose.ui.geometry.Offset(x + r, y))
            x += step
        }
        y += step / 2
        odd = !odd
    }
}

/** 책장 하나 (긴 선반 여러 단) */
@Composable
fun BookCase(
    number: Int,
    shelves: List<List<ArchiveRow>>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .damask()
            .padding(horizontal = 6.dp, vertical = 8.dp),
    ) {
        Text("책장 $number", style = MaterialTheme.typography.labelMedium, color = Color(0xFFB8B8B8), modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        // 위 장식판
        Box(
            Modifier.fillMaxWidth().height(Bookshelf.CROWN)
                .background(Brush.verticalGradient(listOf(Color(0xFF6A6A6A), Color(0xFF4A4A4A), Color(0xFF2E2E2E)))),
        )
        Row(Modifier.fillMaxWidth()) {
            CasePost()
            Column(Modifier.weight(1f)) {
                for (i in 0 until Bookshelf.SHELVES_PER_CASE) {
                    ShelfRow(shelves.getOrNull(i).orEmpty(), selected, pulledId, onTap, onLongPress)
                    // 선반: 윗면은 밝게, 앞면은 어둡게
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0xFFA9A9A9)))
                        Box(
                            Modifier.fillMaxWidth().height(Bookshelf.BOARD - 3.dp)
                                .background(Brush.verticalGradient(listOf(Color(0xFF7C7C7C), Color(0xFF555555)))),
                        )
                    }
                }
            }
            CasePost()
        }
        // 받침
        Box(Modifier.fillMaxWidth().height(8.dp).background(Brush.verticalGradient(listOf(Color(0xFF3A3A3A), Color(0xFF151515)))))
    }
}

@Composable
private fun CasePost() {
    Box(
        Modifier.width(Bookshelf.POST)
            .height((Bookshelf.SHELF_HEIGHT + Bookshelf.BOARD) * Bookshelf.SHELVES_PER_CASE)
            .background(Brush.horizontalGradient(listOf(PostDark, PostLight, Color(0xFF3E3E3E), PostDark))),
    )
}

/** 선반 한 단: 어두운 뒷벽 + 위 선반이 드리우는 그림자 + 책 */
@Composable
private fun ShelfRow(
    books: List<ArchiveRow>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(Bookshelf.SHELF_HEIGHT)
            .background(Brush.verticalGradient(0f to Wall, 0.5f to WallLight, 1f to Color(0xFF2A2A2A)))
            .drawWithContent {
                drawContent()
                // 위 선반 그림자와 양옆 어둠
                drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent), endY = 26.dp.toPx()))
                drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), endX = 14.dp.toPx()))
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f)), startX = size.width - 14.dp.toPx(), endX = size.width),
                )
            }
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Bookshelf.GAP), verticalAlignment = Alignment.Bottom) {
            for (b in books) Spine(b, b.post.id in selected, b.post.id == pulledId, onTap, onLongPress)
        }
    }
}

/** 책등: 둥근 음영, 낡은 띠·라벨, 가로로 눕힌 제목 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Spine(
    row: ArchiveRow,
    isSelected: Boolean,
    pulled: Boolean,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    val p = row.post
    val color = Bookshelf.color(p)
    val ink = Bookshelf.ink(color)
    val h = Bookshelf.hash(p)
    val style = (h shr 3) % 4
    val dark = color.luminance() < 0.3f
    val band = if (dark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.22f)
    val lift by animateFloatAsState(if (pulled) 1f else 0f, tween(260, easing = FastOutSlowInEasing), label = "lift")
    val density = LocalDensity.current
    Box(
        Modifier
            .width(Bookshelf.thickness(p))
            .height(Bookshelf.SHELF_HEIGHT * Bookshelf.heightRatio(p))
            .graphicsLayer {
                translationY = -with(density) { 30.dp.toPx() } * lift
                alpha = 1f - lift
            }
            .clip(RoundedCornerShape(topStart = 1.5.dp, topEnd = 1.5.dp))
            .background(color)
            .drawWithContent {
                drawContent()
                // 둥근 책등 음영 + 위쪽 먼지 그늘
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.45f), 0.25f to Color.White.copy(alpha = 0.10f),
                        0.5f to Color.Transparent, 0.85f to Color.Black.copy(alpha = 0.12f), 1f to Color.Black.copy(alpha = 0.45f),
                    ),
                )
                drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), endY = 18.dp.toPx()))
            }
            .then(if (isSelected) Modifier.border(2.dp, Color(0xFFE6E6E6)) else Modifier)
            .combinedClickable(onClick = { onTap(row) }, onLongClick = { onLongPress(row) }),
    ) {
        when (style) {
            1 -> Box(
                Modifier.align(Alignment.TopCenter).padding(top = 12.dp).fillMaxWidth(0.62f).height(20.dp)
                    .background(if (dark) Color(0xFFBDBDBA) else Color(0xFF2B2B2B)),
            )
            2 -> {
                Column(Modifier.align(Alignment.TopStart).padding(top = 8.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(band))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(band))
                }
                Column(Modifier.align(Alignment.BottomStart).padding(bottom = 8.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(band))
                    Box(Modifier.fillMaxWidth().height(2.dp).background(band))
                }
            }
            3 -> Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(22.dp).background(band))
            else -> Box(Modifier.align(Alignment.TopStart).padding(top = 10.dp).fillMaxWidth().height(4.dp).background(band))
        }
        Box(
            Modifier.fillMaxSize().padding(top = if (style == 1) 36.dp else 16.dp, bottom = if (style == 3) 26.dp else 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                p.title,
                color = ink.copy(alpha = 0.9f),
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.rotated90(),
            )
        }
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
