package io.github.arcadownloader.core

/** Cloudflare 확인(챌린지) 페이지인지 판정. */
object CloudflareDetector {
    private val MARKERS = listOf(
        "challenge-platform",
        "cf-browser-verification",
        "_cf_chl_opt",
        "cf_chl_",
        "<title>Just a moment",
        "Checking your browser",
        "Attention Required! | Cloudflare",
    )

    fun isChallenge(statusCode: Int, cfMitigatedHeader: String?, body: String): Boolean {
        if (cfMitigatedHeader.equals("challenge", ignoreCase = true)) return true
        if (statusCode != 403 && statusCode != 503 && statusCode != 429 && statusCode != 200) return false
        val head = body.take(20_000)
        // 정상 게시글(200)에도 cloudflare 스크립트 문자열이 섞일 수 있어서, 200 이면 본문이 없을 때만 판정
        if (statusCode == 200 && head.contains("article-body")) return false
        return MARKERS.any { head.contains(it, ignoreCase = true) }
    }
}
