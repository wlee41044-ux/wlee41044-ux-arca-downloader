package io.github.arcadownloader.ui

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.cloud.MegaClient
import io.github.arcadownloader.cloud.TelegramClient
import io.github.arcadownloader.core.MegaCrypto
import io.github.arcadownloader.core.MegaException
import io.github.arcadownloader.data.CloudConfig
import io.github.arcadownloader.data.MegaAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/** 설정 > 텔레그램 + 메가: 봇 연결, 메가 로그인 */
class CloudViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ArcaApp
    val config: StateFlow<CloudConfig> = app.settings.cloud.stateIn(viewModelScope, SharingStarted.Eagerly, CloudConfig())
    val tgBusy = MutableStateFlow(false)
    val tgMessage = MutableStateFlow<String?>(null)
    val megaBusy = MutableStateFlow(false)
    val megaMessage = MutableStateFlow<String?>(null)

    fun connectTelegram(tokenRaw: String, chatRaw: String) {
        val token = tokenRaw.trim()
        if (token.isEmpty()) { tgMessage.value = "봇 토큰을 넣어 주세요"; return }
        viewModelScope.launch {
            tgBusy.value = true
            tgMessage.value = null
            try {
                val tg = TelegramClient(app.http, token)
                val bot = tg.botName()
                val manual = chatRaw.trim().takeIf { it.isNotEmpty() }
                val (chatId, title) = if (manual != null) {
                    val id = manual.toLongOrNull() ?: throw IllegalArgumentException("채널 ID 는 -100 으로 시작하는 숫자예요")
                    id to "채널 $id"
                } else {
                    val found = tg.findChannels()
                    val c = found.firstOrNull()
                        ?: throw IllegalArgumentException("봇(@$bot)이 들어간 채널을 찾지 못했어요. 채널에 아무 글이나 하나 올린 뒤 다시 눌러 주세요")
                    c.id to c.title
                }
                tg.sendText(chatId, "✅ 아카 다운로더가 연결됐어요. 앞으로 사진이 이 채널에 저장돼요.")
                app.settings.setTelegram(token, chatId, title)
                tgMessage.value = "연결됐어요 (@$bot → $title). 채널에 확인 메시지를 보냈어요"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tgMessage.value = e.message ?: "연결 실패"
            } finally {
                tgBusy.value = false
            }
        }
    }

    fun disconnectTelegram() {
        viewModelScope.launch { app.settings.clearTelegram(); tgMessage.value = "텔레그램 연결을 끊었어요" }
    }

    fun loginMega(email: String, password: String, onSuccess: () -> Unit) {
        if (email.isBlank() || password.isEmpty()) { megaMessage.value = "이메일과 비밀번호를 넣어 주세요"; return }
        viewModelScope.launch {
            megaBusy.value = true
            megaMessage.value = "로그인 중... (10초쯤 걸릴 수 있어요)"
            try {
                val s = MegaClient(app.http).login(email, password)
                val acc = MegaAccount(s.email, s.sid, MegaCrypto.b64encode(s.masterKey), s.user)
                app.settings.addMegaAccount(acc)
                megaMessage.value = "로그인됐어요 (${s.email})"
                onSuccess()
                quota(acc)
            } catch (e: CancellationException) {
                throw e
            } catch (e: MegaException) {
                megaMessage.value = e.message
            } catch (e: Exception) {
                megaMessage.value = "로그인 실패: ${e.message}"
            } finally {
                megaBusy.value = false
            }
        }
    }

    /** 모든 계정 용량 새로 확인 */
    fun refreshQuota() {
        val list = config.value.megaAccounts
        if (list.isEmpty()) return
        viewModelScope.launch {
            megaMessage.value = "용량 확인 중..."
            var failed = 0
            for (acc in list) if (!quota(acc)) failed++
            megaMessage.value = if (failed == 0) "용량을 새로 확인했어요" else "${failed}개 계정 확인 실패 (로그인 만료면 로그아웃 후 다시 로그인)"
        }
    }

    private suspend fun quota(acc: MegaAccount): Boolean = try {
        val (used, total) = MegaClient(app.http, acc.sid, MegaCrypto.b64decode(acc.masterKey)).quota()
        app.settings.setMegaQuota(acc.email, used, total)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    fun logoutMega(email: String) {
        viewModelScope.launch { app.settings.removeMegaAccount(email); megaMessage.value = "$email 로그아웃했어요" }
    }

    fun gb(bytes: Long) = String.format(Locale.US, "%.1fGB", bytes / 1024.0 / 1024 / 1024)
}

