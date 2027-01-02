package io.github.arcadownloader

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.PixelCopy
import android.view.View
import android.view.Window
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveState
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.ui.MainActivity
import io.github.arcadownloader.viewer.AutoTranslate
import io.github.arcadownloader.viewer.Translations
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** 가상 폰에는 저장소가 없어서 [모든 파일 접근] 을 물으면 죽음 → 켜진 것으로 */
@org.robolectric.annotation.Implements(android.os.Environment::class)
class FileAccess : org.robolectric.shadows.ShadowEnvironment() {
    companion object { @JvmStatic @org.robolectric.annotation.Implementation fun isExternalStorageManager(): Boolean = false }
}

/** 진짜 앱 화면을 찍어 봄 (임시) */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ko-rKR-w393dp-h852dp-xhdpi", shadows = [FileAccess::class])
class Shots {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<ArcaApp>()
    private lateinit var scene: ActivityScenario<MainActivity>
    private val books = mutableListOf<Long>()
    private val pages = HashMap<Long, List<ArchiveImage>>()

    @Before fun before() {
        rule.mainClock.autoAdvance = false
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(app).allowHardware(false).crossfade(false).build())
    }
    @After fun after() { AutoTranslate.state.value = null; runCatching { scene.close() } }

    private fun allow() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
    }
    private fun picture(res: Int, hue: Float): Bitmap {
        val src = BitmapFactory.decodeResource(app.resources, res)
        val out = Bitmap.createBitmap(343, 480, Bitmap.Config.ARGB_8888)
        val c = Math.cos(hue.toDouble()).toFloat(); val s = Math.sin(hue.toDouble()).toFloat()
        val m = ColorMatrix(floatArrayOf(
            .213f + c * .787f - s * .213f, .715f - c * .715f - s * .715f, .072f - c * .072f + s * .928f, 0f, 0f,
            .213f - c * .213f + s * .143f, .715f + c * .285f + s * .140f, .072f - c * .072f - s * .283f, 0f, 0f,
            .213f - c * .213f - s * .787f, .715f - c * .715f + s * .715f, .072f + c * .928f + s * .072f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f))
        Canvas(out).drawBitmap(src, null, android.graphics.Rect(0, 0, 343, 480), Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(m) })
        return out
    }
    private fun Bitmap.to(f: File) = f.also { it.parentFile!!.mkdirs(); it.outputStream().use { o -> compress(Bitmap.CompressFormat.JPEG, 90, o) } }
    private fun fill() = runBlocking {
        val dao = app.database.archiveDao()
        listOf("밤의 항구에서", "[서클] 여름 바다 이야기 (원작)", "작은 별 정거장", "비 오는 날의 고양이 카페", "북쪽 등대").forEachIndexed { i, name ->
            val id = dao.insert(ArchivePost(sourcePostId = null, postUrl = "https://example.com/$i", title = name, channel = null, storage = ArchiveStorage.CLOUD, state = ArchiveState.DONE, imageCount = 24 + i * 7, totalBytes = 1000, createdAt = 100_000L - i))
            dao.insertImages((1..8).map { n -> ArchiveImage(archiveId = id, idx = n, fileName = "$n.jpg", thumbPath = picture(R.drawable.sample_before, i * 1.1f).to(File(app.filesDir, "th/$id-$n.jpg")).path, size = 10) })
            books += id; pages[id] = dao.images(id)
        }
        translated(books[0], 0); translated(books[0], 1); translated(books[2], 0)
    }
    private fun translated(book: Long, page: Int) {
        val img = pages[book]!![page]; val b = picture(R.drawable.sample_after, books.indexOf(book) * 1.1f)
        b.to(File(app.filesDir, "translations/a$book/${img.id}.jpg")); b.to(File(app.filesDir, "translations/a$book/${img.id}.t.jpg"))
        File(app.filesDir, "translations/a$book/${img.id}.t.jpg").setLastModified(System.currentTimeMillis() + page * 2000)
        Translations.version.value++
    }
    private fun open() { scene = ActivityScenario.launch(MainActivity::class.java); repeat(4) { settle(800); Thread.sleep(400) } }
    private fun step(ms: Long) { rule.mainClock.advanceTimeBy(ms); shadowOf(Looper.getMainLooper()).idle() }
    private fun settle(ms: Long = 1400) { var t = 0L; while (t < ms) { step(100); Thread.sleep(20); t += 100 } }
    private fun tapText(text: String) { rule.onAllNodes(hasText(text)).onFirst().performClick(); step(16) }
    private fun tapJob(name: String) { rule.onAllNodes(hasContentDescription("$name.", substring = true)).onFirst().performClick(); step(16) }
    private fun back() { scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }; settle(900) }

    private fun grab(w: Window): Bitmap {
        val v: View = w.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        var ok = false
        runCatching { PixelCopy.request(w, b, { ok = it == PixelCopy.SUCCESS }, Handler(Looper.getMainLooper())); shadowOf(Looper.getMainLooper()).idle() }.onFailure { println("PixelCopy $it") }
        if (!ok) { println("PixelCopy 안 됨 → 직접 그림"); v.draw(Canvas(b)) }
        return b
    }
    private fun subs(f: Any): String = runCatching {
        f.javaClass.declaredFields.onEach { it.isAccessible = true }.map { it.get(f) }.filterIsInstance<kotlinx.coroutines.flow.MutableStateFlow<*>>().firstOrNull()?.subscriptionCount?.value.toString()
    }.getOrElse { "모름 $it" }
    private fun peek(at: String) = scene.onActivity { a ->
        val vm = androidx.lifecycle.ViewModelProvider(a)[io.github.arcadownloader.ui.MainViewModel::class.java]
        val ar = androidx.lifecycle.ViewModelProvider(a)[io.github.arcadownloader.ui.ArchiveViewModel::class.java]
        val dao = app.database.postDao()
        println("[$at] 확인=${vm.review.value.size} 보는 수=${subs(vm.review)} 진행 보는 수=${subs(vm.active)} 최근=${ar.recent.value?.size} 보는 수=${subs(ar.recent)} DB=${runBlocking { dao.allForTest() }.map { it.status }}")
        println("[$at] 바로 읽기=" + runBlocking { kotlinx.coroutines.withTimeoutOrNull(4000) { dao.observeReview().first() } }?.size)
        val scope = vm.viewModelScope
        println("[$at] 살아 있음=${scope.isActive} 일=${scope.coroutineContext[kotlinx.coroutines.Job]!!.children.toList().size}")
        val j1 = scope.launch { dao.observeReview().collect { println("[$at] 직접 받음 ${it.size} ${Thread.currentThread().name}") } }
        val j2 = scope.launch { vm.review.collect { println("[$at] 흐름에서 받음 ${it.size} 보는 수=${subs(vm.review)}") } }
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(40) }
        println("[$at] 끝 확인=${vm.review.value.size} 보는 수=${subs(vm.review)}"); j1.cancel(); j2.cancel()
    }
    private fun shot(name: String, dialog: Boolean = false) {
        lateinit var b: Bitmap
        scene.onActivity { b = grab(it.window) }
        if (dialog) ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.let { w ->
            val d = grab(w); val c = Canvas(b); c.drawColor(0x66000000); c.drawBitmap(d, (b.width - d.width) / 2f, (b.height - d.height) / 2f, null)
        }
        File("build/shots").mkdirs(); File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(p: String) {
        allow(); fill(); open(); shot("$p-home")
        tapText("전체 보기"); settle(); shot("$p-open")
        tapJob("자동 역식"); for (g in 1..8) { step(32); shot("$p-grow$g") }; settle(); shot("$p-auto"); back()
        for ((n, k) in listOf("링크 받기" to "receive", "파일 올리기" to "upload", "AI 번역" to "ai", "번역본" to "done", "외국어 찾기" to "scan", "워터마크" to "mark")) { tapJob(n); settle(); shot("$p-$k"); back() }
        shot("$p-back")
        rule.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().performTouchInput { swipeUp(centerY * 1.6f, centerY * 0.5f, 300) }; settle(); shot("$p-scroll")
        rule.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().performTouchInput { swipeDown(centerY * 0.5f, centerY * 1.9f, 300) }; settle()
        tapJob("자동 역식"); settle(); tapText("책 고르기"); settle(); shot("$p-pick", dialog = true); back()
        rule.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().performTouchInput { swipeUp(centerY * 1.6f, centerY * 0.9f, 300) }; settle(); shot("$p-fold"); back()
        tapText("독서실"); settle(); shot("$p-library")
        rule.onAllNodes(hasText("작업실", substring = true)).onFirst().performClick(); settle()
        tapText("설정"); settle(); shot("$p-set")
        for ((n, k) in listOf("받는 속도" to "down", "저장 방식" to "save", "텔레그램" to "tele", "메가" to "mega", "아카라이브" to "arca")) { tapText(n); settle(); shot("$p-set-$k"); back() }
        tapText("번역기"); settle(); shot("$p-set-tr", dialog = true)
    }

    @Test fun light() = tour("l")
    @Test fun dark() { RuntimeEnvironment.setQualifiers("+night"); tour("d") }
    @Test fun first() { RuntimeEnvironment.setQualifiers("ko-rKR-w360dp-h640dp-xhdpi"); open(); shot("f-first"); allow(); scene.recreate(); settle(3000); shot("f-allowed") }
    @Test fun big() { RuntimeEnvironment.setQualifiers("ko-rKR-w360dp-h640dp-xhdpi"); RuntimeEnvironment.setFontScale(1.3f); allow(); fill(); open(); shot("b-home"); tapText("전체 보기"); settle(); shot("b-open"); tapJob("링크 받기"); settle(); shot("b-receive"); back(); tapText("설정"); settle(); shot("b-set") }
    @Test fun work() {
        allow(); fill()
        runBlocking { app.database.postDao().insert(PostEntity(url = "https://example.com/r", title = "확인할 글", status = PostStatus.REVIEW, total = 12, downloaded = 12)) }
        open(); peek("처음"); shot("w-review")
        runBlocking { app.database.postDao().insert(PostEntity(url = "https://example.com/r2", title = "둘째 글", status = PostStatus.REVIEW, total = 5, downloaded = 5)) }
        repeat(3) { settle(500); Thread.sleep(300) }; peek("넣은 뒤"); shot("w-review2")
        val id = books[1]
        AutoTranslate.state.value = AutoTranslate.State("[서클] 여름 바다 이야기 (원작)", 3, 31, "4쪽 글자 읽는 중", archiveId = id)
        settle(); shot("w-busy0")
        translated(id, 0); settle(2500); shot("w-busy1")
        AutoTranslate.state.value = AutoTranslate.state.value!!.copy(done = 4); translated(id, 1)
        for (i in 0 until 60) { step(16); Thread.sleep(8); if (i in listOf(8, 16, 24, 34, 46)) shot("w-turn$i") }
        settle(2500); shot("w-busy2")
        AutoTranslate.state.value = AutoTranslate.state.value!!.copy(done = 31, message = "다 했어요", finished = true); settle(); shot("w-finished")
        AutoTranslate.state.value = AutoTranslate.state.value!!.copy(message = "멈췄어요: 번역기 키를 확인해 주세요"); settle(); shot("w-failed")
    }
}
