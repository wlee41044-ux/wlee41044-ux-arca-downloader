package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.util.Base64
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * ZIP 을 못 받는 AI 앱용 "이미지 시트": 책의 쪽들을 격자로 붙인 큰 그림.
 * 시트 수: 4쪽 이하 1장, 5~19쪽 2장, 20~48쪽 3장, 49쪽부터 16쪽당 1장 (한 장 최대 16쪽 = 4×4, AI 가 글자를 읽을 수 있는 한계).
 * 쪽은 시트들에 고르게 나눔. 만들 때 칸 위치를 기억해 두었다가, 번역된 시트를 받으면 같은 비율로 잘라 쪽마다 번역본으로 넣음.
 */
object AiSheet {
    /** 한 장 최대 쪽 수 (4×4) */
    const val MAX_PER_SHEET = 16
    const val MAX_SIDE = 4096
    /** 지문(어느 시트인지 알아보기용) 가로·세로 칸 수 */
    const val FP = 32
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 시트 장 수 */
    fun sheetCount(pages: Int): Int = when {
        pages <= 0 -> 0
        pages < 5 -> 1
        pages < 20 -> 2
        pages < 49 -> 3
        else -> ceil(pages / MAX_PER_SHEET.toDouble()).toInt()
    }.coerceAtMost(max(1, pages))

    /** 시트 한 장에 넣을 쪽 수 (가장 많은 장 기준) */
    fun perSheet(pages: Int): Int = if (pages <= 0) 0 else ceil(pages / sheetCount(pages).toDouble()).toInt()

    /**
     * 0부터 세는 쪽 범위 → 시트마다 쪽 범위 (묶음은 하나, 예전 형식 유지).
     * 고르게 나눔: 앞 시트들이 한 쪽씩 더 많을 수 있음.
     */
    fun plan(pages: Int): List<List<IntRange>> {
        if (pages <= 0) return emptyList()
        val n = sheetCount(pages)
        val base = pages / n
        val extra = pages % n
        var start = 0
        return listOf((0 until n).map { i ->
            val size = base + if (i < extra) 1 else 0
            (start until start + size).also { start += size }
        })
    }

    data class Grid(val cols: Int, val rows: Int, val cellW: Int, val cellH: Int, val gutter: Int) {
        val width get() = cols * cellW + (cols + 1) * gutter
        val height get() = rows * cellH + (rows + 1) * gutter
        /** i 번째 칸의 왼쪽 위 (줄마다 왼쪽→오른쪽) */
        fun cell(i: Int): Pair<Int, Int> = (gutter + (i % cols) * (cellW + gutter)) to (gutter + (i / cols) * (cellH + gutter))
    }

    /**
     * [count] 쪽을 넣을 격자. [aspect] = 쪽 가로/세로 (가운데 값), [maxCellH] = 원본 쪽 높이(이보다 크게 키우지 않음).
     * 시트가 정사각형에 가깝게 열 수를 고르고, 긴 변이 [maxSide] 를 넘지 않는 가장 큰 칸.
     */
    fun grid(count: Int, aspect: Double, maxCellH: Int, maxSide: Int = MAX_SIDE): Grid {
        val a = aspect.coerceIn(0.2, 5.0)
        val n = max(1, count)
        var best = 1
        var bestScore = Double.MAX_VALUE
        for (c in 1..n) {
            val r = ceil(n / c.toDouble()).toInt()
            if ((c - 1) * r >= n && c > 1) continue // 빈 열이 생기는 배치는 빼기
            val score = abs(ln(c * a / r)) + (c * r - n) * 0.08
            if (score < bestScore) { bestScore = score; best = c }
        }
        val cols = best
        val rows = ceil(n / cols.toDouble()).toInt()
        val gutter = max(8, maxSide / 256)
        val byW = (maxSide - (cols + 1) * gutter) / (cols * a)
        val byH = (maxSide - (rows + 1) * gutter) / rows.toDouble()
        val h = min(min(byW, byH), max(64, maxCellH).toDouble()).toInt().coerceAtLeast(16)
        val w = (h * a).toInt().coerceAtLeast(16)
        return Grid(cols, rows, w, h, gutter)
    }

    /** 칸 안에 쪽을 비율대로 가운데 맞춤 → (x, y, w, h) 칸 기준 */
    fun fit(cellW: Int, cellH: Int, imgW: Int, imgH: Int): IntArray {
        if (imgW <= 0 || imgH <= 0) return intArrayOf(0, 0, cellW, cellH)
        val s = min(cellW / imgW.toDouble(), cellH / imgH.toDouble())
        val w = max(1, (imgW * s).toInt())
        val h = max(1, (imgH * s).toInt())
        return intArrayOf((cellW - w) / 2, (cellH - h) / 2, w, h)
    }

