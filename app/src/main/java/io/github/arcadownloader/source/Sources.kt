package io.github.arcadownloader.source

import io.github.arcadownloader.core.Source
import io.github.arcadownloader.core.UrlExtractor

/** 앱에서 받는 사이트 켜기/끄기 */
object Sources {
    /** 테라박스는 꺼 둠 (로그인이 번거로워서 쓰지 않기로 함). 코드는 남겨 둠 */
    const val TERABOX_ENABLED = false

    /** 받을 수 있는 사이트 이름 (안내 문구용) */
    val label: String get() = if (TERABOX_ENABLED) "아카라이브·트위터·테라박스" else "아카라이브·트위터"

    fun enabled(source: Source?): Boolean = source != null && (source != Source.TERABOX || TERABOX_ENABLED)

    /** 텍스트에서 받을 수 있는 링크만 */
    fun extract(text: String?): List<String> = UrlExtractor.extractUrls(text).filter { enabled(UrlExtractor.sourceOf(it)) }

    /** 꺼 둔 사이트 링크만 있었는지 (안내용) */
    fun onlyDisabled(text: String?): Boolean {
        val all = UrlExtractor.extractUrls(text)
        return all.isNotEmpty() && all.none { enabled(UrlExtractor.sourceOf(it)) }
    }
}
