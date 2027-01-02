package io.github.arcadownloader.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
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
import io.github.arcadownloader.viewer.WatermarkRemover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 작업실 위쪽에서 고르는 작업들 (놓인 차례대로) */
enum class Job(val title: String, val hint: String) {
    RECEIVE("링크 받기", "글·트윗·다른 사이트 링크를 붙여넣어 받아요"),
    UPLOAD("파일 올리기", "폰에 있는 사진·영상·ZIP 을 보관함에 넣어요"),
    AUTO("자동 역식", "글자를 읽고 번역해서 말풍선에 넣어요"),
    AI("AI 번역", "ChatGPT 같은 AI 앱에 ZIP 으로 맡겨요 (효과음까지)"),
    DONE("번역본", "번역한 책을 읽고, 고치고, 원본으로 되돌려요"),
    SCAN("외국어 찾기", "번역 안 된 책을 알아서 찾아 줘요"),
    MARK("워터마크", "쪽마다 찍힌 사이트 주소·로고를 지워요"),
    ;
    /** 이름 아래 짧은 설명 */
    internal val note: String get() = when (this) {
        RECEIVE -> "주소만 붙여넣으면 저장"; UPLOAD -> "폰 사진·ZIP 넣기"; AUTO -> "말풍선 글자를 한국어로"; AI -> "AI 앱에 ZIP으로 맡기기"
        DONE -> "읽기·고치기·되돌리기"; SCAN -> "번역 안 된 책 골라내기"; MARK -> "찍힌 주소·로고 지우기"
    }
    internal val glyph: Glyph get() = when (this) {
        RECEIVE -> Glyph.RECEIVE; UPLOAD -> Glyph.UPLOAD; AUTO -> Glyph.AUTO; AI -> Glyph.AI; DONE -> Glyph.DONE; SCAN -> Glyph.SCAN; MARK -> Glyph.MARK
    }
    internal val tone: Tone get() = when (this) {
        RECEIVE -> Tone.LILAC; UPLOAD -> Tone.SKY; AUTO -> Tone.HONEY; AI -> Tone.PINK; DONE -> Tone.MINT; SCAN -> Tone.AQUA; MARK -> Tone.CORAL
    }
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
    vm: MainViewModel, archiveVm: ArchiveViewModel, tray: TrayState, job: Job?, onJob: (Job?) -> Unit,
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
    val sample = ImageBitmap.imageResource(R.drawable.sample_before) to ImageBitmap.imageResource(R.drawable.sample_after)
    val cards = Job.entries.map { j ->
        val waiting = when (j) {
            Job.RECEIVE -> (active.size + review.size).takeIf { it > 0 }?.toString()
            Job.AUTO -> "끝".takeIf { auto?.finished == true }
            Job.AI -> "끝".takeIf { export?.finished == true }
            Job.MARK -> "!".takeIf { mark?.step == WatermarkRemover.Step.CHOOSE }
            Job.SCAN -> "끝".takeIf { scan?.finished == true }
            else -> null
        }
        JobCard(j.name, j.title, j.note, j.glyph, j.tone, waiting, doing.firstOrNull { it.job == j }?.progress, sample.takeIf { j == Job.AUTO })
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

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().then(if (job != null) Modifier.clearAndSetSemantics { } else Modifier).imePadding().verticalScroll(rememberScrollState())) {
            Text("무엇을 할까요?", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(start = 22.dp, top = 20.dp, bottom = 14.dp))
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                UpdateBanner(vm)
                PermissionCard()
                PasteBox(onAdd = { vm.addFromText(it, toast, onSite = onOpenSite) })
            }
            Spacer(Modifier.height(20.dp))
            JobTray(cards, tray, { onJob(Job.valueOf(it)) })
            val books by archiveVm.recent.collectAsStateWithLifecycle()
            val now = doing.firstOrNull()
            val finished = auto?.takeIf { it.finished && !seen }
            books?.let { list ->
                // 지금 작업하는 책 → 방금 역식이 끝난 책 → 최근 책
                val app = ArcaApp.from(context)
                val id = now?.book ?: finished?.archiveId?.takeIf { now == null } ?: list.firstOrNull()?.id
                val version by Translations.version.collectAsState()
                val translating = now?.job == Job.AUTO && now.book != null
                val book by produceState<Pair<ArchivePost?, StagePages?>?>(null, id, version, translating) { value = withContext(Dispatchers.IO) { runCatching { stageOf(app, id, translating) }.getOrDefault(null to null) } }
                val post = book?.first
                Box(Modifier.padding(horizontal = 20.dp)) {
                    Stage(
                        post?.title ?: "링크를 넣으면 여기에 책이 보여요", post?.let { "${it.imageCount}쪽" } ?: "이렇게 번역해 드려요",
                        if (post != null) book?.second else remember { StagePages("견본", sample.first, sample.second, true, Tint.plain(1)) }.takeIf { book != null },
                        now?.book != null && job == null, Modifier.padding(bottom = 24.dp), onClick = post?.let { p -> fun() { onOpenBook(p.id) } },
                    )
                    val spot = Modifier.align(Alignment.BottomStart).offset(x = (-8).dp)
                    when {
                        now != null -> NowCard(now.job.glyph, now.job.tone, now.title, now.line, spot, progress = now.progress) { onJob(now.job) }
                        finished != null -> {
                            val good = finished.archiveId != null && finished.message == "다 했어요" && finished.notes.none { n -> listOf("실패", "멈춤", "못 받아", "쪽이 없어요").any { it in n } }
                            if (good) NowCard(Glyph.AUTO, Tone.HONEY, "역식이 끝났어요", "눌러서 읽기", spot, done = true) { seen = true; finished.archiveId?.let(onRead) }
                            else NowCard(Glyph.AUTO, Tone.HONEY, if (finished.archiveId == null) finished.title else "자동 역식 결과", finished.message, spot) { onJob(Job.AUTO) }
                        }
                        review.isNotEmpty() -> NowCard(Glyph.RECEIVE, Tone.LILAC, "확인 대기 ${review.size}개", "저장할 곳을 골라 주세요", spot) { onJob(Job.RECEIVE) }
                        active.isNotEmpty() -> NowCard(Glyph.RECEIVE, Tone.LILAC, "받기 대기 ${active.size}개", "차례를 기다려요", spot) { onJob(Job.RECEIVE) }
                        post != null -> NowCard(Glyph.DONE, Tone.MINT, "최근 책", "눌러서 열기", spot) { onOpenBook(post.id) }
                        else -> NowCard(Glyph.RECEIVE, Tone.LILAC, "첫 책 받기", "링크 하나면 돼요", spot) { onJob(Job.RECEIVE) }
                    }
                }
                if (list.isNotEmpty()) {
                    SectionHead("최근 책", "모두 보기", onShelf)
                    RecentRow(list.map { it.id to it.title }, onOpenBook) { Cover(it, version) }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
        shown?.let { j ->
            ToolPage(grow, job != null, { tray.spots[j.name] }, j.tone, { shown = null }, { ToolHeader(j.glyph, j.tone, j.title, j.hint, { onJob(null) }) }) {
                Box(Modifier.fillMaxSize().imePadding()) {
                    when {
                        j.translating -> TranslateScreen(archiveVm, j, onPart = onJob, onRead = onRead, request = request, onRequestTaken = onRequestTaken)
                        j == Job.RECEIVE -> ReceivePanel(vm, onOpenReview, onOpenSite)
                        j == Job.UPLOAD -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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

/** 큰 그림에 놓을 책과 두 쪽. [working](역식 중)이면 방금 번역한 쪽, 아니면 번역한 첫 쪽, 번역본이 없으면 앞의 두 쪽 */
private suspend fun stageOf(app: ArcaApp, id: Long?, working: Boolean): Pair<ArchivePost?, StagePages?> {
    val dao = app.database.archiveDao()
    val post = id?.let { dao.get(it) } ?: return null to null
    val images = dao.images(post.id).filter { it.thumbPath != null }.sortedBy { it.idx }
    fun read(f: File?) = f?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
    val cover = images.firstNotNullOfOrNull { read(it.thumbFile()) } ?: return post to null
    val small = Bitmap.createScaledBitmap(cover, 24, 34, true)
    val px = IntArray(24 * 34).also { small.getPixels(it, 0, 24, 0, 0, 24, 34) }
    val tint = Tint.vivid(px)?.let { Tint.of(it.first, it.second) } ?: Tint.plain(post.id)
    val done = images.mapNotNull { img -> Translations.thumb(post.id, img.id)?.let { img to it } }
    val pick = if (working) done.maxByOrNull { it.second.lastModified() } else done.firstOrNull()
    val after = read(pick?.second)
    if (pick != null && after != null) {
        val before = read(pick.first.thumbPath?.let(::File))
        return post to StagePages("${post.id}-${pick.first.id}", before?.asImageBitmap(), after.asImageBitmap(), before != null, tint)
    }
    return post to StagePages("${post.id}", read(images.getOrNull(1)?.thumbFile())?.asImageBitmap(), cover.asImageBitmap(), false, tint)
}

/** 책 표지 ([version] 이 바뀌면 다시 찾음) */
@Composable
private fun Cover(id: Long, version: Int = 0) {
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
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(46.dp).height(64.dp).clip(RoundedCornerShape(10.dp))) { Cover(b.id) }
        Column(Modifier.weight(1f)) {
            Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${b.imageCount}쪽", style = MaterialTheme.typography.bodySmall)
        }
    }
}
