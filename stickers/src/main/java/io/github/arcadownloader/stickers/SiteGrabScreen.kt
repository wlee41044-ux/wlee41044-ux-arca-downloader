package io.github.arcadownloader.stickers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/** 웹 페이지 화면: 다운로드 버튼을 찾아 누르고, 받은 사진·ZIP 을 한 장씩 스티커로. [페이지 사진 고르기] 도 */
@Composable
fun SiteGrabScreen(grab: SiteGrab, onClose: () -> Unit, onPick: (List<String>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        BackHandler { if (grab.web.canGoBack()) grab.web.goBack() else onClose() }
        Column(Modifier.fillMaxSize().background(Color(0xFFFDFCF9)).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "닫기", tint = Color(0xFF3A3632)) }
                Column(Modifier.weight(1f)) {
                    Text(grab.pageTitle.ifBlank { grab.pageUrl }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color(0xFF3A3632))
                    Text("붙인 짤 ${grab.pasted}장", fontSize = 12.sp, color = Color(0xFF9A948B))
                }
                Text("자동", fontSize = 12.sp, color = Color(0xFF3A3632))
                Switch(checked = grab.auto, onCheckedChange = { grab.auto = it }, modifier = Modifier.padding(horizontal = 4.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(grab.status, fontSize = 12.sp, color = Color(0xFF3A3632), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = {
                    scope.launch {
                        val urls = grab.pageImages()
                        if (urls.isEmpty()) android.widget.Toast.makeText(context, "이 페이지에서 사진을 못 찾았어요", android.widget.Toast.LENGTH_SHORT).show()
                        else onPick(urls)
                    }
                }) { Text("페이지 사진 고르기", fontSize = 12.sp) }
            }
            if (grab.found.isNotEmpty()) LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(grab.found, key = { it.index }) { f ->
                    AssistChip(onClick = { grab.click(f) }, label = { Text(f.text, maxLines = 1, fontSize = 12.sp) }, enabled = f.enabled)
                }
            }
            AndroidView(factory = { grab.attach(it) }, modifier = Modifier.weight(1f).fillMaxWidth())
        }
    }
}
