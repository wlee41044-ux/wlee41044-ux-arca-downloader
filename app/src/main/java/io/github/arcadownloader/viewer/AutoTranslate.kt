package io.github.arcadownloader.viewer

import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.AutoTypeset
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.core.MachineTranslate
import io.github.arcadownloader.core.TitleText
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.AutoTrConfig
import io.github.arcadownloader.download.Notifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * 자동 역식: 책을 고르면 폰에서 말풍선 찾기 → 글자 읽기 → 번역기(대사 글자만 보냄) → 지우고 식자 → 번역본으로 적용.
 * 대사는 translations/a<글>/<쪽ID>.auto 에 남겨, 고쳐서 그 쪽만 다시 식자할 수 있음.
 */
object AutoTranslate {
    data class State(
        val title: String, val done: Int = 0, val total: Int = 0, val message: String = "준비 중…",
        val notes: List<String> = emptyList(), val finished: Boolean = false,
        /** 한 쪽만 해 본 결과: 책 ID 와 쪽 ID ([결과 보기]) */
        val result: Pair<Long, Long>? = null,
    )

    val state = MutableStateFlow<State?>(null)
    internal const val WORK = "auto-typeset"
    /** 한 번에 모아 번역하는 쪽 수 (요청 횟수 한도를 아끼고 말투가 이어지게) */
    private const val CHUNK = 8

