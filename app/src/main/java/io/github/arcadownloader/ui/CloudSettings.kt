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
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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

    // ---- 쉬운 연결 (마법사): ① BotFather 에서 봇 만들고 토큰 복사 → 앱으로 오면 복사한 토큰을 알아서 넣음
    //      ② [채널에 봇 넣기] → 텔레그램에서 채널 고르기·관리자 확인 → 앱으로 오면 그 채널을 알아서 찾아 연결 ----
    /** 확인한 토큰과 봇 이름 (아직 채널 전) — 화면에만, 저장은 연결이 끝날 때 */
    val wizToken = MutableStateFlow<String?>(null)
    val wizBot = MutableStateFlow<String?>(null)
    val wizWaiting = MutableStateFlow(false)
    private var baseline: Set<Long> = emptySet()
    private var waitJob: kotlinx.coroutines.Job? = null

    /** 복사한 글(클립보드)에 봇 토큰이 있으면 확인해서 넣음. 찾았으면 true */
    fun useToken(text: String?, fromClipboard: Boolean, onUsed: () -> Unit = {}): Boolean {
        val token = io.github.arcadownloader.core.Telegram.findToken(text) ?: run {
            if (!fromClipboard) tgMessage.value = "복사한 글에 봇 토큰이 없어요. BotFather 가 준 \"123456789:AA…\" 를 복사해 주세요"
            return false
        }
        if (token == wizToken.value) return true
        viewModelScope.launch {
            tgBusy.value = true
            try {
                val bot = TelegramClient(app.http, token).botName()
                baseline = runCatching { TelegramClient(app.http, token).adminChannels().map { it.id }.toSet() }.getOrDefault(emptySet())
                wizToken.value = token
                wizBot.value = bot
                tgMessage.value = "봇 @$bot 을 찾았어요. 이제 ② 채널에 봇 넣기"
                onUsed()
                if (viaPickle) {
                    // 피클이 채널에 봇을 이미 넣었을 수 있음 → 이미 관리자인 채널도 바로 연결, 아직이면 기다림
                    baseline = emptySet()
                    tgMessage.value = "봇 @$bot 을 찾았어요. 피클이 채널에 봇을 넣으면 알아서 연결해요"
                    waitForChannel()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tgMessage.value = "토큰을 확인하지 못했어요: ${e.message}"
            } finally {
                tgBusy.value = false
            }
        }
        return true
    }

    /** 채널에 봇을 넣고 돌아올 때까지 2초마다 확인 (최대 3분). 새로 관리자로 들어간 채널을 찾으면 바로 연결 */
    fun waitForChannel() {
        val token = wizToken.value ?: return
        waitJob?.cancel()
        waitJob = viewModelScope.launch {
            wizWaiting.value = true
            try {
                val tg = TelegramClient(app.http, token)
                repeat(90) { attempt ->
                    val list = runCatching { tg.adminChannels() }.getOrDefault(emptyList())
                    // 새로 관리자로 들어간 채널. 예전부터 관리자인 채널을 다시 고른 경우는 20초 뒤 가장 최근 것
                    val c = list.lastOrNull { it.id !in baseline } ?: if (attempt >= 10) list.lastOrNull() else null
                    if (c != null) {
                        tg.sendText(c.id, "✅ 아카 다운로더가 연결됐어요. 앞으로 사진이 이 채널에 저장돼요.")
                        app.settings.setTelegram(token, c.id, c.title)
                        tgMessage.value = "연결됐어요 (@${wizBot.value} → ${c.title}). 채널에 확인 메시지를 보냈어요"
                        wizToken.value = null; wizBot.value = null
                        return@launch
                    }
                    kotlinx.coroutines.delay(2000)
                }
                tgMessage.value = "채널을 아직 못 찾았어요. 텔레그램에서 봇을 채널 관리자로 넣었는지 확인하고 [채널에 봇 넣기]를 다시 눌러 주세요"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tgMessage.value = "연결하지 못했어요: ${e.message}"
            } finally {
                wizWaiting.value = false
            }
        }
    }

    /** 피클(AI 비서)에게 등록을 맡김 */
    var viaPickle = false

    /** [토큰 새로 바꾸기]: BotFather /revoke 로 받은 새 토큰(같은 봇)으로 바꿈 → 예전 토큰(피클이 본 것)은 못 씀 */
    fun rotateToken(text: String?, onDone: () -> Unit) {
        val t = io.github.arcadownloader.core.Telegram.findToken(text) ?: return
        val c = config.value
        val old = c.telegramToken ?: return
        if (t == old || !c.telegramReady) return
        if (t.substringBefore(':') != old.substringBefore(':')) { tgMessage.value = "복사한 토큰이 다른 봇의 것이에요. 지금 연결된 봇을 골라 주세요"; return }
        viewModelScope.launch {
            tgBusy.value = true
            try {
                TelegramClient(app.http, t).botName()
                app.settings.setTelegram(t, c.telegramChatId!!, c.telegramChatTitle ?: "채널")
                onDone()
                tgMessage.value = "토큰을 새로 바꿨어요. 예전 토큰은 이제 아무도 못 써요"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tgMessage.value = "새 토큰을 확인하지 못했어요: ${e.message}"
            } finally {
                tgBusy.value = false
            }
        }
    }

    fun resetWizard() { waitJob?.cancel(); wizToken.value = null; wizBot.value = null; tgMessage.value = null }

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
            TokenRotate(vm, tgBusy)
            TelegramBackupCard()
        } else {
            TelegramWizard(vm, tgBusy)
            var manual by remember { mutableStateOf(false) }
            TextButton(onClick = { manual = !manual }) { Text(if (manual) "직접 넣기 접기" else "토큰·채널 ID 직접 넣기") }
            if (manual) {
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

/**
 * 텔레그램 쉬운 연결: ① BotFather 열기 → 봇 만들고 토큰 복사 → 앱으로 오면 클립보드에서 토큰을 알아서 넣음(쓴 뒤 클립보드 비움)
 * ② [채널에 봇 넣기] → 텔레그램이 채널 고르기·관리자 권한 화면을 엶 → 앱으로 오면 그 채널을 찾아 연결.
 */
@Composable
private fun TelegramWizard(vm: CloudViewModel, busy: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bot by vm.wizBot.collectAsStateWithLifecycle()
    val waiting by vm.wizWaiting.collectAsStateWithLifecycle()
    val clipboard = remember { context.getSystemService(android.content.ClipboardManager::class.java) }
    fun readClip(): String? = runCatching { clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
    fun clearClip() { runCatching { if (android.os.Build.VERSION.SDK_INT >= 28) clipboard?.clearPrimaryClip() } }
    fun open(url: String) = runCatching {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { android.widget.Toast.makeText(context, "텔레그램 앱을 열지 못했어요. 텔레그램을 설치해 주세요", android.widget.Toast.LENGTH_LONG).show() }

    // 앱으로 돌아올 때(창에 포커스가 와야 클립보드를 읽을 수 있음) 복사한 토큰 찾기
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner, bot) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && bot == null) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    vm.useToken(readClip(), fromClipboard = true)
                }, 400)
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    // 연결이 끝나면(이 칸이 사라질 때) 클립보드에 남은 토큰을 지움 — 앱이 중간에 꺼져도 다시 읽을 수 있게 그때까지는 둠
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (vm.config.value.telegramReady && io.github.arcadownloader.core.Telegram.findToken(readClip()) != null) clearClip() }
    }
    androidx.compose.material3.Card(Modifier.fillMaxWidth()) {
        androidx.compose.foundation.layout.Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("쉬운 연결 (2단계)", fontWeight = FontWeight.SemiBold)
            val step1Done = bot != null
            Text((if (step1Done) "✓ " else "① ") + "봇 만들기" + (bot?.let { " — @$it" } ?: ""), fontWeight = FontWeight.Medium)
            if (!step1Done) {
                // BotFather 에 보낼 글을 입력칸에 미리 넣어 엶 → 사용자는 [보내기]만 누르고 앱으로 돌아옴 (3번)
                var sent by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
                var botId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(io.github.arcadownloader.core.Telegram.suggestBotUsername()) }
                val steps = listOf(
                    Triple("/newbot", "봇 만들기 시작", "/newbot"),
                    Triple("아카 저장소", "봇 이름 보내기", "아카 저장소"),
                    Triple(botId, "봇 아이디 보내기", botId),
                )
                PickleButton(vm, botId)
                Text("직접 하기", fontWeight = FontWeight.Medium)
                Hint("버튼을 누르면 텔레그램 BotFather 가 글이 써진 채로 열려요 → 보내기(▶)만 누르고 이 앱으로 돌아와 다음 버튼을 누르세요. BotFather 를 처음 열면 아래 [시작]을 먼저 누르고 1번을 다시 눌러요")
                steps.forEachIndexed { i, (text, label, _) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val btn: @Composable () -> Unit = { Text("${i + 1}. $label") }
                        if (i == sent) Button(onClick = { open(io.github.arcadownloader.core.Telegram.botFatherLink(text)); sent = i + 1 }) { btn() }
                        else OutlinedButton(onClick = { open(io.github.arcadownloader.core.Telegram.botFatherLink(text)); sent = maxOf(sent, i + 1) }) { btn() }
                        Text((if (i < sent) "✓ " else "") + text, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (sent >= 3) {
                    Hint("BotFather 가 토큰(123456789:AA… 빨간 글씨)을 주면 한 번 눌러 복사 → 이 앱으로 돌아오면 알아서 넣어요 (연결이 끝나면 클립보드에서 지워요)")
                    Hint("\"이미 있는 아이디\" 라고 하면 [다른 아이디] → 3번 다시")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { botId = io.github.arcadownloader.core.Telegram.suggestBotUsername(); if (sent > 2) sent = 2 }) { Text("다른 아이디") }
                    TextButton(onClick = { vm.useToken(readClip(), fromClipboard = false) }, enabled = !busy) { Text("복사한 토큰 넣기") }
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp))
                }
                Hint("앱을 다시 깔았다면 새로 만들지 말고: BotFather 에서 /mybots → 예전 봇 → API Token 을 복사해 돌아오고, ② 에서 예전 채널을 고르면 고정해 둔 백업으로 책 목록을 되살려요")
            } else {
                Text("② 채널에 봇 넣기", fontWeight = FontWeight.Medium)
                Hint("[채널에 봇 넣기] → 텔레그램에서 사진을 저장할 채널 고르기(없으면 텔레그램에서 비공개 채널을 먼저 만들어요) → 관리자 권한 확인 → 이 앱으로 돌아오면 알아서 연결해요")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { open(io.github.arcadownloader.core.Telegram.addToChannelLink(bot!!)); vm.waitForChannel() }) { Text("채널에 봇 넣기") }
                    TextButton(onClick = vm::resetWizard) { Text("처음부터") }
                    if (waiting) CircularProgressIndicator(Modifier.size(20.dp))
                }
                if (waiting) Hint("채널에 봇이 들어오길 기다리는 중… (최대 3분)")
            }
        }
    }
}

