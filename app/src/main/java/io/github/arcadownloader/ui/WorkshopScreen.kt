package io.github.arcadownloader.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.viewer.AiZipExchange
import io.github.arcadownloader.viewer.AutoTranslate
import io.github.arcadownloader.viewer.LangScan
import io.github.arcadownloader.viewer.WatermarkRemover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** 작업실 위쪽에서 고르는 작업들 (놓인 차례대로) */
enum class Job(val title: String, val hint: String) {
    RECEIVE("링크 받기", "글·트윗·다른 사이트 링크를 붙여넣어 받아요"),
    UPLOAD("파일 올리기", "폰에 있는 사진·영상·ZIP 을 보관함에 넣어요"),
    AUTO("자동 역식", "글자를 읽고 번역해서 말풍선에 넣어요"),
    AI("AI 번역", "ChatGPT 같은 AI 앱에 ZIP 으로 맡겨요 (효과음까지)"),
    DONE("번역본", "번역한 책을 읽고, 고치고, 원본으로 되돌려요"),
    MARK("워터마크", "쪽마다 찍힌 사이트 주소·로고를 지워요"),
    SCAN("외국어 찾기", "번역 안 된 책을 알아서 찾아 줘요"),
    ;
    internal val icon: ImageVector get() = when (this) {
        RECEIVE -> GameIcons.Download; UPLOAD -> GameIcons.Upload; AUTO -> GameIcons.Translate; AI -> GameIcons.Spark
        DONE -> GameIcons.Book; MARK -> GameIcons.Brush; SCAN -> GameIcons.Find
    }
    internal val color: Color get() = when (this) {
        RECEIVE -> Game.green; UPLOAD -> Game.blue; AUTO -> Game.yellow; AI -> Game.purple; DONE -> Game.pink; MARK -> Game.teal; SCAN -> Game.orange
    }
    /** 번역 화면을 같이 쓰는 작업 */
    val translating get() = this == AUTO || this == AI || this == DONE || this == SCAN
}

/** 지금 하고 있는 일: 얼마나 됐는지(0~1, 모르면 음수) + 한 줄 */
private data class Doing(val job: Job, val progress: Float, val line: String)

private fun part(done: Int, total: Int) = if (total > 0) done.toFloat() / total else -1f

/**
 * 작업실: 위 서랍에서 작업 카드를 고르면 아래 탁자에 그 작업이 펼쳐짐.
 * 아무것도 안 골랐으면 탁자에 그림 카드와 지금 하는 일 카드가 놓임.
 */
@Composable
fun WorkshopScreen(
    vm: MainViewModel, archiveVm: ArchiveViewModel, job: Job?, onJob: (Job?) -> Unit,
    onOpenReview: (Long) -> Unit, onOpenSite: (String) -> Unit, onRead: (Long) -> Unit,
    request: List<Long>?, onRequestTaken: () -> Unit,
) {
    val context = LocalContext.current
    val active by vm.active.collectAsStateWithLifecycle()
    val review by vm.review.collectAsStateWithLifecycle()
    val down by vm.progress.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val auto by AutoTranslate.state.collectAsState()
    val export by AiZipExchange.export.collectAsState()
    val mark by WatermarkRemover.state.collectAsState()
    val scan by LangScan.state.collectAsState()
    val doing = buildList {
        active.firstOrNull { it.status == PostStatus.RUNNING }?.let { p ->
            val live = down.postId == p.id
            val n = if (live) down.done else p.downloaded; val of = if (live && down.total > 0) down.total else p.total
            add(Doing(Job.RECEIVE, part(n, of), if (of > 0) "받는 중 $n/${of}장" else "받을 준비 중"))
        }
        importing?.let { add(Doing(Job.UPLOAD, part(it.first, it.second), "가져오는 중 ${it.first}/${it.second}")) }
        auto?.takeIf { !it.finished }?.let { add(Doing(Job.AUTO, part(it.done, it.total), "자동 역식" + if (it.total > 0) " ${it.done}/${it.total}쪽" else " 준비 중")) }
        export?.takeIf { !it.finished }?.let { add(Doing(Job.AI, part(it.done, it.total), "보낼 파일 만드는 중")) }
        mark?.takeIf { it.busy }?.let { add(Doing(Job.MARK, part(it.done, it.total), "워터마크" + if (it.total > 0) " ${it.done}/${it.total}쪽" else " 준비 중")) }
        scan?.takeIf { !it.finished }?.let { add(Doing(Job.SCAN, part(it.done, it.total), "외국어 찾는 중 ${it.done}/${it.total}권")) }
    }
    val cards = Job.entries.map { j ->
        val waiting = when (j) {
            Job.RECEIVE -> (active.size + review.size).takeIf { it > 0 }?.toString()
            Job.AUTO -> "끝".takeIf { auto?.finished == true }
            Job.AI -> "끝".takeIf { export?.finished == true }
            Job.MARK -> "!".takeIf { mark?.step == WatermarkRemover.Step.CHOOSE }
            Job.SCAN -> "끝".takeIf { scan?.finished == true }
            else -> null
        }
        JobCard(j.name, j.title, j.icon, j.color, waiting, doing.firstOrNull { it.job == j }?.progress)
    }
    var open by rememberSaveable { mutableStateOf(true) }
    // 글자를 넣는 동안은 자판이 화면을 차지하니 서랍을 접어 둠
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val typing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    BackHandler(enabled = job != null) { onJob(null) }

    Column(Modifier.fillMaxSize().tableTop().imePadding()) {
        JobDrawer(cards, job?.name, open && !typing, onToggle = { open = !open }, onPick = { k -> val j = Job.valueOf(k); onJob(if (j == job) null else j) })
        if (job == null) BoxWithConstraints(Modifier.weight(1f)) {
            val h = maxHeight
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = h).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                UpdateBanner(vm)
                PermissionCard()
                val sky by produceState(Sky.at(java.time.LocalTime.now().hour)) { while (true) { delay(60_000); value = Sky.at(java.time.LocalTime.now().hour) } }
                val now = doing.firstOrNull()
                MoodTable(
                    sky, busy = now != null,
                    caption = if (now != null) "열심히 일하는 중" else when (sky) { Sky.MORNING -> "좋은 아침"; Sky.DAY -> "느긋한 오후"; Sky.EVENING -> "노을 지는 저녁"; Sky.NIGHT -> "조용한 밤" },
                    statusTitle = if (now != null) "하는 중" else if (review.isNotEmpty()) "확인 대기" else "쉬는 중",
                    status = now?.line ?: if (review.isNotEmpty()) "저장할지 봐 주세요 (${review.size}개)" else "위에서 카드를 골라 주세요",
                    progress = now?.progress,
                    onStatus = (now?.job ?: Job.RECEIVE.takeIf { review.isNotEmpty() })?.let { j -> fun() { onJob(j) } },
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            val deal = remember { Animatable(0f) }
            LaunchedEffect(job) { deal.snapTo(0f); deal.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 420f)) }
            Box(Modifier.weight(1f).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 14.dp)) {
                Box(Modifier.matchParentSize().padding(6.dp).rotate(-1.6f).cardPlate(job.color, 18.dp, 4.dp))
                GamePanel(
                    job.title, job.hint, job.icon, job.color, onClose = { onJob(null) },
                    modifier = Modifier.fillMaxSize().graphicsLayer { val t = 1f - deal.value; translationY = t * 70.dp.toPx(); rotationZ = t * 3f; alpha = (deal.value * 2).coerceIn(0f, 1f) },
                ) {
                    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                    when {
                        job.translating -> TranslateScreen(archiveVm, job, onPart = onJob, onRead = onRead, request = request, onRequestTaken = onRequestTaken)
                        job == Job.RECEIVE -> ReceivePanel(vm, onOpenReview, onOpenSite)
                        job == Job.UPLOAD -> Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("파일을 고르고 제목을 붙이면 확인 화면으로 가요. 거기서 저장할 곳을 골라요. ZIP 을 고르면 안에 든 그림을 꺼내 한 권으로 묶어요.", style = MaterialTheme.typography.bodyMedium)
                            UploadBox(vm, onOpenReview = onOpenReview, toast = toast)
                        }
                        else -> WatermarkPanel(archiveVm)
                    }
                }
            }
        }
    }
}