    /** 제목만 번역 (사이트 이름도 뗌) */
    fun startTitles(context: Context, ids: List<Long>) {
        if (ids.isEmpty()) return
        if (state.value?.finished != false) state.value = State("제목 ${ids.size}개 번역")
        val req = OneTimeWorkRequestBuilder<AutoTranslateWorker>()
            .setInputData(workDataOf("ids" to ids.toLongArray(), "titles" to true))
            .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    /**
     * 책 제목 번역: 퍼온 사이트 이름을 떼고 가운데 부분만 번역 ([서클]·by 작가는 그대로). 바꿨으면 새 제목.
     * 원래 제목은 original-title.txt, 번역한 제목은 translated-title.txt ([번역 지우기] 때 되돌리기용)
     */
    internal suspend fun translateTitle(app: ArcaApp, post: ArchivePost, book: MachineTranslate.Source?, translators: AutoTranslators): String? {
        val now = app.database.archiveDao().get(post.id)?.title ?: return null
        val cleaned = TitleText.clean(now, post.postUrl)
        val p = TitleText.split(cleaned)
        val lang = TitleText.language(p.body, book)
        val next = if (lang == null) cleaned else {
            translators.from = lang
            val ko = translators.translate(listOf(p.body), emptyList(), "").first.first()
            if (ko.isBlank()) cleaned else p.before + ko + p.after
        }
        if (next == now) return null
        val dir = Translations.dir(app, post.id).apply { mkdirs() }
        if (lang != null) {
            File(dir, "original-title.txt").let { if (!it.exists()) it.writeText(cleaned) }
            File(dir, "translated-title.txt").writeText(next)
        }
        app.database.archiveDao().setTitle(post.id, next)
        return next
    }

    /** [from] = 원문 언어 (null = 책마다 자동 감지). [onlyPage] = 그 순서(1부터)의 쪽만 새로 해 봄 (0 = 책 전체). [redo] = 읽어 둔 대사를 새로 번역해 다시 식자, [reread] 면 글자도 다시 읽음 */
    fun start(context: Context, ids: List<Long>, from: MachineTranslate.Source?, onlyPage: Int = 0, redo: Boolean = false, reread: Boolean = false) {
        if (ids.isEmpty()) return
        if (state.value?.finished != false) state.value = State("${ids.size}권")
        val req = OneTimeWorkRequestBuilder<AutoTranslateWorker>()
            .setInputData(workDataOf("ids" to ids.toLongArray(), "from" to from?.name, "page" to onlyPage, "redo" to redo, "reread" to reread))
            .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        state.value = null
    }

    // ---- 대사 글자만 AI 채팅 앱으로 번역 ----

    /** 책 전체 대사(쪽·말풍선 차례). 번호는 이 목록의 순서 + 1 */
    suspend fun chatLines(app: ArcaApp, archiveId: Long): List<Triple<ArchiveImage, Int, AutoLine>> = withContext(Dispatchers.IO) {
        val has = pagesWithLines(app, archiveId)
        app.database.archiveDao().images(archiveId).filter { it.id in has }.sortedBy { it.idx }.flatMap { img ->
            lines(app, archiveId, img.id).orEmpty().withIndex().filter { it.value.source != UNREAD }.map { Triple(img, it.index, it.value) }
        }
    }

    /** 돌려받은 번역([answers]: 번호 → 번역)을 대사 기록에 넣고 바뀐 쪽만 다시 식자. 바뀐 쪽 수 */
    suspend fun applyChat(app: ArcaApp, archiveId: Long, all: List<Triple<ArchiveImage, Int, AutoLine>>, answers: Map<Int, String>): Int = withContext(Dispatchers.IO) {
        val byPage = all.withIndex().mapNotNull { (i, t) -> answers[i + 1]?.let { t to it } }.groupBy { it.first.first.id }
        for ((imageId, changes) in byPage) {
            val now = lines(app, archiveId, imageId)?.toMutableList() ?: continue
            // 그 사이 글자를 다시 읽어 대사가 달라졌으면 그 대사는 건너뜀
            for ((t, ko) in changes) if (now.getOrNull(t.second)?.source == t.third.source) now[t.second] = now[t.second].copy(ko = ko)
            saveLines(app, archiveId, imageId, now)
        }
        if (byPage.isNotEmpty()) {
            val req = OneTimeWorkRequestBuilder<AutoTranslateWorker>()
                .setInputData(workDataOf("ids" to longArrayOf(archiveId), "only" to byPage.keys.toLongArray()))
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .build()
            if (state.value?.finished != false) state.value = State("받은 번역 넣기")
            WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
        byPage.size
    }

    // ---- 책마다 적어 두는 인물·말투 메모 (번역을 지워도 남음): filesDir/auto-notes/<책ID>.txt ----

    private fun memoFile(context: Context, archiveId: Long) = File(context.filesDir, "auto-notes/$archiveId.txt")
    fun memo(context: Context, archiveId: Long): String = memoFile(context, archiveId).takeIf { it.isFile }?.readText().orEmpty()
    fun setMemo(context: Context, archiveId: Long, text: String) {
        val f = memoFile(context, archiveId)
        if (text.isBlank()) f.delete() else { f.parentFile?.mkdirs(); f.writeText(text.trim()) }
    }

    // ---- 대사 기록 ----

    private fun lineFile(context: Context, archiveId: Long, imageId: Long) = File(Translations.dir(context, archiveId), "$imageId.auto")

    fun pagesWithLines(context: Context, archiveId: Long): Set<Long> =
        Translations.dir(context, archiveId).list()?.filter { it.endsWith(".auto") }?.mapNotNull { it.removeSuffix(".auto").toLongOrNull() }
            ?.filter { lines(context, archiveId, it)?.isNotEmpty() == true }?.toSet().orEmpty()

    fun lines(context: Context, archiveId: Long, imageId: Long): List<AutoLine>? = runCatching {
        val a = JSONArray(lineFile(context, archiveId, imageId).readText())
        fun box(o: JSONArray) = AutoTypeset.Box(o.getDouble(0).toFloat(), o.getDouble(1).toFloat(), o.getDouble(2).toFloat(), o.getDouble(3).toFloat())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            AutoLine(AutoTypeset.Item(box(o.getJSONArray("text")).copy(cls = o.optInt("cls", AutoTypeset.TEXT_IN_BUBBLE)), o.optJSONArray("bubble")?.let(::box), o.optBoolean("shared")), o.getString("src"), o.getString("ko"), o.optBoolean("drawn", true), o.optBoolean("force"))
        }
    }.getOrNull()

    private fun saveLines(context: Context, archiveId: Long, imageId: Long, lines: List<AutoLine>) {
        fun arr(b: AutoTypeset.Box) = JSONArray(listOf(b.l.toDouble(), b.t.toDouble(), b.r.toDouble(), b.b.toDouble()))
        val a = JSONArray()
        for (l in lines) a.put(JSONObject().put("text", arr(l.item.text)).apply { l.item.bubble?.let { put("bubble", arr(it)) } }.put("shared", l.item.shared).put("src", l.source).put("ko", l.ko)
            .put("cls", l.item.text.cls).put("drawn", l.drawn).put("force", l.force))
        lineFile(context, archiveId, imageId).apply { parentFile?.mkdirs() }.writeText(a.toString())
    }

    // ---- 한 권 ----

    /** 쪽의 원본 (이미 번역본으로 바꾼 쪽이면 원래 파일을 다시 받음) */
    private suspend fun original(app: ArcaApp, post: ArchivePost, img: ArchiveImage, fetch: PageFetch, work: File): File {
        val orig = Translations.originals(app, post.id)[img.id]
        // id 를 비워 받는 중에 보관함 기록(번역본)이 원본으로 바뀌지 않게 함
        if (orig != null) return fetch.get(img.copy(id = -1, driveFileId = orig.first, size = orig.second), work)
        // 전에 역식한 적이 있는 쪽은 임시 저장소에 번역본이 남아 있을 수 있어 원본을 새로 받음 (번역본 위에 또 쓰지 않게)
        if (lineFile(app, post.id, img.id).exists()) return fetch.get(img, work)
        return File(ViewCache.dir(app, post.id), img.fileName).takeIf { it.isFile && it.length() > 0 } ?: fetch.get(img, work)
    }

    /** 식자해서 번역본으로 저장 (넣은 대사가 없으면 저장 안 함). 어느 대사를 넣었는지 표시해 돌려줌 */
    private fun typeset(app: ArcaApp, archiveId: Long, imageId: Long, src: File, lines: List<AutoLine>, cfg: AutoTrConfig): List<AutoLine> {
        val page = AutoTypesetter.load(src)
        try {
            val result = AutoTypesetter.render(app, page, lines, cfg.artText, cfg.roundFont)
            if (result.none { it.drawn }) return result
            val out = File(Translations.dir(app, archiveId).apply { mkdirs() }, "$imageId.jpg")
            val part = File(out.path + ".part")
            part.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            if (!part.renameTo(out)) { part.delete(); throw IOException("저장 실패") }
            runCatching { Translations.makeThumb(app, archiveId, imageId) }
            return result
        } finally { page.recycle() }
    }

    /** 대사 자리는 찾았는데 글자를 못 읽은 것 */
    const val UNREAD = "(글자를 못 읽었어요 — 번역을 직접 적을 수 있어요)"
    private fun needs(l: AutoLine) = l.ko.isBlank() && l.source != UNREAD

    private class Page(val img: ArchiveImage, val file: File, val lines: List<AutoLine>, /** 이 쪽 원문 언어 */ val from: MachineTranslate.Source?)

    internal suspend fun book(
        app: ArcaApp, post: ArchivePost, from: MachineTranslate.Source?, models: AutoModels, translators: AutoTranslators, cfg: AutoTrConfig,
        onlyPage: Int, redo: Boolean, reread: Boolean, /** 이 쪽들만, 적힌 번역 그대로 다시 식자 */ only: Set<Long>, note: (String) -> Unit, report: suspend (Int, Int, String) -> Unit,
    ): Long? {
        if (!ArchiveStorage.isDrive(post.storage) && post.storage != ArchiveStorage.CLOUD) throw IOException("폰에만 저장한 책은 아직 안 돼요")
        val pages = app.database.archiveDao().images(post.id).filter { !FileNames.isVideo(it.fileName) }.sortedBy { it.idx }
            .let { all -> if (only.isNotEmpty()) all.filter { it.id in only } else if (onlyPage > 0) listOfNotNull(all.getOrNull(onlyPage - 1)) else all }
        if (pages.isEmpty()) throw IOException("그 쪽이 없어요")
        var drawn: Long? = null
        val work = File(app.cacheDir, "auto-typeset").apply { deleteRecursively(); mkdirs() }
        val fetch = PageFetch(app, post)
        val reader = AutoReader(models, from, AutoTess(app))
        var told = from != null
        val previous = mutableListOf<Pair<String, String>>()
        var done = 0
        var failed = 0
        var silent = 0
        try {
            // 한 쪽만 해 볼 때는 이미 한 쪽이어도 처음부터 다시 (번역기를 바꿔 비교할 수 있게)
            val finished = if (onlyPage > 0 || only.isNotEmpty()) emptySet() else
                (Translations.localIds(app, post.id) + Translations.originals(app, post.id).keys).toSet() - (if (redo) pagesWithLines(app, post.id) else emptySet())
            for (chunk in pages.chunked(CHUNK)) {
                val ready = mutableListOf<Page>()
                for (img in chunk) {
                    coroutineContext.ensureActive()
                    val known = if (onlyPage > 0 || (reread && img.id !in finished)) null else lines(app, post.id, img.id)?.let { l -> if (redo && img.id !in finished) l.map { if (it.source == UNREAD) it else it.copy(ko = "") } else l }
                    // 이미 번역본이 있거나 대사가 없는 쪽은 건너뜀
                    if (img.id in finished || known?.isEmpty() == true) { known?.forEach { previous += it.source to it.ko }; done++; continue }
                    try {
                        report(done, pages.size, "${img.idx}쪽 받는 중")
                        val file = original(app, post, img, fetch, work)
                        report(done, pages.size, "${img.idx}쪽 글자 읽는 중")
                        // 전에 읽고 번역까지 한 쪽이면 다시 번역하지 않음 (글자 수 아끼기)
                        val before = reader.source
                        ready += if (known != null) Page(img, file, known, MachineTranslate.detect(known.map { it.source }))
                            else analyze(file, models, reader).let { Page(img, file, it, reader.source) }
                        // 책 안에서 언어가 바뀌면(표지만 일본어 등) 알림
                        if (told && from == null && before != null && reader.source != null && reader.source != before) note("${img.idx}쪽부터 ${reader.source!!.label}로 감지했어요")
                        if (!told) reader.source?.let {
                            told = true
                            note("${it.label}로 감지했어요")
                            reader.tessError?.let { e -> note("러시아어·태국어 글자 읽기 파일을 못 받아 그 두 언어는 알아보지 못했어요 ($e)") }
                            if (reader.doubtfulEnglish) note("읽은 글자가 깨져 보여요. 영어가 아니면 멈추고 원문 언어(러시아어 등)를 직접 골라 [다시 읽기]로 해 주세요")
                        }
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        Log.w(WORK, "읽기 실패 ${img.idx}", e)
                        failed++; note("${img.idx}쪽 실패: ${e.message?.take(80) ?: e.javaClass.simpleName}")
                    }
                }
                translators.memo = memo(app, post.id)
                // 언어가 같은 쪽끼리 묶어 번역 (읽어 둔 대사만 다시 번역할 때는 그 대사로 언어를 알아봄)
                val fallback = reader.source ?: MachineTranslate.detect(ready.flatMap { p -> p.lines.map { it.source } }) ?: MachineTranslate.Source.JA
                val translated = HashMap<Page, List<String>>()
                for ((lang, group) in ready.groupBy { from ?: it.from ?: fallback }) {
                    translators.from = lang
                    val todo = group.flatMap { p -> p.lines.filter(::needs).map { it.source } }
                    if (todo.isEmpty()) continue
                    report(done, pages.size, "대사 ${todo.size}개 번역 중")
                    val ko = translators.translate(todo, previous, post.title).let { (r, engine) -> if (onlyPage > 0) note("$engine 로 대사 ${todo.size}개 번역"); r }
                    var k = 0
                    for (p in group) translated[p] = p.lines.filter(::needs).map { ko[k++] }
                }
                for (p in ready) {
                    coroutineContext.ensureActive()
                    val mine = translated[p].orEmpty()
                    var k = 0
                    val lines = p.lines.map { if (needs(it)) it.copy(ko = mine[k++]) else it }
                    previous += lines.filter { it.source != UNREAD }.map { it.source to it.ko }
                    saveLines(app, post.id, p.img.id, lines)
                    try {
                        report(done, pages.size, "${p.img.idx}쪽 식자 중")
                        val result = if (lines.isEmpty()) lines else typeset(app, post.id, p.img.id, p.file, lines, cfg)
                        saveLines(app, post.id, p.img.id, result)
                        if (result.none { it.drawn }) silent++
                        if (onlyPage > 0 && result.isNotEmpty()) {
                            drawn = p.img.id
                            val unread = result.count { it.source == UNREAD && !it.drawn }
                            val left = result.count { !it.drawn } - unread
                            if (unread > 0) note("자리는 찾았지만 못 읽은 대사 ${unread}개 — [결과 보기]에서 직접 적을 수 있어요")
                            note("찾은 글자 ${result.size}개 중 ${result.count { it.drawn }}개를 넣었어요" + if (left > 0) " · 그림 위 글자 ${left}개는 원본 그대로([결과 보기]에서 넣을 수 있어요)" else "")
                        }
                        done++
                        Translations.version.value++
                    } catch (e: Exception) {
                        Log.w(WORK, "식자 실패 ${p.img.idx}", e)
                        failed++; note("${p.img.idx}쪽 식자 실패: ${e.message?.take(80) ?: e.javaClass.simpleName}")
                    }
                    if (p.file.parentFile == work && post.storage != ArchiveStorage.DRIVE_ZIP) p.file.delete()
                }
            }
            if (onlyPage == 0 && only.isEmpty() && done > 0) try {
                translateTitle(app, post, reader.source, translators)?.let { note("제목: ${it.take(40)}") }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(WORK, "제목 실패", e); note("제목은 번역하지 못했어요: ${e.message?.take(60)}") }
            note("「${post.title.take(24)}」 끝" + (if (silent > 0) " · 바꿀 대사가 없는 쪽 $silent" else "") + if (failed > 0) " · 실패 ${failed}쪽(다시 하면 그 쪽만 해요)" else "")
        } finally {
            reader.close()
            work.deleteRecursively()
            // 텔레그램이 연결돼 있으면 번역본을 올려 원본 대신 쓰게
            if (done > 0 && onlyPage == 0) TranslationUpload.start(app, listOf(post.id))
        }
        return drawn
    }

    private suspend fun analyze(file: File, models: AutoModels, reader: AutoReader): List<AutoLine> = withContext(Dispatchers.Default) {
        val page = AutoTypesetter.load(file)
        try {
            val items = AutoTypeset.items(models.detect(page))
            val from = reader.languageOf(page, items)
            // 일본 만화는 오른쪽부터. 중국어는 세로쓰기가 많으면 오른쪽부터, 가로면 왼쪽부터
            val rtl = page.height < page.width * 3 && when (from) {
                MachineTranslate.Source.JA -> true
                MachineTranslate.Source.ZH -> items.count { it.text.h > it.text.w * 1.2f } * 2 > items.size
                MachineTranslate.Source.EN, MachineTranslate.Source.RU, MachineTranslate.Source.TH -> false
            }
            val read = AutoTypeset.order(items, rtl).mapNotNull { item ->
                coroutineContext.ensureActive()
                val t = reader.read(page, item.text, from)
                val line = AutoLine(item, t)
                // 대사인데 못 읽은 곳은 남겨 두고 사용자가 직접 적을 수 있게 (「……」「！？」 는 그냥 원본 그대로)
                if (AutoTypeset.worthTranslating(t)) line else if (t.isBlank() && line.dialogue) line.copy(source = UNREAD) else null
            }
            // 한 말풍선에 나란히 나뉜 대사는 이어 붙여 하나로
            val out = mutableListOf<AutoLine>()
            for (l in read) {
                val k = out.indexOfLast { it.source != UNREAD && l.source != UNREAD && AutoTypeset.together(it.item, l.item) }
                if (k < 0) { out += l; continue }
                val a = out[k]
                val rest = read.count { it.item.bubble === l.item.bubble } > 2
                out[k] = a.copy(item = a.item.copy(text = AutoTypeset.union(a.item.text, l.item.text), shared = rest), source = if (with(MachineTranslate) { from.spaced }) "${a.source} ${l.source}" else a.source + l.source)
            }
            out
        } finally { page.recycle() }
    }

    /** 고친 대사로 그 쪽만 다시 식자 */
    suspend fun retypeset(app: ArcaApp, archiveId: Long, imageId: Long, lines: List<AutoLine>) = withContext(Dispatchers.IO) {
        val dao = app.database.archiveDao()
        val post = dao.get(archiveId) ?: throw IOException("책이 없어요")
        val img = dao.images(archiveId).firstOrNull { it.id == imageId } ?: throw IOException("쪽이 없어요")
        val work = File(app.cacheDir, "auto-edit").apply { deleteRecursively(); mkdirs() }
        try {
            val src = original(app, post, img, PageFetch(app, post), work)
            val result = typeset(app, archiveId, imageId, src, lines, app.settings.autoTr.first())
            if (result.none { it.drawn }) throw IOException("넣을 대사가 없어요")
            saveLines(app, archiveId, imageId, result)
            Translations.version.value++
            TranslationUpload.start(app, listOf(archiveId))
        } finally { work.deleteRecursively() }
    }
}

/** 화면을 나가거나 앱을 닫아도 계속되게 (여러 권은 차례로) */
class AutoTranslateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as ArcaApp
    private var notifiedAt = 0L

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("자동 역식 준비 중", 0, 0, null)

