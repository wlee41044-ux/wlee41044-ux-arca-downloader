package io.github.arcadownloader.core

/** 책 제목 다듬기: 퍼온 사이트 이름·주소 떼기, 번역할 부분만 골라내기 */
object TitleText {
    private const val TLD = "la|net|com|org|to|io|xyz|me|moe|cc|live|info|tv|site|app|dev|jp|kr|co|ru|pw|ws|gg|club|fun|online|top|vip|world|cafe|blog|art|pics"
    private val domain = Regex("""^(?:https?://)?(?:[\w-]+\.)+(?:$TLD)(?:/\S*)?$""", RegexOption.IGNORE_CASE)
    private val url = Regex("""https?://\S+""")
    private val bracketed = Regex("""[\[(（【]\s*(?:출처\s*[:：]?\s*)?(?:https?://)?(?:[\w-]+\.)+(?:$TLD)(?:/\S*)?\s*[])）】]""", RegexOption.IGNORE_CASE)
    private val separator = Regex("""\s+[-–—:»·~]\s+|\s*[|｜]\s*""")

    /** 주소의 사이트 이름 (https://www.hitomi.la/… → hitomi). 짧거나 없으면 null */
    private fun siteName(pageUrl: String?): String? {
        val host = pageUrl?.let { Regex("""^https?://([^/:?#]+)""").find(it) }?.groupValues?.get(1)?.lowercase() ?: return null
        val parts = host.removePrefix("www.").split('.')
        return parts.getOrNull(parts.size - 2)?.takeIf { it.length >= 4 }
    }

    /**
     * 「永遠… by tacoon | Hitomi.la」 → 「永遠… by tacoon」. 앞뒤 토막이 주소이거나 [pageUrl] 사이트 이름일 때만 떼고,
     * 남는 게 없으면 원래 제목 그대로.
     */
    fun clean(title: String, pageUrl: String? = null): String {
        val site = siteName(pageUrl)
        fun isSite(s: String): Boolean {
            val t = s.trim()
            if (domain.matches(t)) return true
            val k = t.lowercase().filter { it.isLetterOrDigit() }
            return site != null && k.startsWith(site.filter { it.isLetterOrDigit() }) && k.length <= site.length + 4
        }
        var t = title.replace(bracketed, " ").replace(url, " ").trim()
        while (true) {
            val seps = separator.findAll(t).toList()
            if (seps.isEmpty()) break
            val last = seps.last()
            val first = seps.first()
            t = if (isSite(t.substring(last.range.last + 1))) t.substring(0, last.range.first).trim()
            else if (isSite(t.substring(0, first.range.first))) t.substring(first.range.last + 1).trim()
            else break
        }
        t = t.replace(Regex("""\s{2,}"""), " ").trim().trim('|', '｜').trim()
        return if (t.any { it.isLetterOrDigit() }) t else title
    }

    /** 번역할 가운데 부분과, 그대로 둘 앞([서클 (작가)] 등)·뒤([DL版], by 작가) */
    data class Parts(val before: String, val body: String, val after: String)

    fun split(title: String): Parts {
        val before = Regex("""^(?:\s*(?:\[[^\]]*]|\([^)]*\)|【[^】]*】|（[^）]*）))+\s*""").find(title)?.value.orEmpty()
        var rest = title.substring(before.length)
        val by = Regex("""\s+by\s+\S.*$""", RegexOption.IGNORE_CASE).find(rest)?.value.orEmpty()
        rest = rest.removeSuffix(by)
        val tail = Regex("""(?:\s*(?:\[[^\]]*]|\([^)]*\)|【[^】]*】|（[^）]*）))+\s*$""").find(rest)?.value.orEmpty()
        val body = rest.removeSuffix(tail)
        return if (body.any { it.isLetter() }) Parts(before, body.trim(), tail + by) else Parts("", title, "")
    }

    /** 제목의 언어. 이미 한글이 있거나, 로마자뿐인데 로마자를 쓰는 언어의 책이 아니면(일본어를 로마자로 쓴 제목일 수 있음) null = 번역 안 함 */
    fun language(body: String, book: MachineTranslate.Source?): MachineTranslate.Source? {
        if (body.any { it in '가'..'힣' }) return null
        // 로마자가 섞여 있어도 다른 문자가 두 글자 넘으면 그 언어로 봄
        val script = Script.entries.filter { it != Script.LATIN && it != Script.VIETNAMESE && it != Script.KOREAN }.maxByOrNull { s -> body.count(s::owns) }!!
        if (body.any(Script::isKana)) return MachineTranslate.Source.JA
        if (script == Script.CJK && body.any(Script::isHan)) return if (book == MachineTranslate.Source.ZH) book else MachineTranslate.Source.JA
        if (body.count(script::owns) >= 2) return book?.takeIf { it.script == script } ?: MachineTranslate.languageOf(body, script) ?: MachineTranslate.Source.entries.first { it.script == script }
        return book?.takeIf { it.script == Script.LATIN && body.any(Char::isLetter) }
    }
}
