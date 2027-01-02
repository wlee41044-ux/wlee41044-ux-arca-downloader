package io.github.arcadownloader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.viewer.Cleaned
import io.github.arcadownloader.viewer.WatermarkRemover
import io.github.arcadownloader.viewer.WatermarkRemover.Step
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 워터마크 지우기: 찾기 → 고르기 · 한 쪽 시험 → 책 전체. 닫아도 계속되고, 다시 열면 이어서 보임 */
@Composable
internal fun WatermarkDialog(post: ArchivePost, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = ArcaApp.from(context)
    val scope = rememberCoroutineScope()
    val all by WatermarkRemover.state.collectAsState()
    val s = all?.takeIf { it.archiveId == post.id }
    val other = all?.takeIf { it.archiveId != post.id && it.busy }
    var off by remember(s?.found) { mutableStateOf(setOf<Int>()) }
    var after by remember(s?.trial) { mutableStateOf(true) }
    var cleaned by remember { mutableStateOf(false) }
    LaunchedEffect(s?.step) { cleaned = withContext(Dispatchers.IO) { Cleaned.has(app, post.id) } }
    val on = s?.found.orEmpty().indices.filter { it !in off }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("워터마크 지우기") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(post.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                when {
                    other != null -> Text("지금 「${other.title.take(24)}」 을 하고 있어요. 끝난 뒤에 해 주세요.")
                    s == null -> Text(
                        "여러 쪽의 같은 자리에 되풀이되는 사이트 주소·로고·배너를 찾아요. 찾은 것을 보고 고르면 책 전체에서 지워요.\n" +
                            "그림은 폰 밖으로 안 나가요. 그림 위에 있는 것을 지울 때는 처음 한 번 모델(약 58MB)을 받아요.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    s.busy -> {
                        Text(s.message + if (s.total > 0) " (${s.done}/${s.total}쪽)" else "", style = MaterialTheme.typography.bodySmall)
                        if (s.total > 0) LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("이 창을 닫아도 계속돼요. 같은 메뉴를 다시 누르면 볼 수 있어요.", style = MaterialTheme.typography.bodySmall)
                    }
                    s.step == Step.CHOOSE -> {
                        Text("빨갛게 칠한 곳을 지워요. 작가 서명·구매자 표시나 만화 그림이면 체크를 빼 주세요.", style = MaterialTheme.typography.bodySmall)
                        s.found.forEachIndexed { i, f ->
                            Row(Modifier.fillMaxWidth().clickable { off = if (i in off) off - i else off + i }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = i !in off, onCheckedChange = { off = if (it) off - i else off + i })
                                AsyncImage(model = f.picture, contentDescription = "찾은 표시 ${i + 1}", modifier = Modifier.weight(1f).heightIn(max = 160.dp))
                            }
                        }
                        s.trial?.let { (a, b) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = !after, onClick = { after = false }, label = { Text("지우기 전") })
                                FilterChip(selected = after, onClick = { after = true }, label = { Text("지운 뒤") })
                            }
                            AsyncImage(model = if (after) b else a, contentDescription = if (after) "지운 뒤" else "지우기 전", modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp))
                        }
                        OutlinedButton(enabled = on.isNotEmpty(), onClick = { WatermarkRemover.tryOne(app, on) }) { Text("한 쪽만 해보기") }
                    }
                    else -> Text(s.message)
                }
                if (cleaned && s?.busy != true) TextButton(onClick = {
                    scope.launch { WatermarkRemover.undo(app, post.id); cleaned = false; if (s != null) WatermarkRemover.state.value = null }
                }) { Text("지우기 전으로 되돌리기") }
            }
        },
        confirmButton = {
            when {
                other != null -> Unit
                s == null || s.step == Step.FAILED || s.step == Step.DONE -> Button(onClick = { WatermarkRemover.find(app, post) }) { Text(if (s == null) "찾기" else "다시 찾기") }
                s.step == Step.CHOOSE -> Button(enabled = on.isNotEmpty(), onClick = { WatermarkRemover.clean(app, on) }) { Text("책 전체에서 지우기") }
                else -> TextButton(onClick = { WatermarkRemover.cancel(app) }) { Text("멈추기") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}