@Composable
fun CloudSettingsSection(wifiOnly: @Composable () -> Unit) {
    val vm: CloudViewModel = viewModel()
    val config by vm.config.collectAsStateWithLifecycle()
    val tgBusy by vm.tgBusy.collectAsStateWithLifecycle()
    val tgMessage by vm.tgMessage.collectAsStateWithLifecycle()
    val megaBusy by vm.megaBusy.collectAsStateWithLifecycle()
    val megaMessage by vm.megaMessage.collectAsStateWithLifecycle()

    SettingsSection("텔레그램 + 메가") {
        Hint("'텔레그램 + 메가' 로 저장하면 사진은 텔레그램 비공개 채널에 원본 파일로, 영상·기타 파일은 메가에 올려요")

        Text("텔레그램 (사진)", fontWeight = FontWeight.SemiBold)
        if (config.telegramReady) {
            Text("연결됨: ${config.telegramChatTitle ?: config.telegramChatId}")
            OutlinedButton(onClick = vm::disconnectTelegram) { Text("연결 끊기") }
        } else {
            var token by remember { mutableStateOf("") }
            var chat by remember { mutableStateOf("") }
            OutlinedTextField(
                value = token, onValueChange = { token = it.trim() }, singleLine = true,
                label = { Text("봇 토큰") }, visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = chat, onValueChange = { v -> chat = v.filter { it.isDigit() || it == '-' } }, singleLine = true,
                label = { Text("채널 ID (비워 두면 자동으로 찾기)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.connectTelegram(token, chat) }, enabled = !tgBusy) { Text("연결") }
                if (tgBusy) CircularProgressIndicator(Modifier)
            }
            Hint("BotFather 에서 받은 토큰. 봇을 채널 관리자로 넣고 '메시지 보내기' 권한을 켜 주세요")
        }
        tgMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

        Text("메가 (영상·기타 파일)", fontWeight = FontWeight.SemiBold)
        config.megaAccounts.forEachIndexed { i, acc ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text("${i + 1}. ${acc.email}")
                    val q = if (acc.totalBytes > 0) "사용 ${vm.gb(acc.usedBytes)} / ${vm.gb(acc.totalBytes)}" +
                        (if (acc.totalBytes - acc.usedBytes < 200L * 1024 * 1024) " · 거의 가득" else "")
                    else "용량 모름"
                    Hint(q)
                }
                androidx.compose.material3.TextButton(onClick = { vm.logoutMega(acc.email) }) { Text("로그아웃") }
            }
        }
        if (config.megaAccounts.isNotEmpty()) {
            OutlinedButton(onClick = vm::refreshQuota) { Text("용량 확인") }
            Hint("위 계정부터 쓰고, 가득 차면 다음 계정으로 넘어가요")
        }
        var adding by remember { mutableStateOf(false) }
        if (config.megaAccounts.isEmpty() || adding) {
            var email by remember { mutableStateOf(if (config.megaAccounts.isEmpty()) config.megaEmail.orEmpty() else "") }
            var password by remember { mutableStateOf("") }
            OutlinedTextField(
                value = email, onValueChange = { email = it.trim() }, singleLine = true, label = { Text("메가 이메일") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password, onValueChange = { password = it }, singleLine = true, label = { Text("비밀번호") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.loginMega(email, password) { adding = false; email = "" }; password = "" }, enabled = !megaBusy) { Text("로그인") }
                if (adding) androidx.compose.material3.TextButton(onClick = { adding = false }) { Text("취소") }
                if (megaBusy) CircularProgressIndicator(Modifier)
            }
            Hint("비밀번호는 저장하지 않고 로그인 세션만 폰에 보관해요. 2단계 인증을 켠 계정은 아직 안 돼요. 메가에 로그인하지 않으면 50MB 이하 영상은 텔레그램으로 보내요")
        } else {
            OutlinedButton(onClick = { adding = true }) { Text("메가 계정 추가") }
        }
        megaMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

        wifiOnly()
    }
}
