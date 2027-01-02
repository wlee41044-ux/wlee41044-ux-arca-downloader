package io.github.arcadownloader.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.R
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.viewer.AiZipExchange
import io.github.arcadownloader.viewer.AutoTranslate
import io.github.arcadownloader.viewer.LangScan
import io.github.arcadownloader.viewer.Translations
import io.github.arcadownloader.viewer.ViewCache
import io.github.arcadownloader.viewer.WatermarkRemover
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 작업실 위쪽에서 고르는 작업들 (놓인 차례대로). [note] = 이름 아래 짧은 설명 */
enum class Job(val title: String, val note: String) {
    RECEIVE("링크 받기", "주소만 붙여넣으면 저장"),
    UPLOAD("파일 올리기", "폰 사진·ZIP 넣기"),
    AUTO("자동 역식", "말풍선 글자를 한국어로"),
    AI("AI 번역", "AI 앱에 맡기기"),
    DONE("번역본", "읽기·고치기·되돌리기"),
    SCAN("외국어 찾기", "번역 안 된 책 골라내기"),
    MARK("워터마크", "찍힌 주소·로고 지우기"),
    ;
    /** 칸에 찍힌 그림 */
    internal val art = "press_" + name.lowercase()
    /** 펼친 칸의 빈 곳에 놓는 효과음 */
    internal val sound get() = when (this) { RECEIVE -> "ssok"; AUTO -> "chak"; DONE -> "jjan"; else -> null }
    /** 번역 화면을 같이 쓰는 작업 */
    val translating get() = this == AUTO || this == AI || this == DONE || this == SCAN
}

/** 지금 하고 있는 일: 얼마나 됐는지(0~1, 모르면 음수) + 이름과 한 줄. [book] = 보관함에 있는 책이면 그 번호 */
private data class Doing(val job: Job, val progress: Float, val title: String, val line: String, val book: Long? = null)

private fun part(done: Int, total: Int) = if (total > 0) done.toFloat() / total else -1f

/**
 * 작업실: 위에서 할 일을 고르면 그 칸이 커지며 작업 화면이 됨.
 * 아래는 지금 작업하는(없으면 최근) 책 그림과 지금 하는 일 카드, 최근 책들.
 */
