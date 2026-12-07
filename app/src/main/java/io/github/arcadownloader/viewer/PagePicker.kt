package io.github.arcadownloader.viewer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.ui.thumbFile

/**
 * 책(또는 디스크 케이스)의 모든 쪽을 격자로 보여 주고 골라 빼기.
 * 꾹 누르면 고르기 시작 → 그다음부터는 한 번씩 눌러도 골라짐/풀림. 고르는 중이 아닐 때 누르면 그 쪽으로 감.
 * 보관함 기록에서만 빠지고, 드라이브·텔레그램·메가에 올라간 파일은 그대로.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PagePicker(
    items: List<ArchiveImage>,
    unit: String,
    startAt: Int,
    initial: Set<Long> = emptySet(),
    aspect: Float = PAGE_ASPECT,
    onOpen: (Int) -> Unit,
    onRemove: (List<ArchiveImage>) -> Unit,
    onClose: () -> Unit,
) {
    var selected by remember { mutableStateOf<Set<Long>?>(initial.takeIf { it.isNotEmpty() }) }
    var asking by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = startAt.coerceIn(0, (items.size - 1).coerceAtLeast(0)))

    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (selected != null) selected = null else onClose() },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
    Column(Modifier.fillMaxSize().background(Color(0xFF121212)).safeDrawingPadding()) {
        val sel = selected
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (sel != null) selected = null else onClose() }) { Icon(Icons.Default.Close, "닫기", tint = Color.White) }
            Text(
                if (sel == null) "모든 $unit · 꾹 눌러 고르기" else "${sel.size}$unit 고름",
                color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            if (sel != null) {
                TextButton(onClick = { selected = if (sel.size == items.size) emptySet() else items.map { it.id }.toSet() }) {
                    Text(if (sel.size == items.size) "모두 풀기" else "모두", color = Color.White)
                }
                IconButton(onClick = { asking = true }, enabled = sel.isNotEmpty()) {
                    Icon(Icons.Default.Delete, "고른 것 빼기", tint = if (sel.isNotEmpty()) Color(0xFFFF8A80) else Color.Gray)
                }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp), state = grid,
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(items, key = { _, it -> it.id }) { i, img ->
                val on = sel?.contains(img.id)
                Box(
                    Modifier.fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF2A2A2A))
                        .then(if (on == true) Modifier.border(3.dp, Color(0xFFFF6E6E), RoundedCornerShape(6.dp)) else Modifier)
                        .combinedClickable(
                            onClick = {
                                if (sel == null) onOpen(i)
                                else selected = if (img.id in sel) sel - img.id else sel + img.id
                            },
                            onLongClick = { selected = (sel ?: emptySet()) + img.id },
                        ),
                ) {
                    val thumb = img.thumbFile()
                    if (thumb != null) AsyncImage(
                        model = thumb, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (on == false) 0.5f else 1f },
                    ) else Text("${i + 1}", color = Color.White.copy(alpha = 0.5f), modifier = Modifier.align(Alignment.Center))
                    Text(
                        "${i + 1}", color = Color.White, fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                    )
                    if (on != null) Box(
                        Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp)
                            .background(Color.White.copy(alpha = if (on) 1f else 0.75f), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) Icon(Icons.Default.CheckCircle, "고름", tint = Color(0xFFE53935), modifier = Modifier.size(22.dp))
                        else Box(Modifier.size(16.dp).border(1.5.dp, Color.Gray, RoundedCornerShape(8.dp)))
                    }
                }
            }
        }
    }
    }
    if (asking) {
        val picked = items.filter { it.id in selected.orEmpty() }
        val all = picked.size >= items.size
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(if (all) "모두 뺄 수는 없어요" else "고른 ${picked.size}$unit 을 뺄까요?") },
            text = {
                Text(
                    if (all) "한 $unit 은 남겨야 해요. 글 전체를 지우려면 보관함에서 글을 삭제해 주세요."
                    else "보관함 기록에서 빠져요. 드라이브·텔레그램·메가에 올라간 파일은 그대로예요.",
                )
            },
            confirmButton = {
                if (!all) TextButton(onClick = { asking = false; onRemove(picked); onClose() }) { Text("빼기", color = Color(0xFFC62828)) }
                else TextButton(onClick = { asking = false }) { Text("확인") }
            },
            dismissButton = { if (!all) TextButton(onClick = { asking = false }) { Text("취소") } },
        )
    }
}
