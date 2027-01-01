package io.github.arcadownloader.viewer

import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import io.github.arcadownloader.core.MachineTranslate
import io.github.arcadownloader.core.MachineTranslate.Problem
import io.github.arcadownloader.core.MachineTranslate.Source
import io.github.arcadownloader.core.Plain
import io.github.arcadownloader.core.TranslateFlow
import io.github.arcadownloader.core.TranslateFlow.Done
import io.github.arcadownloader.core.TranslateFlow.Failed
import io.github.arcadownloader.core.TranslateFlow.Line
import io.github.arcadownloader.data.AutoTrConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 번역기들: Gemini(선택) → Gemini Lite(무료 한도가 따로) → DeepL → Azure → ML Kit(폰 안). 차례·한도·이상한 번역 거르기는 core [TranslateFlow] */
class AutoTranslators(http: OkHttpClient, private val cfg: AutoTrConfig, /** 이미 있는 번역본을 바꾸는 중 */ replacing: Boolean = false, private val note: (String) -> Unit) : AutoCloseable {
    /** 이 책의 인물·말투 메모 */
    var memo = ""

    /** Gemini 무료 키는 대사 20여 개에 1분 넘게 걸리기도 함 → 넉넉히 기다림 (기본 60초로는 중간에 끊겼음) */
    private val http = http.newBuilder().readTimeout(4, TimeUnit.MINUTES).build()
    private val mlkit = mutableMapOf<Source, com.google.mlkit.nl.translate.Translator>()

    private val flow = TranslateFlow(
        buildList {
            if (cfg.geminiKey.isNotBlank()) { add(Gemini("Gemini", "gemini-flash-latest")); add(Gemini("Gemini Lite", "gemini-flash-lite-latest")) }
            if (cfg.deeplKey.isNotBlank()) add(DeepL())
            if (cfg.azureKey.isNotBlank()) add(Azure())
            // 다시 번역할 때는 한도가 떨어져도 예전 번역을 품질 낮은 폰 안 번역으로 바꾸지 않음
            if (!replacing || isEmpty()) add(Local())
        },
        note, replacing,
    ) { delay(it) }

    val used get() = flow.used

    suspend fun translate(lines: List<Line>, previous: List<Done>, title: String): List<String> = flow.translate(lines, previous, title)

