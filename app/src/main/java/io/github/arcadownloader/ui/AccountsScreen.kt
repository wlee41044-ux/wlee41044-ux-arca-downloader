package io.github.arcadownloader.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arcadownloader.core.DriveQuota
import io.github.arcadownloader.data.DriveAccount
import io.github.arcadownloader.drive.DriveAuth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(onBack: () -> Unit, vm: AccountsViewModel = viewModel()) {
    val context = LocalContext.current
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val event by vm.event.collectAsStateWithLifecycle()
    var consentEmail by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<DriveAccount?>(null) }
    var showSetup by remember { mutableStateOf(false) }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val email = consentEmail
        consentEmail = null
        if (r.resultCode == Activity.RESULT_OK && email != null) vm.connect(email)
        else Toast.makeText(context, "로그인을 취소했어요", Toast.LENGTH_SHORT).show()
    }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        DriveAuth.emailFromChooser(r.data)?.let { vm.connect(it) }
    }

    LaunchedEffect(event) {
        when (val e = event) {
            is AccountEvent.NeedsConsent -> {
                consentEmail = e.email
                consent.launch(e.intent)
            }
            is AccountEvent.Message -> Toast.makeText(context, e.text, Toast.LENGTH_LONG).show()
            AccountEvent.Unregistered -> showSetup = true
            null -> {}
        }
        if (event != null) vm.event.value = null
    }
    LaunchedEffect(Unit) { vm.refreshQuotas() }
    if (showSetup) ConsoleSetupDialog(onDismiss = { showSetup = false })

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("드라이브 계정 관리") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") }
                },
                actions = {
                    IconButton(onClick = { vm.refreshQuotas() }, enabled = !busy) {
                        Icon(Icons.Default.Refresh, contentDescription = "용량 새로고침")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Hint("위에 있는 계정부터 사용해요. 남은 용량이 (글 크기 + 여유분)보다 적으면 다음 계정에 저장해요. 각 계정에 \"아카 다운로더\" 폴더가 따로 생겨요.")
                    Button(onClick = { chooser.launch(DriveAuth.chooseAccountIntent()) }, enabled = !busy) { Text("계정 추가") }
                }
            }
            if (accounts.isEmpty()) {
                item { Text("연결된 계정이 없어요", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            itemsIndexed(accounts, key = { _, a -> a.id }) { i, acc ->
                AccountCard(
                    acc,
                    rank = i + 1,
                    canUp = i > 0,
                    canDown = i < accounts.lastIndex,
                    onUp = { vm.move(acc, up = true) },
                    onDown = { vm.move(acc, up = false) },
                    onToggle = { vm.setEnabled(acc, it) },
                    onRelogin = { vm.connect(acc.email) },
                    onRemove = { removing = acc },
                )
            }
        }
    }

    removing?.let { acc ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("계정 삭제") },
            text = { Text("${acc.email} 연결을 끊을까요? 드라이브의 파일은 지워지지 않아요. 이 계정에 저장한 보관함 글은 \"다시 로그인 필요\"로 표시돼요.") },
            confirmButton = { TextButton(onClick = { vm.remove(acc); removing = null }) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("취소") } },
        )
    }
}

@Composable
private fun AccountCard(
    acc: DriveAccount,
    rank: Int,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRelogin: () -> Unit,
    onRemove: () -> Unit,
) {
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("$rank. ${acc.email}", fontWeight = FontWeight.SemiBold)
                    acc.displayName?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                Text(if (acc.enabled) "사용" else "사용 안 함", style = MaterialTheme.typography.bodySmall)
                Switch(checked = acc.enabled, onCheckedChange = onToggle)
            }
            val quota = if (acc.quotaCheckedAt == null) "용량 확인 전"
            else "${DriveQuota.formatBytes(acc.usageBytes)} / ${acc.limitBytes?.let { DriveQuota.formatBytes(it) } ?: "무제한"} 사용"
            Text(quota, style = MaterialTheme.typography.bodyMedium)
            acc.limitBytes?.takeIf { it > 0 }?.let { limit ->
                LinearProgressIndicator(
                    progress = { (acc.usageBytes.toFloat() / limit).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (acc.needsReauth) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("다시 로그인 필요", color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    Button(onClick = onRelogin) { Text("다시 로그인") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onUp, enabled = canUp) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "우선순위 올리기") }
                IconButton(onClick = onDown, enabled = canDown) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "우선순위 내리기") }
                Spacer1()
                OutlinedButton(onClick = onRemove) {
                    Icon(Icons.Default.Delete, contentDescription = null)
                    Text("삭제")
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Spacer1() {
    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
}
