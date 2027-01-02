package io.github.arcadownloader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arcadownloader.update.UpdateStatus

/** 작업실 위쪽 "업데이트 있음" 배너 */
@Composable
fun UpdateBanner(vm: MainViewModel) {
    val status by vm.updateStatus.collectAsStateWithLifecycle()
    val text = when (val s = status) {
        is UpdateStatus.Available -> "업데이트 있음: ${s.release.tag}"
        is UpdateStatus.Downloading -> "업데이트 받는 중... ${percent(s.bytes, s.total)}"
        is UpdateStatus.ReadyToInstall -> "업데이트 준비됨: ${s.release.tag}"
        else -> return
    }
    Row(
        Modifier.fillMaxWidth().clickable { vm.showUpdateDialog.value = true }.inkBox(53, Inks.yellow).padding(start = 16.dp, end = 14.dp, top = 13.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), color = PressColors.onInk, style = MaterialTheme.typography.titleMedium)
        Text("자세히", color = PressColors.onInk, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 6.dp))
        Icon(PressIcons.Next, contentDescription = null, tint = PressColors.onInk, modifier = Modifier.size(14.dp))
    }
}

/** 변경 내용 + [다운로드] 대화상자 */
@Composable
fun UpdateDialogHost(vm: MainViewModel) {
    val show by vm.showUpdateDialog.collectAsStateWithLifecycle()
    val status by vm.updateStatus.collectAsStateWithLifecycle()
    if (!show) return
    val dismiss = { vm.showUpdateDialog.value = false }
    val release = when (val s = status) {
        is UpdateStatus.Available -> s.release
        is UpdateStatus.Downloading -> s.release
        is UpdateStatus.ReadyToInstall -> s.release
        is UpdateStatus.Error -> s.release
        else -> null
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (release != null) "업데이트 ${release.tag}" else "업데이트") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("현재 버전: ${vm.currentVersion}", style = MaterialTheme.typography.bodySmall)
                when (val s = status) {
                    is UpdateStatus.Checking -> Text("확인 중...")
                    is UpdateStatus.UpToDate -> Text("최신 버전이에요")
                    is UpdateStatus.Error -> Text(s.message, color = MaterialTheme.colorScheme.error)
                    is UpdateStatus.Downloading -> {
                        Text("받는 중... ${percent(s.bytes, s.total)}")
                        if (s.total > 0) CardProgress(s.bytes.toFloat() / s.total, Modifier.fillMaxWidth())
                        else CardProgress(-1f, Modifier.fillMaxWidth())
                    }
                    is UpdateStatus.ReadyToInstall -> Text("설치 화면이 안 뜨면 [설치] 를 누르세요. \"이 출처 허용\" 을 켜야 할 수 있어요.")
                    else -> {}
                }
                if (release != null && release.notes.isNotBlank()) {
                    Text("변경 내용", fontWeight = FontWeight.Bold)
                    Text(
                        release.notes,
                        modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            when (val s = status) {
                is UpdateStatus.Available -> InkButton(onClick = { vm.downloadUpdate(s.release) }) { Text("다운로드") }
                is UpdateStatus.Error -> if (s.release != null) InkButton(onClick = { vm.downloadUpdate(s.release) }) { Text("다시 받기") }
                    else InkButton(onClick = { vm.checkUpdate() }) { Text("다시 확인") }
                is UpdateStatus.ReadyToInstall -> InkButton(onClick = { vm.installUpdate(s.file) }) { Text("설치") }
                else -> {}
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("닫기") } },
    )
}

private fun percent(bytes: Long, total: Long) = if (total > 0) "${bytes * 100 / total}%" else "${bytes / 1024 / 1024}MB"