    private suspend fun post(url: String, json: String, headers: Map<String, String>): Pair<Int, String> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
        headers.forEach { (k, v) -> req.header(k, v) }
        try {
            http.newCall(req.build()).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            // 연결이 끊기거나 너무 오래 걸림 → 잠깐 뒤 다시 (주소에 키가 없어 문구로 남겨도 됨)
            throw Failed(Problem.BUSY, e.javaClass.simpleName)
        }
    }

    private inner class DeepL : TranslateFlow.Engine {
        override val name = "DeepL"
        /** 이 키로는 말투 지시를 못 쓰는 언어들 (요금제·언어 제한) */
        private val plain = mutableSetOf<Source>()
        private var knownHost: String? = null

        /**
         * 대사 12개 안팎씩 한 덩어리(한 줄 = 말풍선 하나)로 보내 대화 흐름을 살림.
         * 돌아온 줄 수가 다르면 그 덩어리만 말풍선 하나씩 다시.
         */
        override suspend fun ask(lines: List<Line>, previous: List<Done>, title: String, alone: Boolean): List<String?> {
            val from = lines.first().from
            val texts = lines.map { MachineTranslate.clean(it.text) }
            if (alone) return texts.chunked(40).flatMap { send(it, "", from) }
            val before = previous.takeLast(12).map { it.line.text }
            return texts.chunked(12).flatMapIndexed { i, part ->
                val earlier = before + texts.take(i * 12)
                val whole = if (part.size == 1) null else send(listOf(part.joinToString("\n")), MachineTranslate.context(earlier, emptyList()), from).firstOrNull()?.let { MachineTranslate.splitLines(it, part.size) }
                whole ?: send(part, MachineTranslate.context(earlier, part), from)
            }
        }

        private suspend fun send(part: List<String>, context: String, from: Source): List<String> {
            var last = 403
            for (instruct in if (from in plain) listOf(false) else listOf(true, false)) {
                for (host in knownHost?.let(::listOf) ?: MachineTranslate.deeplHosts(cfg.deeplKey)) {
                    val json = MachineTranslate.deeplBody(part, context, from, if (instruct) MachineTranslate.instructions(memo, from) else emptyList())
                    val (code, body) = post("$host/v2/translate", json, mapOf("Authorization" to "DeepL-Auth-Key ${cfg.deeplKey}"))
                    last = code
                    if (code == 200) {
                        knownHost = host
                        // 지시를 빼야 됐으면 이 키로는 그 언어에 못 쓰는 것
                        if (!instruct && plain.add(from)) note("이 DeepL 키로는 ${from.label} 말투 지시를 못 써서 기본 말투로 번역해요")
                        return MachineTranslate.parseDeepl(body).map(MachineTranslate::clean).also { if (it.size != part.size) throw Failed(Problem.OTHER, "개수가 안 맞음") }
                    }
                    if (MachineTranslate.problem(code) != Problem.KEY) break
                }
                // 요청이 잘못됨(400)·권한 없음(403)일 때만 지시 없이 다시
                if (last != 400 && last != 403) break
            }
            throw Failed(MachineTranslate.problem(last), "HTTP $last")
        }
    }

    private inner class Azure : TranslateFlow.Engine {
        override val name = "Azure"
        // 무료 Azure 는 앞뒤 대사도 말투도 못 받음 → 잇기·말투·이름은 Plain 이 챙김
        override suspend fun ask(lines: List<Line>, previous: List<Done>, title: String, alone: Boolean): List<String?> =
            Plain(memo, markup = true).translate(lines, alone) { texts, from, html ->
                texts.chunked(100).flatMap { part ->
                    val (code, body) = post(MachineTranslate.azureUrl(from, html), MachineTranslate.azureBody(part), azureHeaders(cfg.azureKey, cfg.azureRegion))
                    if (code != 200) throw Failed(
                        if (code == 403 && body.contains("quota", ignoreCase = true)) Problem.QUOTA else MachineTranslate.problem(code), "HTTP $code",
                        // 무료는 1분에 약 3만 3천 자 → 잠깐 쉬면 풀림
                        if (code == 429) 25_000 else 0,
                    )
                    MachineTranslate.parseAzure(body)
                }
            }
    }

    private inner class Gemini(override val name: String, private val model: String) : TranslateFlow.Engine {
        /** 무료 키는 하루 요청 수가 적어 언어가 섞여도 한 번에 보냄 */
        override val mixed = true
        override suspend fun ask(lines: List<Line>, previous: List<Done>, title: String, alone: Boolean): List<String?> = lines.chunked(120).flatMapIndexed { i, part ->
            val main = part.groupingBy { it.from }.eachCount().maxByOrNull { it.value }!!.key
            val before = if (i == 0) previous.takeLast(20).map { it.line.text to it.ko } else emptyList()
            val body = MachineTranslate.geminiBody(part.map { it.text }, before, title, main, memo, part.map { it.from }.distinct() - main)
            val (code, answer) = post(MachineTranslate.geminiUrl(model), body, mapOf("x-goog-api-key" to cfg.geminiKey))
            if (code != 200) MachineTranslate.geminiProblem(code, answer).let { (p, wait) -> throw Failed(p, "HTTP $code", wait) }
            MachineTranslate.parseGemini(answer, part.size) ?: throw Failed(Problem.OTHER, "답이 비었음")
        }
    }

    private inner class Local : TranslateFlow.Engine {
        override val name = "ML Kit"
        override val local = true
        override suspend fun ask(lines: List<Line>, previous: List<Done>, title: String, alone: Boolean): List<String?> = Plain(memo).translate(lines, alone) { texts, from, _ ->
            val code = TranslateLanguage.fromLanguageTag(from.code.ifEmpty { "zh" }) ?: throw Failed(Problem.GONE, "${from.label} 없음")
            val t = mlkit.getOrPut(from) { Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(code).setTargetLanguage(TranslateLanguage.KOREAN).build()) }
            try {
                t.downloadModelIfNeeded().await()
                texts.map { MachineTranslate.clean(t.translate(it).await()) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { throw Failed(Problem.GONE, e.message?.take(60) ?: e.javaClass.simpleName) }
        }
    }

    override fun close() { mlkit.values.forEach { it.close() } }

    companion object {
        private fun azureHeaders(key: String, region: String) = buildMap {
            put("Ocp-Apim-Subscription-Key", key.trim())
            MachineTranslate.azureRegion(region).let { if (it.isNotEmpty()) put("Ocp-Apim-Subscription-Region", it) }
        }

        /** Azure 키·지역이 맞는지 한마디 번역해 봄. 응답 코드 (200 = 됨) */
        suspend fun azureCheck(http: OkHttpClient, key: String, region: String): Int = withContext(Dispatchers.IO) {
            val req = Request.Builder().url(MachineTranslate.azureUrl(Source.JA)).post(MachineTranslate.azureBody(listOf("猫")).toRequestBody("application/json; charset=utf-8".toMediaType()))
            azureHeaders(key, region).forEach { (k, v) -> req.header(k, v) }
            http.newCall(req.build()).execute().use { it.code }
        }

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