/** 텔레그램 백업: 채널에 고정한 백업 상태 + 다시 깐 뒤 찾은 백업 복원 */
@Composable
private fun TelegramBackupCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = remember { io.github.arcadownloader.ArcaApp.from(context) }
    val backup = io.github.arcadownloader.cloud.TelegramBackup
    val found by backup.found.collectAsStateWithLifecycle()
    val status by backup.status.collectAsStateWithLifecycle()
    val busy by backup.busy.collectAsStateWithLifecycle()
    found?.let { f ->
        androidx.compose.material3.Card(Modifier.fillMaxWidth()) {
            androidx.compose.foundation.layout.Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val date = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.KOREA).format(java.util.Date(f.date))
                Text("채널에서 백업을 찾았어요", fontWeight = FontWeight.SemiBold)
                Text("$date 백업 · 책 ${f.backup.books.size}권 (이 폰에 없는 책 ${f.newBooks}권)")
                Hint("복원하면 텔레그램·메가에 올려 둔 책들이 보관함에 다시 생겨요 (책갈피·분류·번역 정보 포함). 메가 영상은 메가에 다시 로그인해야 열려요")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { backup.restore(app) }, enabled = !busy) { Text("복원하기") }
                    TextButton(onClick = { backup.skip(app) }, enabled = !busy) { Text("복원 안 함") }
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp))
                }
            }
        }
    }
    Hint("텔레그램에 올린 책의 기록(쪽 목록·책갈피·분류)을 채널에 백업 파일로 올리고 고정해 둬요. 기록이 바뀌면 알아서 새로 고쳐요")
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    if (found == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { backup.backupNow(app) }, enabled = !busy) { Text("지금 백업하기") }
            if (busy) CircularProgressIndicator(Modifier.size(20.dp))
        }
    }
}