    private fun foreground(title: String, done: Int, total: Int, text: String?): ForegroundInfo {
        val n = Notifications.saveProgress(applicationContext, title, done, total, text)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTIFICATION, n)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ids = inputData.getLongArray("ids")?.toList().orEmpty()
        val from = MachineTranslate.Source.entries.firstOrNull { it.name == inputData.getString("from") }
        val onlyPage = inputData.getInt("page", 0)
        var st = AutoTranslate.State("자동 역식")
        fun set(s: AutoTranslate.State) { st = s; AutoTranslate.state.value = s }
        val note = { s: String -> set(st.copy(notes = (st.notes + s).distinct().takeLast(12))) }
        set(st)
        runCatching { setForeground(getForegroundInfo()) }
        val cfg = app.settings.autoTr.first()
        if (inputData.getBoolean("titles", false)) {
            try {
                AutoTranslators(app.http, cfg, note).use { translators ->
                    var changed = 0
                    for ((i, id) in ids.withIndex()) {
                        val post = app.database.archiveDao().get(id) ?: continue
                        set(st.copy(title = "제목 번역", done = i, total = 0, message = "${i + 1}/${ids.size} ${post.title.take(30)}"))
                        AutoTranslate.translateTitle(app, post, null, translators)?.let { changed++; note(it.take(40)) }
                    }
                    set(st.copy(message = "제목 ${changed}개를 바꿨어요" + if (changed < ids.size) " (나머지는 이미 한글이거나 로마자 제목)" else "", finished = true))
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                set(st.copy(message = "멈췄어요: ${e.message ?: e.javaClass.simpleName}", finished = true))
            }
            return@withContext Result.success()
        }
        try {
            AutoModels.open(app) { set(st.copy(message = it)) }.use { models ->
                AutoTranslators(app.http, cfg, note).use { translators ->
                    for ((i, id) in ids.withIndex()) {
                        val post = app.database.archiveDao().get(id) ?: continue
                        val title = (if (ids.size > 1) "[${i + 1}/${ids.size}] " else "") + post.title + if (onlyPage > 0) " · ${onlyPage}쪽만" else ""
                        set(st.copy(title = title, done = 0, total = 0))
                        try {
                            val drawn = AutoTranslate.book(app, post, from, models, translators, cfg, onlyPage, inputData.getBoolean("redo", false), inputData.getBoolean("reread", false), inputData.getLongArray("only")?.toSet().orEmpty(), note) { done, total, message ->
                                set(st.copy(done = done, total = total, message = message))
                                val now = System.currentTimeMillis()
                                if (now - notifiedAt > 1500) { notifiedAt = now; runCatching { setForeground(foreground("자동 역식 $done/$total", done, total, message)) } }
                            }
                            if (onlyPage > 0 && drawn != null) set(st.copy(result = id to drawn))
                        } catch (e: CancellationException) { throw e } catch (e: AutoKeyError) { throw e } catch (e: Exception) {
                            Log.w(AutoTranslate.WORK, "책 실패 $id", e)
                            note("「${post.title.take(24)}」 멈춤: ${e.message?.take(100) ?: e.javaClass.simpleName}")
                        }
                    }
                }
            }
            set(st.copy(message = "다 했어요", finished = true))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Log.w(AutoTranslate.WORK, "멈춤", e)
            set(st.copy(message = "멈췄어요: ${e.message ?: e.javaClass.simpleName}", finished = true))
        }
        // 실패해도 뒤에 줄 선 책은 이어서 하게 success 로 끝냄 (이유는 화면에 남음)
        Result.success()
    }

    private companion object { const val NOTIFICATION = 40001 }
}
