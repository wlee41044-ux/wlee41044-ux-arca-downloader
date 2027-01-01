package io.github.arcadownloader.viewer

import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import io.github.arcadownloader.core.MachineTranslate
import io.github.arcadownloader.core.MachineTranslate.Problem
import io.github.arcadownloader.data.AutoTrConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** 키가 틀림: 낮은 품질로 몰래 넘어가지 않고 멈춰서 알림 */
class AutoKeyError(message: String) : IOException(message)

/** 번역기들: Gemini(선택) → DeepL → Azure → ML Kit(폰 안). 한도를 다 쓴 것은 이 책이 끝날 때까지 건너뜀 */
class AutoTranslators(private val http: OkHttpClient, private val cfg: AutoTrConfig, private val note: (String) -> Unit) : AutoCloseable {
    private class Failed(val problem: Problem, message: String) : IOException(message)

    /** 이 책의 인물·말투 메모 */
    var memo = ""
    /** 이 키로 말투 지시를 못 쓰면 false (요금제·언어 제한) */
    private var canInstruct = true
    private val dead = mutableSetOf<String>()
    private var deeplHost: String? = null
    /** 지금 책의 원문 언어 (자동이면 책마다 바뀜) */
    var from = MachineTranslate.Source.JA
    private val mlkit = mutableMapOf<MachineTranslate.Source, com.google.mlkit.nl.translate.Translator>()
    private fun local() = mlkit.getOrPut(from) {
        Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(when (from) {
            MachineTranslate.Source.EN -> TranslateLanguage.ENGLISH
            MachineTranslate.Source.ZH -> TranslateLanguage.CHINESE
            MachineTranslate.Source.JA -> TranslateLanguage.JAPANESE
            MachineTranslate.Source.RU -> TranslateLanguage.RUSSIAN
            MachineTranslate.Source.TH -> TranslateLanguage.THAI
        }).setTargetLanguage(TranslateLanguage.KOREAN).build())
    }

    /** 번역 결과와 쓴 번역기 이름. [previous] = 앞 대사(원문 → 번역) */
    suspend fun translate(texts: List<String>, previous: List<Pair<String, String>>, title: String): Pair<List<String>, String> {
        if (texts.isEmpty()) return emptyList<String>() to ""
        val engines = listOf("Gemini" to cfg.geminiKey, "DeepL" to cfg.deeplKey, "Azure" to cfg.azureKey).filter { it.second.isNotBlank() }.map { it.first }
        for (name in engines) {
            if (name in dead) continue
            for (attempt in 0..2) {
                try {
                    val r = when (name) {
                        "Gemini" -> gemini(texts, previous, title)
                        "DeepL" -> deepl(texts, previous.map { it.first })
                        else -> azure(texts)
                    }
                    return r to name
                } catch (e: Failed) {
                    when (e.problem) {
                        Problem.KEY -> throw AutoKeyError("$name 키가 맞지 않아요. [번역기 설정]에서 확인해 주세요 (${e.message})")
                        Problem.QUOTA -> { dead += name; note("$name 한도를 다 썼어요 → 다음 번역기로"); break }
                        Problem.BUSY -> if (attempt < 2) delay(8000L * (attempt + 1)) else { dead += name; note("$name 바쁨·한도 → 다음 번역기로") }
                        Problem.OTHER -> { note("$name 이(가) 이 부분을 번역하지 않음 → 다음 번역기로"); break }
                    }
                }
            }
        }
        note("폰 안 번역(ML Kit)으로 번역해요 — 품질이 낮아요")
        val t = local()
        t.downloadModelIfNeeded().await()
        return texts.map { MachineTranslate.clean(t.translate(it).await()) } to "ML Kit"
    }

    private suspend fun post(url: String, json: String, headers: Map<String, String>): Pair<Int, String> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
        headers.forEach { (k, v) -> req.header(k, v) }
        http.newCall(req.build()).execute().use { it.code to it.body?.string().orEmpty() }
    }

    /**
     * 대사 12개 안팎씩 한 덩어리(한 줄 = 말풍선 하나)로 보내 대화 흐름을 살림.
     * 돌아온 줄 수가 다르면 그 덩어리만 말풍선 하나씩 다시.
     */
    private suspend fun deepl(texts: List<String>, previous: List<String>): List<String> {
        val out = mutableListOf<String>()
        texts.chunked(12).forEachIndexed { i, part ->
            val context = MachineTranslate.context(previous + texts.take(i * 12), emptyList())
            val whole = if (part.size == 1) null else deeplSend(listOf(part.joinToString("\n") { MachineTranslate.clean(it) }), context).firstOrNull()?.let { MachineTranslate.splitLines(it, part.size) }
            out += whole ?: deeplSend(part, MachineTranslate.context(previous + texts.take(i * 12), part)).map(MachineTranslate::clean)
        }
        return out
    }

    private suspend fun deeplSend(part: List<String>, context: String): List<String> {
        var last = 403
        for (instruct in if (canInstruct) listOf(true, false) else listOf(false)) {
            for (host in deeplHost?.let(::listOf) ?: MachineTranslate.deeplHosts(cfg.deeplKey)) {
                val json = MachineTranslate.deeplBody(part, context, from, if (instruct) MachineTranslate.instructions(memo) else emptyList())
                val (code, body) = post("$host/v2/translate", json, mapOf("Authorization" to "DeepL-Auth-Key ${cfg.deeplKey}"))
                last = code
                if (code == 200) {
                    deeplHost = host
                    // 지시를 빼야 됐으면 이 키로는 못 쓰는 것
                    if (!instruct && canInstruct) { canInstruct = false; note("이 DeepL 키로는 말투 지시를 못 써서 기본 말투로 번역해요") }
                    return MachineTranslate.parseDeepl(body).also { if (it.size != part.size) throw Failed(Problem.OTHER, "개수가 안 맞음") }
                }
                if (MachineTranslate.problem(code) != Problem.KEY) break
            }
            // 요청이 잘못됨(400)·권한 없음(403)일 때만 지시 없이 다시
            if (last != 400 && last != 403) break
        }
        throw Failed(MachineTranslate.problem(last), "HTTP $last")
    }

    private suspend fun azure(texts: List<String>): List<String> = texts.chunked(100).flatMap { part ->
        val headers = buildMap {
            put("Ocp-Apim-Subscription-Key", cfg.azureKey)
            if (cfg.azureRegion.isNotBlank()) put("Ocp-Apim-Subscription-Region", cfg.azureRegion)
        }
        val (code, body) = post(MachineTranslate.azureUrl(from), MachineTranslate.azureBody(part), headers)
        if (code != 200) throw Failed(if (code == 403 && body.contains("quota", ignoreCase = true)) Problem.QUOTA else MachineTranslate.problem(code), "HTTP $code")
        MachineTranslate.parseAzure(body).also { if (it.size != part.size) throw Failed(Problem.OTHER, "개수가 안 맞음") }
    }

    private suspend fun gemini(texts: List<String>, previous: List<Pair<String, String>>, title: String): List<String> {
        val (code, body) = post(MachineTranslate.geminiUrl(GEMINI_MODEL), MachineTranslate.geminiBody(texts, previous, title, from, memo), mapOf("x-goog-api-key" to cfg.geminiKey))
        if (code != 200) throw Failed(if (code == 400 && body.contains("API_KEY_INVALID")) Problem.KEY else MachineTranslate.problem(code), "HTTP $code")
        return MachineTranslate.parseGemini(body, texts.size) ?: throw Failed(Problem.OTHER, "답이 비었음")
    }

    override fun close() { mlkit.values.forEach { it.close() } }

    companion object {
        private const val GEMINI_MODEL = "gemini-flash-latest"

        /** DeepL 쓴 글자 / 한도 (키 확인용) */
        suspend fun deeplUsage(http: OkHttpClient, key: String): Pair<Long, Long>? = withContext(Dispatchers.IO) {
            for (host in MachineTranslate.deeplHosts(key)) {
                http.newCall(Request.Builder().url("$host/v2/usage").header("Authorization", "DeepL-Auth-Key ${key.trim()}").build()).execute().use { r ->
                    if (r.isSuccessful) return@withContext MachineTranslate.parseDeeplUsage(r.body?.string().orEmpty())
                }
            }
            null
        }
    }
}