private const val PICKLE = "com.pickle.client"

/** 피클(AI 비서)에게 보낼 지시문 */
private fun picklePrompt(botId: String) = """
텔레그램에서 아래 일을 대신 해 줘. 텔레그램 로그인이 필요하면 web.telegram.org 에서 나한테 로그인을 요청해 줘.
1. @BotFather 에게 /newbot 을 보내고, 봇 이름은 "아카 저장소", 봇 아이디는 "$botId" 로 만들어 줘. 아이디가 이미 있으면 _bot 앞에 숫자를 붙여서 다시 해 줘.
2. BotFather 가 준 봇 토큰(123456789:AA… 모양)을 나한테 그대로 보여 줘.
3. 비공개 채널 "아카 저장소" 를 만들어 줘 (이미 있으면 그 채널을 써 줘).
4. 방금 만든 봇을 그 채널 관리자로 넣어 줘. 권한은 메시지 보내기, 메시지 수정, 메시지 삭제를 켜 줘.
다른 채널이나 대화는 건드리지 마.
""".trim()

/** 피클로 등록: 지시문을 복사하고 피클을 엶 (보내기 공유 → 안 되면 그냥 열기 → 없으면 플레이 스토어) */
@Composable
private fun PickleButton(vm: CloudViewModel, botId: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.Card(Modifier.fillMaxWidth()) {
        androidx.compose.foundation.layout.Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("피클(AI 비서)에게 맡기기", fontWeight = FontWeight.Medium)
            Hint("누르면 지시문이 복사된 채로 피클이 열려요 → 보내기만 누르세요. 피클이 준 토큰을 복사해 이 앱으로 돌아오면 알아서 연결해요")
            Hint("⚠ 피클은 자기 서버의 브라우저에서 웹 텔레그램에 내 계정으로 로그인해서 해요. 그동안 텔레그램 계정 전체를 피클이 쓸 수 있어요. 끝나면 피클의 텔레그램 연결을 끊고, 여기서 [토큰 새로 바꾸기]를 해 두세요")
            Button(onClick = {
                val prompt = picklePrompt(botId)
                vm.viaPickle = true
                context.getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText("피클 지시문", prompt))
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, prompt).setPackage(PICKLE)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                val opened = runCatching { context.startActivity(send) }.isSuccess ||
                    context.packageManager.getLaunchIntentForPackage(PICKLE)?.let { runCatching { context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess } == true
                if (opened) {
                    android.widget.Toast.makeText(context, "지시문을 복사해 뒀어요. 입력칸이 비어 있으면 꾹 눌러 붙여넣고 보내세요", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    android.widget.Toast.makeText(context, "피클이 설치돼 있지 않아요. 설치한 뒤 다시 눌러 주세요", android.widget.Toast.LENGTH_LONG).show()
                    runCatching {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$PICKLE")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.recoverCatching {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=$PICKLE")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }) { Text("피클로 등록하기") }
        }
    }
}

/** [토큰 새로 바꾸기]: BotFather 에 /revoke 를 써서 열고, 새 토큰을 복사해 돌아오면 바꿈 */
@Composable
private fun TokenRotate(vm: CloudViewModel, busy: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = remember { context.getSystemService(android.content.ClipboardManager::class.java) }
    var waiting by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    fun readClip(): String? = runCatching { clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner, waiting) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && waiting) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    vm.rotateToken(readClip()) {
                        waiting = false
                        runCatching { if (android.os.Build.VERSION.SDK_INT >= 28) clipboard?.clearPrimaryClip() }
                    }
                }, 400)
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = {
            waiting = true
            runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(io.github.arcadownloader.core.Telegram.botFatherLink("/revoke"))).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, enabled = !busy) { Text("토큰 새로 바꾸기") }
        if (waiting) TextButton(onClick = { waiting = false }) { Text("그만") }
    }
    if (waiting) Hint("BotFather 에서 보내기 → 연결된 봇 고르기 → 새 토큰을 눌러 복사 → 이 앱으로 돌아오면 알아서 바꿔요")
    else Hint("토큰을 남(피클 등)이 봤다면 새로 바꿔 두세요. 예전 토큰은 못 쓰게 돼요")
}
