package io.github.arcadownloader.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.activity.ComponentActivity
import io.github.arcadownloader.ArcaApp
import kotlinx.coroutines.launch

/** 공유받은 링크를 대기열에 넣고 토스트만 띄운 뒤 바로 닫힌다. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = if (intent?.action == Intent.ACTION_SEND) {
            listOfNotNull(
                intent.getStringExtra(Intent.EXTRA_TEXT),
                intent.getStringExtra(Intent.EXTRA_SUBJECT),
            ).joinToString(" ")
        } else intent?.dataString

        val urls = io.github.arcadownloader.source.Sources.extract(text)
        // 지원 사이트가 아닌 주소: 앱을 열어 그 페이지의 [다운로드]/[Download] 를 눌러 받기
        val sites = if (urls.isEmpty() && !io.github.arcadownloader.source.Sources.onlyDisabled(text)) text?.let { io.github.arcadownloader.core.SiteLinks.all(it) }.orEmpty() else emptyList()
        // 주소가 여러 개면 탭 여러 개로 한꺼번에 (첫 주소 탭을 보여 줌)
        if (sites.size > 1) {
            val app = ArcaApp.from(this)
            sites.take(SiteTabs.MAX).forEach { SiteTabs.add(app, it) }
            SiteTabs.tabs.value.firstOrNull { it.startUrl == sites.first() }?.let { SiteTabs.select(it) }
        }
        val site = when { sites.size > 1 -> ""; sites.size == 1 -> sites.first(); else -> null }
        if (site != null) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_ROUTE, Routes.site(site))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            finish()
            return
        }
        if (urls.isEmpty()) {
            val msg = if (io.github.arcadownloader.source.Sources.onlyDisabled(text)) "테라박스는 꺼 두었어요"
            else "받을 수 있는 링크(${io.github.arcadownloader.source.Sources.label})를 찾지 못했어요"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val app = ArcaApp.from(this)
        lifecycleScope.launch {
            var added = 0
            for (u in urls) if (app.enqueue(u)) added++
            val waiting = app.database.postDao().countActive()
            val msg = if (added > 0) "대기열에 추가됨, ${waiting}개 대기" else "이미 대기열에 있어요 (${waiting}개 대기)"
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
            setResult(Activity.RESULT_OK)
            finish()
        }
    }
}
