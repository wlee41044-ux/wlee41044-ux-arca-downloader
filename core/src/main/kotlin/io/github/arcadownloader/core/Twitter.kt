package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URI

/** 트윗에서 뽑은 내용 */
data class TweetMedia(val id: String, val user: String?, val text: String?, val files: List<MediaCandidate>) {
    /** 앨범(폴더) 이름: "@아이디 본문 앞부분" */
    val title: String
        get() {
            val body = text.orEmpty()
                .replace(Regex("""https?://t\.co/\S+"""), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .let { if (it.codePointCount(0, it.length) > 40) it.substring(0, it.offsetByCodePoints(0, 40)) else it }
            val who = user?.let { "@$it" } ?: "트윗"
            return if (body.isBlank()) "$who $id" else "$who $body"
        }
}

/**
 * 트위터(X) 트윗의 사진/동영상.
 * 1) 공개 임베드용 syndication API (로그인 불필요)
 * 2) 실패하면(민감한 트윗 등) api.fxtwitter.com
 */
object Twitter {
    private val HOSTS = setOf(
        "twitter.com", "x.com", "mobile.twitter.com", "mobile.x.com",
        "fxtwitter.com", "vxtwitter.com", "fixupx.com", "fixvx.com", "twittpr.com", "nitter.net",
    )
    private val STATUS = Regex("""/(?:[A-Za-z0-9_]+|i(?:/web)?)/status(?:es)?/(\d+)""")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 트윗 주소면 트윗 번호, 아니면 null */
    fun tweetId(url: String): String? {
        val uri = try { URI(url) } catch (_: Exception) { return null }
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        if (host !in HOSTS) return null
        return STATUS.find(uri.rawPath ?: return null)?.groupValues?.get(1)
    }

    fun syndicationUrl(id: String) = "https://cdn.syndication.twimg.com/tweet-result?id=$id&lang=ko&token=${token(id)}"
    fun fxUrl(id: String) = "https://api.fxtwitter.com/status/$id"

    /** syndication API 토큰: JS 의 ((id / 1e15) * π).toString(36).replace(/(0+|\.)/g, '') 와 같음 */
    fun token(id: String): String =
        JsNumber.toString36(id.toDouble() / 1e15 * Math.PI).replace(Regex("(0+|\\.)"), "")

    /** syndication 응답. 지워졌거나 막힌 트윗(tombstone), 미디어가 없으면 null */
    fun parseSyndication(body: String): TweetMedia? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        if (root.str("__typename") == "TweetTombstone") return null
        val id = root.str("id_str") ?: return null
        val files = mutableListOf<MediaCandidate>()
        val details = root["mediaDetails"] as? JsonArray
        if (details != null) {
            for (m in details.filterIsInstance<JsonObject>()) {
                when (m.str("type")) {
                    "photo" -> m.str("media_url_https")?.let { files += photo(it) }
                    "video", "animated_gif" -> bestMp4((m["video_info"] as? JsonObject)?.get("variants"))?.let { files += MediaCandidate(it) }
                }
            }
        } else {
            (root["photos"] as? JsonArray)?.filterIsInstance<JsonObject>()?.mapNotNull { it.str("url") }?.forEach { files += photo(it) }
            bestMp4((root["video"] as? JsonObject)?.get("variants"))?.let { files += MediaCandidate(it) }
        }
        if (files.isEmpty()) return null
        val user = (root["user"] as? JsonObject)?.str("screen_name")
        return TweetMedia(id, user, root.str("text"), files)
    }

    /** api.fxtwitter.com 응답 */
    fun parseFx(body: String): TweetMedia? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val tweet = root["tweet"] as? JsonObject ?: return null
        val id = tweet.str("id") ?: return null
        val all = ((tweet["media"] as? JsonObject)?.get("all") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        val files = all.mapNotNull { m ->
            when (m.str("type")) {
                "photo" -> m.str("url")?.let(::photo)
                "video", "gif" -> (bestMp4(m["variants"]) ?: m.str("url"))?.let { MediaCandidate(it) }
                else -> null
            }
        }
        if (files.isEmpty()) return null
        val user = (tweet["author"] as? JsonObject)?.str("screen_name")
        return TweetMedia(id, user, tweet.str("text"), files)
    }

    /** 사진은 원본 크기(name=orig) 먼저, 안 되면 원래 주소 */
    fun photo(url: String): MediaCandidate {
        val base = url.substringBefore('?')
        val query = url.substringAfter('?', "")
        // 예전 형식 ...?format=jpg&name=small → ....jpg
        val format = Regex("""(?:^|&)format=(\w+)""").find(query)?.groupValues?.get(1)
        val withExt = if (format != null && !base.substringAfterLast('/').contains('.')) "$base.$format" else base
        return MediaCandidate("$withExt?name=orig", fallbacks = listOf(withExt))
    }

    /** mp4 중 화질(bitrate)이 가장 높은 것 */
    fun bestMp4(variants: JsonElement?): String? =
        (variants as? JsonArray)?.filterIsInstance<JsonObject>()
            ?.filter { (it.str("content_type") ?: it.str("type"))?.contains("mp4") == true || it.str("url")?.contains(".mp4") == true }
            ?.maxByOrNull { (it["bitrate"] as? JsonPrimitive)?.longOrNull ?: 0L }
            ?.str("url")

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

/** 자바스크립트 Number.prototype.toString(radix) 와 같은 결과 (V8 DoubleToRadixCString 이식) */
object JsNumber {
    private const val CHARS = "0123456789abcdefghijklmnopqrstuvwxyz"

    fun toString36(value: Double): String = toString(value, 36)

    fun toString(input: Double, radix: Int): String {
        require(radix in 2..36)
        if (input.isNaN()) return "NaN"
        if (input == 0.0) return "0"
        val negative = input < 0
        val value = kotlin.math.abs(input)
        var integer = kotlin.math.floor(value)
        var fraction = value - integer
        var delta = maxOf(0.5 * (Math.nextUp(value) - value), Math.nextUp(0.0))
        val frac = StringBuilder()
        if (fraction >= delta) {
            do {
                fraction *= radix
                delta *= radix
                val digit = fraction.toInt()
                frac.append(CHARS[digit])
                fraction -= digit
                if (fraction > 0.5 || (fraction == 0.5 && (digit and 1) == 1)) {
                    if (fraction + delta > 1) {
                        // 반올림해서 올림
                        while (true) {
                            if (frac.isEmpty()) { integer += 1; break }
                            val d = CHARS.indexOf(frac.last())
                            frac.setLength(frac.length - 1)
                            if (d + 1 < radix) { frac.append(CHARS[d + 1]); break }
                        }
                        break
                    }
                }
            } while (fraction >= delta)
        }
        val int = StringBuilder()
        do {
            val rem = integer % radix
            int.append(CHARS[rem.toInt()])
            integer = (integer - rem) / radix
        } while (integer > 0)
        int.reverse()
        val sign = if (negative) "-" else ""
        return if (frac.isEmpty()) sign + int else "$sign$int.$frac"
    }
}