    /** 시트 안 쪽 하나: 쪽 ID, 책 안 쪽 번호(1부터), 시트 안 자리(px), 원본 쪽 크기 */
    data class Cell(val imageId: Long, val pageNo: Int, val x: Int, val y: Int, val w: Int, val h: Int, val origW: Int, val origH: Int)

    /** 만든 시트 하나 (번역본을 받으면 이걸로 자름). [fp] = FP×FP 회색 지문, [crc] = 만든 파일의 CRC32 (원본 그대로 돌아온 것 가려내기) */
    data class Sheet(val group: Int, val index: Int, val count: Int, val width: Int, val height: Int, val fp: ByteArray, val crc: Long, val cells: List<Cell>)

    data class Layout(val archiveId: Long, val title: String, val sheets: List<Sheet>)

    fun encode(l: Layout): String = buildJsonObject {
        put("archive", l.archiveId)
        put("title", l.title)
        put("sheets", buildJsonArray {
            for (s in l.sheets) add(buildJsonObject {
                put("group", s.group); put("index", s.index); put("count", s.count)
                put("w", s.width); put("h", s.height); put("crc", s.crc)
                put("fp", Base64.getEncoder().encodeToString(s.fp))
                put("cells", buildJsonArray {
                    for (c in s.cells) add(buildJsonArray {
                        for (v in listOf(c.imageId, c.pageNo.toLong(), c.x.toLong(), c.y.toLong(), c.w.toLong(), c.h.toLong(), c.origW.toLong(), c.origH.toLong())) add(kotlinx.serialization.json.JsonPrimitive(v))
                    })
                })
            })
        })
    }.toString()

    fun decode(text: String): Layout? = runCatching {
        val o = json.parseToJsonElement(text).jsonObject
        Layout(
            o["archive"]!!.jsonPrimitive.long,
            o["title"]?.jsonPrimitive?.content.orEmpty(),
            o["sheets"]!!.jsonArray.map { e ->
                val s = e.jsonObject
                Sheet(
                    s["group"]!!.jsonPrimitive.int, s["index"]!!.jsonPrimitive.int, s["count"]!!.jsonPrimitive.int,
                    s["w"]!!.jsonPrimitive.int, s["h"]!!.jsonPrimitive.int,
                    Base64.getDecoder().decode(s["fp"]!!.jsonPrimitive.content), s["crc"]?.jsonPrimitive?.long ?: 0L,
                    (s["cells"] as JsonArray).map { ce ->
                        val v = ce.jsonArray.map { it.jsonPrimitive.long }
                        Cell(v[0], v[1].toInt(), v[2].toInt(), v[3].toInt(), v[4].toInt(), v[5].toInt(), v[6].toInt(), v[7].toInt())
                    },
                )
            },
        )
    }.getOrNull()

    /** 돌려받은 그림([w]×[h])에서 칸 자리: 시트 크기 비율로 늘이거나 줄임 → (x, y, w, h) */
    fun scaled(c: Cell, sheetW: Int, sheetH: Int, w: Int, h: Int): IntArray {
        val sx = w / sheetW.toDouble()
        val sy = h / sheetH.toDouble()
        val x = (c.x * sx).toInt().coerceIn(0, w - 1)
        val y = (c.y * sy).toInt().coerceIn(0, h - 1)
        val r = ((c.x + c.w) * sx).toInt().coerceIn(x + 1, w)
        val b = ((c.y + c.h) * sy).toInt().coerceIn(y + 1, h)
        return intArrayOf(x, y, r - x, b - y)
    }

    /**
     * 두 지문이 얼마나 닮았는지 (-1..1, 밝기·대비 차이는 무시하는 상관계수).
     * 가로세로 비율이 많이 다르면 깎음.
     */
    fun similarity(a: ByteArray, b: ByteArray, aspectA: Double = 1.0, aspectB: Double = 1.0): Double {
        if (a.size != b.size || a.isEmpty()) return -1.0
        val n = a.size
        var ma = 0.0; var mb = 0.0
        for (i in 0 until n) { ma += (a[i].toInt() and 0xff); mb += (b[i].toInt() and 0xff) }
        ma /= n; mb /= n
        var cov = 0.0; var va = 0.0; var vb = 0.0
        for (i in 0 until n) {
            val x = (a[i].toInt() and 0xff) - ma
            val y = (b[i].toInt() and 0xff) - mb
            cov += x * y; va += x * x; vb += y * y
        }
        val corr = if (va <= 0 || vb <= 0) 0.0 else cov / sqrt(va * vb)
        val ar = abs(ln(aspectA / aspectB))
        return corr - max(0.0, ar - 0.05) * 2
    }

