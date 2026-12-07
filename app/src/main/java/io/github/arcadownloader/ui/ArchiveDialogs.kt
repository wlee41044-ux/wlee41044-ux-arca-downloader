package io.github.arcadownloader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.Category

/** 글자 하나 입력받는 창 (이름 바꾸기, 새 분류) */
@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    label: String,
    hint: String? = null,
    confirm: String = "확인",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

/** 보관함 글 이름 바꾸기 */
@Composable
fun RenameArchiveDialog(post: ArchivePost, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    TextInputDialog(
        title = "이름 바꾸기",
        initial = post.title,
        label = "제목",
        hint = if (ArchiveStorage.isDrive(post.storage)) "드라이브 폴더 이름도 같이 바뀌어요 (${post.accountEmail})"
        else if (post.storage == ArchiveStorage.CLOUD) "보관함에 보이는 이름만 바뀌어요. 텔레그램/메가에 올린 파일은 그대로예요."
        else "보관함에 보이는 이름만 바뀌어요. 갤러리 앨범/ZIP 파일 이름은 그대로예요.",
        confirm = "바꾸기",
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

/** 분류 고르기 (옮길 곳). 새 분류를 바로 만들 수도 있음 */
@Composable
fun MoveToCategoryDialog(
    count: Int,
    current: Long?,
    categories: List<Category>,
    onDismiss: () -> Unit,
    onNewCategory: (String) -> Unit,
    onPick: (Long?) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("분류 이동 (${count}개)") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item { PickRow("미분류", pick == null) { pick = null } }
                    items(categories, key = { it.id }) { c -> PickRow(c.name, pick == c.id) { pick = c.id } }
                }
                TextButton(onClick = { creating = true }) { Text("+ 새 분류 만들기") }
                Text(
                    "드라이브에 저장한 글은 드라이브에서도 \"아카 다운로더/<분류>/\" 폴더로 옮겨져요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPick(pick) }) { Text("옮기기") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
    if (creating) {
        TextInputDialog(
            title = "새 분류",
            initial = "",
            label = "분류 이름",
            confirm = "만들기",
            onDismiss = { creating = false },
            onConfirm = { creating = false; onNewCategory(it) },
        )
    }
}

@Composable
private fun PickRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}

/** 분류 관리: 추가, 이름 바꾸기, 삭제 */
@Composable
fun ManageCategoriesDialog(
    categories: List<Category>,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
    onRename: (Category, String) -> Unit,
    onDelete: (Category) -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Category?>(null) }
    var deleting by remember { mutableStateOf<Category?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("분류 관리") },
        text = {
            Column {
                if (categories.isEmpty()) {
                    Text("아직 분류가 없어요. 원하는 기준(캐릭터, 작가, 배경화면 …)으로 만들어 보세요.", style = MaterialTheme.typography.bodyMedium)
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(categories, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(c.name, modifier = Modifier.weight(1f))
                            IconButton(onClick = { renaming = c }) { Icon(Icons.Default.Edit, "이름 바꾸기") }
                            IconButton(onClick = { deleting = c }) { Icon(Icons.Default.Delete, "삭제") }
                        }
                        HorizontalDivider()
                    }
                }
                TextButton(onClick = { adding = true }) { Text("+ 새 분류 만들기") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
    if (adding) {
        TextInputDialog("새 분류", "", "분류 이름", confirm = "만들기", onDismiss = { adding = false }, onConfirm = { adding = false; onAdd(it) })
    }
    renaming?.let { c ->
        TextInputDialog(
            "분류 이름 바꾸기", c.name, "분류 이름",
            hint = "드라이브의 분류 폴더 이름도 같이 바뀌어요.",
            confirm = "바꾸기",
            onDismiss = { renaming = null },
            onConfirm = { renaming = null; onRename(c, it) },
        )
    }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("\"${c.name}\" 분류 삭제") },
            text = { Text("분류만 지우고 안에 있던 글은 미분류로 옮겨요. 사진은 지워지지 않아요.") },
            confirmButton = { TextButton(onClick = { deleting = null; onDelete(c) }) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}

/** 보관함 기록 삭제 (여러 개 가능) */
@Composable
fun DeleteArchiveDialog(posts: List<ArchivePost>, onDismiss: () -> Unit, onConfirm: (alsoDrive: Boolean) -> Unit) {
    var alsoDrive by remember { mutableStateOf(false) }
    val anyDrive = posts.any { ArchiveStorage.isDrive(it.storage) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("보관함 기록 삭제") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (posts.size == 1) "\"${posts[0].title}\" 기록을 삭제할까요?" else "${posts.size}개 기록을 삭제할까요?")
                if (anyDrive) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = alsoDrive, onCheckedChange = { alsoDrive = it })
                        Text("드라이브 파일도 같이 삭제")
                    }
                }
                if (posts.any { it.storage == ArchiveStorage.CLOUD }) {
                    Text("텔레그램/메가에 올린 파일은 지워지지 않아요. 필요하면 텔레그램·메가 앱에서 지워 주세요.", style = MaterialTheme.typography.bodySmall)
                }
                if (posts.any { it.storage == ArchiveStorage.GALLERY || it.storage == ArchiveStorage.ZIP }) {
                    Text("기기에 저장한 사진/ZIP 은 지워지지 않아요.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(anyDrive && alsoDrive) }) { Text("삭제") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

/** 드라이브 글 → 텔레그램 + 메가로 옮기기 확인 */
@Composable
fun MigrateDialog(posts: List<ArchivePost>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("텔레그램 + 메가로 옮기기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (posts.size == 1) "\"${posts[0].title}\" 을(를) 옮길까요?" else "드라이브 글 ${posts.size}개를 옮길까요?")
                Text(
                    "원본 글(아카라이브 등)에서 다시 받아 사진은 텔레그램, 영상은 메가에 올리고, 끝나면 보관함의 드라이브 기록을 바꿔요. " +
                        "드라이브의 파일은 지우지 않아요. 원본 글이 지워졌으면 옮길 수 없어요.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("옮기기") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}
