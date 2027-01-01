package io.github.arcadownloader.core

import io.github.arcadownloader.core.MachineTranslate.Problem
import io.github.arcadownloader.core.MachineTranslate.Source
import kotlinx.coroutines.CancellationException

/**
 * 대사 번역의 흐름: 번역기를 차례로 쓰고, 한도·오류면 다음 것으로, **못 쓸 번역(한국어가 아님 등)은 버림**.
 * 끝내 못 옮긴 대사는 "" → 원본 그대로 둠 (엉뚱한 말을 그려 넣지 않게).
 * 네트워크는 [Engine] 이 맡아 폰 없이 시험할 수 있음.
 */
class TranslateFlow(
    private val engines: List<Engine>, private val note: (String) -> Unit,
    /** 이미 있는 번역을 바꾸는 중: 번역기를 모두 못 쓰게 되면 원본으로 두는 대신 [Exhausted] 로 멈춤 (예전 번역을 잃지 않게) */
    private val replacing: Boolean = false,
    private val wait: suspend (Long) -> Unit,
) {
    data class Line(val text: String, val from: Source, /** 같은 쪽의 대사끼리만 한 문장으로 이음 */ val page: Int = 0)
    data class Done(val line: Line, val ko: String)

    /** [waitMs] = 번역기가 기다리라고 한 시간 (모르면 0) */
    class Failed(val problem: Problem, message: String, val waitMs: Long = 0) : java.io.IOException(message)
    class KeyError(val engine: String, message: String) : java.io.IOException(message)

    /** 쓸 수 있는 번역기가 없음 (한도를 다 썼거나 연결이 안 됨) */
    class Exhausted : java.io.IOException("번역기를 더 쓸 수 없어요 (한도를 다 썼거나 연결이 안 돼요). 바꾸지 못한 쪽은 예전 번역 그대로예요")

    interface Engine {
        val name: String
        /** 여러 언어를 한 번에 보내도 되는지 (아니면 언어별로 나눠 보냄) */
        val mixed: Boolean get() = false
        /** 폰 안 번역: 다른 번역기를 못 쓸 때만 */
        val local: Boolean get() = false
        /** 대사마다 번역. "" = 뜻을 모르겠다고 함(원본 그대로 둠), null = 답에서 빠짐. [alone] 이면 앞뒤 대사 없이 하나씩 */
        suspend fun ask(lines: List<Line>, previous: List<Done>, title: String, alone: Boolean): List<String?>
    }

    private val dead = mutableSetOf<String>()
    /** 마지막으로 쓴 번역기 이름들 */
    var used = emptyList<String>()
        private set

    suspend fun translate(lines: List<Line>, previous: List<Done>, title: String): List<String> {
        val out = arrayOfNulls<String>(lines.size)
        val answered = BooleanArray(lines.size)
        val names = linkedSetOf<String>()
        for (e in engines) {
            // 폰 안 번역은 어느 번역기도 답하지 않은 대사만 (다른 번역기가 이상하게 답한 것을 더 낮은 품질로 메우지 않음)
            val left = lines.indices.filter { out[it] == null && !(e.local && answered[it]) }
            if (left.isEmpty() || e.name in dead) continue
            if (e.local) note("폰 안 번역(ML Kit)으로 번역해요 — 품질이 낮아요")
            for (group in if (e.mixed) listOf(left) else left.groupBy { lines[it].from }.values) {
                val from = group.groupingBy { lines[it].from }.eachCount().maxByOrNull { it.value }!!.key
                val before = previous.filter { it.ko.isNotBlank() && it.line.from == from }
                fun take(ids: List<Int>, got: List<String?>): List<Int> = ids.zip(got).mapNotNull { (i, ko) ->
                    if (ko != null) { answered[i] = true; names += e.name }
                    when {
                        ko == null -> i
                        ko.isEmpty() && e.mixed -> { out[i] = ""; null }
                        MachineTranslate.unusable(lines[i].text, ko, lines[i].from) -> i
                        else -> { out[i] = ko; null }
                    }
                }
                val bad = take(group, send(e, group.map(lines::get), before, title, false, 0))
                // 이상하거나 빠진 것만 한 번 더, 이번엔 앞뒤 대사 없이
                if (bad.isNotEmpty() && !e.local && e.name !in dead && bad.any { answered[it] || bad.size < group.size }) take(bad, send(e, bad.map(lines::get), emptyList(), title, true, 2))
            }
        }
        if (replacing && engines.all { it.name in dead } && lines.indices.any { out[it] == null && !answered[it] }) throw Exhausted()
        val lost = lines.indices.count { out[it].isNullOrEmpty() }
        if (lost > 0) note("뜻을 알 수 없거나 번역이 이상해 원본 그대로 둔 대사 ${lost}개")
        used = names.toList()
        return out.map { it.orEmpty() }
    }

    /** 실패하면 모두 null. 막힌 묶음은 반씩 나눠 다시 (대사 하나 때문에 모두 막히지 않게) */
    private suspend fun send(e: Engine, lines: List<Line>, previous: List<Done>, title: String, alone: Boolean, depth: Int): List<String?> {
        val none = List<String?>(lines.size) { null }
        for (attempt in 0..2) {
            try {
                return try {
                    e.ask(lines, previous, title, alone).also { if (it.size != lines.size) throw Failed(Problem.OTHER, "개수가 안 맞음") }
                } catch (x: CancellationException) { throw x } catch (x: Failed) { throw x } catch (x: Exception) {
                    // 답의 모양이 뜻밖이어도 책 전체가 멈추지 않게
                    throw Failed(Problem.OTHER, x.javaClass.simpleName)
                }
            } catch (x: Failed) {
                when (x.problem) {
                    Problem.KEY -> throw KeyError(e.name, "${e.name} 키가 맞지 않아요. [번역기 설정]에서 확인해 주세요 (${x.message})")
                    Problem.QUOTA -> { dead += e.name; note("${e.name} 한도를 다 썼어요 → 다음 번역기로"); return none }
                    Problem.GONE -> { dead += e.name; note("${e.name} 을(를) 지금 쓸 수 없어요 → 다음 번역기로"); return none }
                    Problem.BUSY -> if (attempt < 2) wait(if (x.waitMs > 0) x.waitMs.coerceAtMost(65_000) + 1000 else 8000L * (attempt + 1)) else { dead += e.name; note("${e.name} 바쁨·한도·연결 끊김 → 다음 번역기로"); return none }
                    Problem.OTHER -> {
                        if (depth >= 2 || lines.size < 4) { note("${e.name} 이(가) 일부 대사를 번역하지 않음 (${x.message})"); return none }
                        val k = lines.size / 2
                        val a = send(e, lines.take(k), previous, title, alone, depth + 1)
                        return a + if (e.name in dead) none.drop(k) else send(e, lines.drop(k), previous, title, alone, depth + 1)
                    }
                }
            }
        }
        return none
    }
}
