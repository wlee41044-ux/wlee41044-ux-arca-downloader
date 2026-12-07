package io.github.arcadownloader.core

/** 지원 사이트가 아닌 아무 웹 주소: 그 페이지에서 [다운로드]/[Download] 를 눌러 받기 */
object SiteLinks {
    private val URL = Regex("""https?://[^\s<>"'`]+""", RegexOption.IGNORE_CASE)

    /** 글에서 첫 웹 주소 (끝에 붙은 문장부호 뺌) */
    fun first(text: String): String? =
        URL.find(text)?.value?.trimEnd('.', ',', ')', ']', '}', '!', '?', ';', ':', '。', '、')?.takeIf { it.length > 10 }

    /** 글 안의 모든 웹 주소 (겹치는 것 빼고, 순서대로) — 여러 탭으로 한꺼번에 열기 */
    fun all(text: String): List<String> =
        URL.findAll(text).map { it.value.trimEnd('.', ',', ')', ']', '}', '!', '?', ';', ':', '。', '、') }.filter { it.length > 10 }.distinct().toList()

    /** 다운로드 버튼으로 볼 글씨 (한국어/영어, 대소문자 무시) */
    private val LABEL = Regex("다운로드|다운 로드|download", RegexOption.IGNORE_CASE)

    fun isDownloadLabel(text: String): Boolean = text.length <= 40 && LABEL.containsMatchIn(text)

    /** 여러 개면 무엇부터 누를지: 글씨가 딱 "다운로드"/"Download" 인 것 → 그 말로 시작 → 들어 있음 (작을수록 먼저) */
    fun rank(text: String): Int {
        val t = text.trim().lowercase()
        return when {
            t == "다운로드" || t == "download" || t == "다운로드하기" || t == "download now" -> 0
            t.startsWith("다운로드") || t.startsWith("download") -> 1
            else -> 2
        }
    }
}