    /** 이 정도 넘게 닮아야 같은 시트로 봄 */
    const val MATCH = 0.6

    /**
     * 받은 그림들(지문)을 저장해 둔 시트들에 짝지음: 가장 닮은 쌍부터, 한 시트에는 그림 하나.
     * [scores] = 그림마다 시트별 닮은 정도. 반환: 그림 번호 → 시트 번호
     */
    fun assign(scores: List<DoubleArray>): Map<Int, Int> {
        val pairs = scores.flatMapIndexed { i, row -> row.mapIndexed { j, s -> Triple(i, j, s) } }
            .filter { it.third >= MATCH }.sortedByDescending { it.third }
        val out = linkedMapOf<Int, Int>()
        val used = mutableSetOf<Int>()
        for ((i, j, _) in pairs) if (i !in out && j !in used) { out[i] = j; used += j }
        return out
    }

    /** 시트 파일 이름: "제목 0003[MGTL]_시트2of5.jpg" (묶음이 여럿이면 "_묶음2_시트…") */
    fun fileName(title: String, code: Int, group: Int, groups: Int, index: Int, count: Int): String {
        val t = title.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), " ").trim().take(40).ifEmpty { "book" }
        val g = if (groups > 1) "_묶음${group + 1}" else ""
        return "$t ${AiZip.code(code)}${g}_시트${index + 1}of$count.jpg"
    }

    /** 이 앱이 만든(번역 전) 시트 이름인지 */
    fun isExportName(name: String) = Regex("""_시트\d+of\d+\.jpe?g$""", RegexOption.IGNORE_CASE).containsMatchIn(name)

    /** 시트를 보낼 때 함께 줄 지시문 */
    fun prompt(title: String, code: Int, sheets: Int, pages: Int, first: Int, last: Int, group: Int, groups: Int): String {
        val tag = AiZip.code(code)
        val body = AiZip.PROMPT_BODY
        val priority = body.substringAfter("## 0. 품질 우선순위").substringBefore("## 1. 입력과 출력")
        val rules = body.substringAfter("## 2. 번역 규칙").substringBefore("## 4. 작업 절차")
        val tips = body.substringAfter("## 5. 상황별 처리 요령").substringBefore("## 6. 보고 방식")
        return """
# 만화 번역·식질 작업 (이미지 시트)

첨부한 그림 ${sheets}장은 만화 「$title」 의 ${first}~${last}쪽(${pages}쪽)을 격자로 이어 붙인 "시트"다${if (groups > 1) " (전체 ${groups}묶음 중 ${group + 1}번째)" else ""}. 번역 코드 $tag.
칸 하나 = 만화 한 쪽. 칸 사이의 회색 줄은 칸 경계다. 순서는 왼쪽 위에서 오른쪽으로, 그다음 줄.

해 줄 일: 모든 칸의 글자를 자연스러운 한국어로 번역하고, 원래 그림 위에 직접 식질해서 시트 그림 ${sheets}장을 같은 순서로 돌려줘.

★ 반드시 지킬 것 (앱이 돌려받은 시트를 칸 자리대로 잘라 쪽마다 끼워 넣는다):
- 그림 크기(가로·세로 픽셀)와 비율을 원본 시트와 똑같이. 자르기·여백 추가·회전·크기 바꾸기 금지.
- 칸의 위치, 크기, 회색 경계 줄을 그대로. 칸을 옮기거나 합치거나 순서를 바꾸지 말 것.
- 글자가 칸 경계를 넘어 옆 칸으로 가면 안 된다. 칸 하나는 독립된 한 쪽이다.
- 시트마다 따로 저장해 돌려줘. 파일 이름은 원래 이름 그대로 (예 「… ${tag}_시트1of$sheets.jpg」). 품질 92 이상 JPEG 또는 PNG.
- 한 번에 다 못 하면 끝낸 시트까지만 주고, 내가 "계속" 이라고 하면 이어서.

## 품질 우선순위$priority
## 번역 규칙
$rules
## 상황별 요령
$tips
## 보고
- 짧게 한국어로. 돌려준 시트 수와 고친 결함만.
""".trim()
    }
}
