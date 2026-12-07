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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.res.imageResource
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

/** 책장: 원목 책장 선반에 표지(첫 장 썸네일)가 보이게 책을 세워 둠. 다 차면 아래에 책장을 하나 더 */
object Bookshelf {
    const val SHELVES_PER_CASE = 5
    const val BOOKS_PER_SHELF = 4
    val SIDE = 8.dp
    val BOARD = 9.dp

    /** 선반별로 나누기 (한 단에 4권) */
    fun pack(rows: List<ArchiveRow>): List<List<ArchiveRow>> = rows.chunked(BOOKS_PER_SHELF)

    /** 썸네일이 없을 때 표지 색 */
    private val COLORS = listOf(Color(0xFF3B4A5A), Color(0xFF5A3B3B), Color(0xFF3F5245), Color(0xFF4A4038), Color(0xFF2F2F35))
    fun color(p: io.github.arcadownloader.data.ArchivePost): Color = COLORS[abs(p.id.toInt()) % COLORS.size]
}

/** 원목 무늬 (앱에 넣은 나뭇결 그림을 바둑판처럼 이어 붙임) */
@Composable
private fun woodBrush(id: Int): Brush {
    val img = ImageBitmap.imageResource(id)
    return remember(img) { ShaderBrush(ImageShader(img, TileMode.Repeated, TileMode.Repeated)) }
}

/** 책장 하나 (선반 5단) */
@Composable
fun BookCase(
    number: Int,
    shelves: List<List<ArchiveRow>>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    val back = woodBrush(R.drawable.wood_back)
    val board = woodBrush(R.drawable.wood_board)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(6.dp, RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp))
            .background(board),
    ) {
        // 위 판: 책장 번호
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.Black.copy(alpha = 0.25f)))),
            contentAlignment = Alignment.Center,
        ) {
            Text("책장 $number", color = Color(0xFF3A1F14), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
        }
        // 옆판은 바깥 원목을 그대로 두고 음영만
        Column(
            Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    val side = Bookshelf.SIDE.toPx()
                    drawRect(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.3f)), endX = side), size = androidx.compose.ui.geometry.Size(side, size.height))
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.3f), Color.White.copy(alpha = 0.08f)), startX = size.width - side, endX = size.width),
                        topLeft = androidx.compose.ui.geometry.Offset(size.width - side, 0f), size = androidx.compose.ui.geometry.Size(side, size.height),
                    )
                }
                .padding(horizontal = Bookshelf.SIDE),
        ) {
            Column(Modifier.fillMaxWidth().background(back)) {
                for (i in 0 until Bookshelf.SHELVES_PER_CASE) {
                    ShelfRow(shelves.getOrNull(i).orEmpty(), selected, pulledId, onTap, onLongPress)
                    // 선반 판: 앞면 + 위 모서리 빛
                    Box(
                        Modifier.fillMaxWidth().height(Bookshelf.BOARD).background(board)
                            .drawWithContent {
                                drawContent()
                                drawRect(Color.White.copy(alpha = 0.35f), size = androidx.compose.ui.geometry.Size(size.width, 1.5.dp.toPx()))
                                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f))))
                            },
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(12.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.1f), Color.Black.copy(alpha = 0.45f)))))
    }
}

/** 선반 한 단: 위 선반 그림자 + 표지가 보이게 세운 책 4권 */
@Composable
private fun ShelfRow(
    books: List<ArchiveRow>,
    selected: Set<Long>,
    pulledId: Long?,
    onTap: (ArchiveRow) -> Unit,
    onLongPress: (ArchiveRow) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .drawWithContent {
                // 뒷판 그늘 (위 선반 아래, 양옆)
                drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), endY = 22.dp.toPx()))
                drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.3f), Color.Transparent), endX = 16.dp.toPx()))
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.3f)), startX = size.width - 16.dp.toPx(), endX = size.width))
                drawContent()
            }
            .padding(start = 8.dp, end = 8.dp, top = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (k in 0 until Bookshelf.BOOKS_PER_SHELF) {
            Box(Modifier.weight(1f).aspectRatio(0.72f), contentAlignment = Alignment.BottomCenter) {
                books.getOrNull(k)?.let { Cover(it, it.post.id in selected, it.post.id == pulledId, onTap, onLongPress) }
            }
        }
    }
}

/** 세워 둔 책: 첫 장 썸네일 표지, 왼쪽 책등 음영, 오른쪽 종이 단면, 바닥 그림자 */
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
            .fillMaxSize()
            .graphicsLayer {
                translationY = -with(density) { 24.dp.toPx() } * lift
                alpha = 1f - lift
            }
            .shadow(5.dp, RoundedCornerShape(topStart = 1.dp, bottomStart = 1.dp, topEnd = 3.dp, bottomEnd = 3.dp))
            .background(Color(0xFFF1ECE2))
            .then(if (isSelected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)
            .combinedClickable(onClick = { onTap(row) }, onLongClick = { onLongPress(row) }),
    ) {
        // 표지 (오른쪽 2dp 는 종이 단면이 보이게)
        Box(Modifier.fillMaxSize().padding(end = 2.dp).background(Bookshelf.color(p))) {
            row.thumb?.let {
                AsyncImage(model = File(it), contentDescription = p.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } ?: Text(
                p.title, color = Color(0xFFEDE6D8), fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 4,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(6.dp),
            )
            // 책등 쪽 접힌 자국과 표지 광택
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.45f), 0.05f to Color.White.copy(alpha = 0.25f), 0.09f to Color.Black.copy(alpha = 0.15f),
                        0.14f to Color.Transparent, 0.75f to Color.White.copy(alpha = 0.06f), 1f to Color.Black.copy(alpha = 0.12f),
                    ),
                ),
            )
        }
        // 종이 단면 줄무늬
        Box(
            Modifier.align(Alignment.CenterEnd).width(2.dp).fillMaxHeight()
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