@Composable
internal fun WorkshopScreen(
    vm: MainViewModel, archiveVm: ArchiveViewModel, tray: TrayState, job: Job?, /** 상태 막대 높이 */ top: Dp, onJob: (Job?) -> Unit,
    onOpenReview: (Long) -> Unit, onOpenSite: (String) -> Unit, onRead: (Long) -> Unit, onOpenBook: (Long) -> Unit, onShelf: () -> Unit,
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
            add(Doing(Job.RECEIVE, part(n, of), "받는 중", (if (of > 0) "$n / ${of}장" else "준비하고 있어요") + p.title?.let { " · $it" }.orEmpty()))
        }
        importing?.let { add(Doing(Job.UPLOAD, part(it.first, it.second), "가져오는 중", "${it.first} / ${it.second}개")) }
        auto?.takeIf { !it.finished }?.let { add(Doing(Job.AUTO, part(it.done, it.total), "자동 역식 중", if (it.total > 0) "${it.done} / ${it.total}쪽" else "준비하고 있어요", it.archiveId)) }
        export?.takeIf { !it.finished }?.let { add(Doing(Job.AI, part(it.done, it.total), "보낼 파일 만드는 중", (if (it.total > 0) "${it.done} / ${it.total}쪽" else "준비하고 있어요") + " · ${it.title}")) }
        mark?.takeIf { it.busy }?.let { add(Doing(Job.MARK, part(it.done, it.total), "워터마크 작업 중", if (it.total > 0) "${it.done} / ${it.total}쪽" else "준비하고 있어요", it.archiveId)) }
        scan?.takeIf { !it.finished }?.let { add(Doing(Job.SCAN, part(it.done, it.total), "외국어 찾는 중", "${it.done} / ${it.total}권")) }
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
        JobCard(j.name, j.title, j.note, j.art, waiting, doing.firstOrNull { it.job == j }?.progress, j.sound)
    }
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    /** 닫히며 작아지는 동안에도 내용을 그대로 둠 */
    var shown by remember { mutableStateOf(job) }
    LaunchedEffect(job) { if (job != null) shown = job }
    val grow = remember { Animatable(if (job != null) 1f else 0f) }
    /** 끝난 역식을 읽으러 갔으면 [역식이 끝났어요] 를 그만 보임 */
    var seen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(auto?.finished) { if (auto?.finished == false) seen = false }
    BackHandler(enabled = job != null) { onJob(null) }

    val scroll = rememberScrollState(); val space = LocalDensity.current
    /** 파란 판의 아래 끝 (올린 만큼 뺀 값, px) */
    var sheet by remember { mutableIntStateOf(0) }
    val rim = with(space) { 48.dp.toPx() }; val edge = { sheet - rim - scroll.value }
    val blue by remember(top) { derivedStateOf { sheet == 0 || edge() > with(space) { top.toPx() } / 2 } }
    StatusIcons(white = if (job != null) !Cover(job.art).bright else blue || isSystemInDarkTheme())

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 작은 폰에서도 지금 하는 일 상자까지 한눈에 들어오게
        val wide = minOf(maxWidth, 620.dp) - 36.dp; val cell = ((maxWidth - 18.dp) / 3.45f - 8.dp).coerceIn(84.dp, 124.dp)
        val high = minOf(wide * 0.605f, maxHeight - top - cell - 282.dp).coerceIn(150.dp, 300.dp)
        Column(Modifier.fillMaxSize().then(if (job != null) Modifier.clearAndSetSemantics { } else Modifier).imePadding().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
            JobSheet(cards, tray, { onJob(Job.valueOf(it)) }, Modifier.onSizeChanged { sheet = it.height }, top) {
                Text("무엇을 할까요?", style = printedTitle(), modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 14.dp, bottom = 12.dp).semantics { heading() })
                Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    UpdateBanner(vm)
                    PermissionCard()
                    PasteBox(onAdd = { vm.addFromText(it, toast, onSite = onOpenSite) })
                }
            }
            val books by archiveVm.recent.collectAsStateWithLifecycle()
            val now = doing.firstOrNull()
            val finished = auto?.takeIf { it.finished && !seen }
            books?.let { list ->
                // 지금 작업하는 책 → 방금 역식이 끝난 책 → 최근 책
                val app = ArcaApp.from(context)
                val id = now?.book ?: finished?.archiveId?.takeIf { now == null } ?: list.firstOrNull()?.id
                val version by Translations.version.collectAsState()
                val translating = now?.job == Job.AUTO && now.book != null
                val w = with(space) { wide.roundToPx() }; val h = with(space) { high.roundToPx() }; val dot = with(space) { 3.1.dp.toPx() }
                val asked = StageAsk(id, version, translating, w, h)
                // 작업 화면이 위를 덮고 있으면 안 보이니 찍지 않고 기다림
                val book by produceState(StageAsk.kept?.takeIf { it.first == asked }?.second, asked, job == null) {
                    if (job == null && StageAsk.kept?.first != asked) StageAsk.kept = asked to withContext(Dispatchers.Default) { runCatching { stageOf(app, asked, dot) }.getOrDefault(null to null) }
                    if (job == null) value = StageAsk.kept?.second
                }
                val post = book?.first
                val good = finished != null && finished.archiveId != null && finished.message == "다 했어요" && finished.notes.none { n -> listOf("실패", "멈춤", "못 받아", "쪽이 없어요").any { it in n } }
                Box(Modifier.width(wide)) {
                    Stage(
                        book?.second, post?.title ?: "여기에 책이 보여요", now?.takeIf { it.book != null }?.progress, now == null && good && post?.id == finished?.archiveId,
                        Modifier.padding(bottom = 22.dp).height(high), onClick = post?.let { p -> fun() { onOpenBook(p.id) } },
                    )
                    val spot = Modifier.align(Alignment.BottomStart).offset(x = (-7).dp)
                    when {
                        now != null -> NowCard(now.job.art, now.title, now.line, spot, now.progress) { onJob(now.job) }
                        finished != null && good -> NowCard(Job.AUTO.art, "역식이 끝났어요", "눌러서 읽기", spot) { seen = true; finished.archiveId?.let(onRead) }
                        finished != null -> NowCard(Job.AUTO.art, if (finished.archiveId == null) finished.title else "자동 역식 결과", finished.message, spot) { onJob(Job.AUTO) }
                        review.isNotEmpty() -> NowCard(Job.RECEIVE.art, "확인 대기 ${review.size}개", "저장할 곳을 골라 주세요", spot) { onJob(Job.RECEIVE) }
                        active.isNotEmpty() -> NowCard(Job.RECEIVE.art, "받기 대기 ${active.size}개", "차례를 기다려요", spot) { onJob(Job.RECEIVE) }
                        post != null -> NowCard(Job.DONE.art, post.title, "최근 책 · ${post.imageCount}쪽", spot) { onOpenBook(post.id) }
                        else -> NowCard(Job.RECEIVE.art, "첫 책 받기", "링크 하나면 돼요", spot) { onJob(Job.RECEIVE) }
                    }
                }
                if (list.isNotEmpty()) {
                    SectionHead("최근 책", "모두 보기", onShelf)
                    RecentRow(list.map { it.id to it.title }, onOpenBook) { BookCover(it, version) }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
        TopStrip(top, { scroll.value }, edge)
        shown?.let { j ->
            val ime = WindowInsets.ime; val typing by remember(ime, space) { derivedStateOf { ime.getBottom(space) > 0 } }
            ToolPage(grow, job != null, { tray.spots[j.name] }, Cover(j.art), j.title, j.note, top, { onJob(null) }, { shown = null }, tight = typing) {
                Box(Modifier.fillMaxSize().imePadding()) {
                    when {
                        j.translating -> TranslateScreen(archiveVm, j, onPart = onJob, onRead = onRead, request = request, onRequestTaken = onRequestTaken)
                        j == Job.RECEIVE -> ReceivePanel(vm, onOpenReview, onOpenSite)
                        j == Job.UPLOAD -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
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

/** 큰 칸에 찍어 달라고 한 것. 다른 탭에 갔다 와도 다시 찍지 않게 마지막 것을 남겨 둠 */
private data class StageAsk(val book: Long?, val version: Int, val working: Boolean, val w: Int, val h: Int) {
    companion object { var kept: Pair<StageAsk, Pair<ArchivePost?, StagePages?>>? = null }
}

/** 큰 칸에 놓을 책과 잉크로 찍은 쪽. 역식 중이면 방금 번역한 쪽, 아니면 번역한 첫 쪽, 번역본이 없으면 표지. 책이 하나도 없으면 견본 */
private suspend fun stageOf(app: ArcaApp, ask: StageAsk, dot: Float): Pair<ArchivePost?, StagePages?> {
    val dao = app.database.archiveDao()
    fun sample(res: Int, draft: Boolean) = printBitmap(BitmapFactory.decodeResource(app.resources, res, BitmapFactory.Options().apply { inScaled = false }), ask.w, ask.h, dot, draft)
    val post = ask.book?.let { dao.get(it) } ?: return null to StagePages("견본", sample(R.drawable.sample_before, true), sample(R.drawable.sample_after, false))
    val images = dao.images(post.id).sortedBy { it.idx }
    val done = images.mapNotNull { img -> Translations.thumb(post.id, img.id)?.let { img to it } }
    val pick = if (ask.working) done.maxByOrNull { it.second.lastModified() } else done.firstOrNull()
    if (pick != null) {
        val (img, small) = pick
        // 폰에 원본이 있으면 그걸로 (작은 그림보다 선이 또렷함)
        val after = printFile(Translations.rendered(app, post.id, img.id), ask.w, ask.h, dot) ?: printFile(small, ask.w, ask.h, dot)
        if (after != null) return post to StagePages("${post.id}-${img.id}", printFile(File(ViewCache.dir(app, post.id), img.fileName), ask.w, ask.h, dot, true) ?: printFile(img.thumbPath?.let(::File), ask.w, ask.h, dot, true), after)
    }
    return post to images.firstNotNullOfOrNull { printFile(it.thumbFile(), ask.w, ask.h, dot) }?.let { StagePages("${post.id}", null, it) }
}

/** 책 표지 ([version] 이 바뀌면 다시 찾음) */
@Composable
internal fun BookCover(id: Long, version: Int = 0) {
    val app = ArcaApp.from(LocalContext.current)
    val file by produceState<File?>(null, id, version) { value = withContext(Dispatchers.IO) { app.database.archiveDao().images(id).minByOrNull { it.idx }?.thumbFile() } }
    coil.compose.AsyncImage(file, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
}

/** 워터마크 지우기: 책을 고르면 찾기 → 고르기 → 지우기 창이 뜸 */
@Composable
private fun WatermarkPanel(archiveVm: ArchiveViewModel) {
    val books by archiveVm.translatable.collectAsStateWithLifecycle()
    val state by WatermarkRemover.state.collectAsState()
    var find by rememberSaveable { mutableStateOf("") }
    var working by remember { mutableStateOf<ArchivePost?>(null) }
    val shown = books.filter { it.imageCount >= 6 && (find.isBlank() || it.title.contains(find.trim(), ignoreCase = true)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        CutCover(b.id.toInt() % 50 + 60, Modifier.width(50.dp).height(68.dp)) { BookCover(b.id) }
        Column(Modifier.weight(1f)) {
            Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${b.imageCount}쪽", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(PressIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
    }
}
