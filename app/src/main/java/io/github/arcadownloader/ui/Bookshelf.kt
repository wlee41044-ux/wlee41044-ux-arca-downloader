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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextAlign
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

/** 책장: 한 칸에 들어가는 책들, 한 책장에 칸 몇 개 */
object Bookshelf {
    /** 책장 하나의 칸 수. 다 차면 아래에 책장을 하나 더 */
    const val SHELVES_PER_CASE = 4
    val GAP = 2.dp
    val SIDE = 10.dp

    private val COLORS = listOf(
        Color(0xFFB23A2E), Color(0xFF1F3A5F), Color(0xFF2E5E3E), Color(0xFFE0A526), Color(0xFF5B3A7A),
        Color(0xFF1E6F73), Color(0xFF6B4226), Color(0xFFD9692B), Color(0xFF8C2F4B), Color(0xFF3D4A57),
        Color(0xFFEDE3C8), Color(0xFF7A8B3A),
    )

    private fun hash(p: io.github.arcadownloader.data.ArchivePost) = abs((p.id * 2654435761L + p.title.hashCode()).toInt())

    fun color(p: io.github.arcadownloader.data.ArchivePost): Color = COLORS[hash(p) % COLORS.size]

    /** 책 두께: 장수가 많을수록 두껍게 (24~52dp) */
    fun thickness(p: io.github.arcadownloader.data.ArchivePost): Dp = (24 + (p.imageCount.coerceIn(1, 120) * 28 / 120)).dp

    /** 책 높이: 조금씩 다르게 (78~100%) */
    fun heightRatio(p: io.github.arcadownloader.data.ArchivePost): Float = 0.78f + (hash(p) / 7 % 23) / 100f

    /** 칸 너비에 맞게 책을 칸별로 나누기 */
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

private val Wood = Color(0xFF8B5A2B)
private val WoodDark = Color(0xFF5E3A1A)
private val WoodBack = Color(0xFF2B1D12)

/** 책장 하나 (칸 여러 개, 나무 틀) */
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
        Spacer(Modifier.height(4.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .shadow(6.dp, RoundedCornerShape(6.dp))
                .clip(RoundedCornerShape(6.dp))
                .background(Brush.horizontalGradient(listOf(WoodDark, Wood, WoodDark)))
                .padding(horizontal = Bookshelf.SIDE)
                .padding(top = Bookshelf.SIDE),
        ) {
            // 빈 칸도 그려서 "책장 하나" 모양 유지
            for (i in 0 until Bookshelf.SHELVES_PER_CASE) {
                Shelf(shelves.getOrNull(i).orEmpty(), selected, pulledId, onTap, onLongPress)
            }
        }
    }
}

@Composable
private fun Shelf(
    books: List<ArchiveRow>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(170.dp)
                .background(Brush.verticalGradient(listOf(Color.Black, WoodBack)))
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(Bookshelf.GAP),
        ) {
            for (b in books) Spine(b, b.post.id in selected, b.post.id == pulledId, onTap, onLongPress)
        }
        // 선반 판
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .background(Brush.verticalGradient(listOf(Color(0xFFA9743F), WoodDark))),
        )
    }
}

/** 책등: 세로로 제목, 아래에 장수 */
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
    val ink = if (color.luminance() > 0.5f) Color(0xFF222222) else Color(0xFFF5F0E6)
    // 꺼낼 때: 위로 살짝 빠지면서 사라짐
    val lift by animateFloatAsState(if (pulled) 1f else 0f, tween(260, easing = FastOutSlowInEasing), label = "lift")
    val density = LocalDensity.current
    Box(
        Modifier
            .width(Bookshelf.thickness(p))
            .fillMaxHeight(Bookshelf.heightRatio(p))
            .graphicsLayer {
                translationY = -with(density) { 40.dp.toPx() } * lift
                alpha = 1f - lift
            }
            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp, bottomStart = 1.dp, bottomEnd = 1.dp))
            .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.85f), color, color.copy(alpha = 0.7f))))
            .then(if (isSelected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)
            .combinedClickable(onClick = { onTap(row) }, onLongClick = { onLongPress(row) }),
    ) {
        Column(
            Modifier.fillMaxSize().padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 책등 위 장식 띠
            Box(Modifier.fillMaxWidth().height(2.dp).background(ink.copy(alpha = 0.5f)))
            Spacer(Modifier.height(6.dp))
            Text(
                verticalTitle(p.title),
                color = ink,
                fontSize = 11.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Clip,
                modifier = Modifier.weight(1f).padding(horizontal = 1.dp),
            )
            Text("${p.imageCount}", color = ink.copy(alpha = 0.8f), fontSize = 9.sp, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Box(Modifier.fillMaxWidth().height(2.dp).background(ink.copy(alpha = 0.5f)))
        }
    }
}

/** 책등처럼 한 글자씩 세로로 (띄어쓰기는 빈 줄 대신 건너뜀, 너무 길면 자름) */
private fun verticalTitle(title: String): String {
    val chars = title.trim().replace(Regex("\\s+"), " ").map { if (it == ' ') "·" else it.toString() }
    val max = 12
    val cut = if (chars.size > max) chars.take(max - 1) + "…" else chars
    return cut.joinToString("\n")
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
                    .background(Bookshelf.color(p))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
            ) {
                Box(Modifier.fillMaxWidth().aspectRatio(0.72f).background(Color(0xFF111111))) {
                    row.thumb?.let {
                        AsyncImage(model = File(it), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } ?: Text("썸네일 없음", color = Color.White, modifier = Modifier.align(Alignment.Center))
                    // 책 접히는 부분 그림자
                    Box(
                        Modifier.fillMaxHeight().width(14.dp)
                            .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent))),
                    )
                }
                val ink = if (Bookshelf.color(p).luminance() > 0.5f) Color(0xFF222222) else Color(0xFFF5F0E6)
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