/** 워터마크 지우기: 책을 고르면 찾기 → 고르기 → 지우기 창이 뜸 */
@Composable
private fun WatermarkPanel(archiveVm: ArchiveViewModel) {
    val books by archiveVm.translatable.collectAsStateWithLifecycle()
    val state by WatermarkRemover.state.collectAsState()
    var find by rememberSaveable { mutableStateOf("") }
    var working by remember { mutableStateOf<ArchivePost?>(null) }
    val shown = books.filter { it.imageCount >= 6 && (find.isBlank() || it.title.contains(find.trim(), ignoreCase = true)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state?.let { s ->
            item(key = "now") {
                Card(
                    Modifier.fillMaxWidth().clickable(enabled = books.any { it.id == s.archiveId }) { working = books.firstOrNull { it.id == s.archiveId } },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (s.busy) s.message + if (s.total > 0) " (${s.done}/${s.total}쪽)" else "" else if (s.step == WatermarkRemover.Step.CHOOSE) "찾은 표시를 골라 주세요 (눌러서 보기)" else s.message,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (s.busy) CardProgress(part(s.done, s.total), Modifier.fillMaxWidth())
                    }
                }
            }
        }
        item(key = "find") { OutlinedTextField(find, { find = it }, label = { Text("책 제목으로 찾기") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        if (shown.isEmpty()) item(key = "none") {
            Text(if (books.isEmpty()) "텔레그램·메가에 올린 책이 있어야 해요. (폰에만 저장한 책은 아직 안 돼요)" else "맞는 책이 없어요. 6쪽보다 적은 책은 되풀이되는 표시를 찾을 수 없어요.", modifier = Modifier.padding(vertical = 20.dp))
        }
        items(shown, key = { it.id }) { b -> BookRow(b) { working = b } }
    }
    working?.let { p -> WatermarkDialog(p) { working = null } }
}

/** 표지 + 제목 한 줄 */
@Composable
private fun BookRow(b: ArchivePost, onClick: () -> Unit) {
    val app = ArcaApp.from(LocalContext.current)
    Row(
        Modifier.fillMaxWidth().cardPlate(MaterialTheme.colorScheme.surfaceVariant, 12.dp, 2.dp, 2.dp).clickable(onClick = onClick).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val cover by produceState<File?>(null, b.id) {
            value = withContext(Dispatchers.IO) { app.database.archiveDao().images(b.id).minByOrNull { it.idx }?.thumbPath?.let(::File)?.takeIf { it.isFile } }
        }
        coil.compose.AsyncImage(cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.width(46.dp).height(64.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${b.imageCount}쪽", style = MaterialTheme.typography.bodySmall)
        }
    }
}
