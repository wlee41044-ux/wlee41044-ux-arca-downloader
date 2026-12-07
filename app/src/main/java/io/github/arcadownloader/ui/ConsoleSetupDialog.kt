package io.github.arcadownloader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.security.MessageDigest

private const val CONSOLE = "https://console.cloud.google.com"

private data class SetupStep(val title: String, val path: String, val url: String, val detail: String? = null)

private val steps = listOf(
    SetupStep("1. 프로젝트 만들기", "구글 클라우드 콘솔 → 새 프로젝트", "$CONSOLE/projectcreate", "이름은 아무거나 (예: arca-downloader)"),
    SetupStep("2. Google Drive API 사용", "API 및 서비스 → 라이브러리 → Google Drive API → 사용", "$CONSOLE/apis/library/drive.googleapis.com"),
    SetupStep("3. OAuth 동의 화면", "Google 인증 플랫폼 → 개요 → 시작하기", "$CONSOLE/auth/overview", "대상은 \"외부\", 앱 이름과 이메일만 넣고 저장"),
    SetupStep("4. 테스트 사용자 추가", "Google 인증 플랫폼 → 대상 → 테스트 사용자 → 사용자 추가", "$CONSOLE/auth/audience", "앱에 연결할 구글 계정 이메일을 모두 추가"),
    SetupStep("5. Android 클라이언트 만들기", "Google 인증 플랫폼 → 클라이언트 → 클라이언트 만들기 → Android", "$CONSOLE/auth/clients/create", "아래 패키지 이름과 SHA-1 을 붙여넣고 만들기"),
)

/** "UnregisteredOnApiConsole" 일 때: 구글 클라우드 콘솔 등록 방법을 경로 + 링크로 안내 */
@Composable
fun ConsoleSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val sha1 = remember { signingSha1(context) ?: "(확인 실패 — README 참고)" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("구글 콘솔에 앱 등록이 안 됐어요") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("드라이브 로그인은 구글 클라우드 콘솔에 이 앱을 등록해야 돼요. 한 번만 하면 돼요 (PC 브라우저가 편해요).")
                for (s in steps) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(s.title, fontWeight = FontWeight.SemiBold)
                        Text(s.path, style = MaterialTheme.typography.bodySmall)
                        s.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { openUrl(context, s.url) }) { Text("열기") }
                            OutlinedButton(onClick = { copy(context, "링크", s.url) }) { Text("링크 복사") }
                        }
                    }
                }
                CopyValue("패키지 이름", context.packageName)
                CopyValue("SHA-1", sha1)
                Text(
                    "등록하고 몇 분 뒤에 다시 [계정 추가]를 눌러 주세요. \"확인되지 않은 앱\" 경고가 나오면 [계속]을 누르면 돼요.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
private fun CopyValue(label: String, value: String) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { copy(context, label, value) }) { Text("복사") }
        }
    }
}

private fun copy(context: Context, label: String, value: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText(label, value))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "$label 복사됨", Toast.LENGTH_SHORT).show()
}

/** 설치된 앱의 서명 인증서 SHA-1 (콘솔에 넣는 값) */
@Suppress("DEPRECATION")
private fun signingSha1(context: Context): String? = runCatching {
    val pm = context.packageManager
    val cert = if (Build.VERSION.SDK_INT >= 28) {
        val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        info.signingInfo?.apkContentsSigners?.firstOrNull()
    } else {
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
    } ?: return null
    MessageDigest.getInstance("SHA-1").digest(cert.toByteArray()).joinToString(":") { "%02X".format(it) }
}.getOrNull()
