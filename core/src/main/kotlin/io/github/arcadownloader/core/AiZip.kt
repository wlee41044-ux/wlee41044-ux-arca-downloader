package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 다른 AI 앱으로 번역: 책 쪽들 + 작업 지시서(프롬프트)를 ZIP 으로 내보내고,
 * AI 가 번역·식자해 돌려준 ZIP 을 다시 받아 쪽을 맞춤.
 * 쪽 파일 이름 = p001.jpg … (책 안 순서, 영상 제외). manifest.json 에 쪽 이름 → 쪽 ID.
 */
object AiZip {
    const val PROMPT_FILE = "PROMPT_번역지시서.txt"
    const val MANIFEST = "manifest.json"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic")

    /** 1 부터 세는 쪽 번호 → 파일 이름 */
    fun pageName(no: Int, originalName: String): String {
        val ext = originalName.substringAfterLast('.', "jpg").lowercase().takeIf { it.length in 2..5 } ?: "jpg"
        return "p%03d.%s".format(no, ext)
    }

    fun isImage(name: String) = name.substringAfterLast('.', "").lowercase() in IMAGE_EXT

    /** 돌려받은 파일 이름에서 쪽 번호: p012.png, p012_ko.jpg, 폴더/p12.webp → 12. 없으면 이름의 첫 숫자 */
    fun pageNo(entryName: String): Int? {
        val base = entryName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        Regex("""(?i)(?:^|[^a-z])p(\d{1,4})(?!\d)""").find(base)?.let { return it.groupValues[1].toInt().takeIf { n -> n > 0 } }
        return Regex("""\d{1,4}""").find(base)?.value?.toInt()?.takeIf { it > 0 }
    }

    /** 몇 쪽씩 나눌지 → 0부터 세는 쪽 범위들 (0 = 나누지 않음) */
    fun chunks(total: Int, size: Int): List<IntRange> {
        if (total <= 0) return emptyList()
        if (size <= 0 || size >= total) return listOf(0 until total)
        return (0 until total step size).map { it until minOf(it + size, total) }
    }

    /** [crcs] = 쪽 이름 → 원본 CRC32 (돌려받은 ZIP 에서 번역 안 된(원본 그대로인) 쪽을 가려내려고) */
    fun manifest(archiveId: Long, title: String, pages: Map<String, Long>, crcs: Map<String, Long> = emptyMap()): String = buildJsonObject {
        put("app", "arca-downloader")
        put("archive", archiveId)
        put("title", title)
        put("pages", buildJsonObject { for ((k, v) in pages) put(k, v) })
        if (crcs.isNotEmpty()) put("crc", buildJsonObject { for ((k, v) in crcs) put(k, v) })
    }.toString()

    data class Manifest(val archiveId: Long, val title: String, val pages: Map<Int, Long>, val crcs: Map<Int, Long> = emptyMap())

    fun parseManifest(text: String): Manifest? = runCatching {
        val o = json.parseToJsonElement(text).jsonObject
        val id = o["archive"]!!.jsonPrimitive.longOrNull!!
        val pages = (o["pages"] as? JsonObject)?.mapNotNull { (k, v) ->
            val no = pageNo(k) ?: return@mapNotNull null
            v.jsonPrimitive.longOrNull?.let { no to it }
        }?.toMap().orEmpty()
        val crcs = (o["crc"] as? JsonObject)?.mapNotNull { (k, v) ->
            val no = pageNo(k) ?: return@mapNotNull null
            v.jsonPrimitive.longOrNull?.let { no to it }
        }?.toMap().orEmpty()
        Manifest(id, o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), pages, crcs)
    }.getOrNull()

    /** 책마다 붙는 번역 코드: 몇 번째로 번역 맡긴 책인지(4자리) + [MGTL] (예 "0003[MGTL]") */
    fun code(n: Int) = "%04d[MGTL]".format(n)

    /** 이름에서 번역 코드 번호. AI 앱이 괄호를 바꾸거나 빼도 찾음: 3[MGTL], 3(MGTL), 3_MGTL_, 3 MGTL, 3【mgtl】 */
    fun codeOf(name: String): Int? =
        Regex("""(?i)(?<![0-9])(\d{1,6})\s*[\[(（【{<_\- ]?\s*MGTL(?![a-z])""").find(name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

    /** AI 가 돌려줄 ZIP 이름: 한국어로 번역한 제목 + 공백 + 코드 (예 "고양이의 하루 3[MGTL].zip") */
    fun doneName(koreanTitle: String, code: Int) = "${koreanTitle.trim()} ${code(code)}.zip"

    /** 돌려받은 ZIP 이름인지: 코드가 있고 이 앱이 만든 이름이 아니거나, 예전 규칙 "…_번역완료.zip" (뒤에 _2, " (1)" 가능) */
    fun isDoneName(name: String) = (codeOf(name) != null && !isExportName(name)) ||
        Regex("""_번역완료(_\d+)?( ?\(\d+\))?\.zip$""", RegexOption.IGNORE_CASE).containsMatchIn(name)

    /** 이 앱이 만든(번역 전) ZIP 이름인지: "…_번역용.zip", "…_번역용_2of3.zip" (뒤에 _id 가 붙을 수 있음) */
    fun isExportName(name: String) = Regex("""_번역용(_\d+of\d+)?(_\d+)?\.zip$""").containsMatchIn(name)

    /** 파일 이름에서 책 제목 부분 (manifest 가 없을 때 책 찾기용) */
    fun titleOf(zipName: String): String =
        zipName.substringBeforeLast('.').replace(Regex("""_번역(용|완료).*$"""), "")
            .replace(Regex("""(?i)\s*(?<![0-9])\d{1,6}\s*[\[(（【{<_\- ]?\s*MGTL(?![a-z])[\])）】}>_]?.*$"""), "").replace(Regex("""(?i)[_ -]*(ko|kr|korean|translated|번역본?)$"""), "").trim()

    /** 묶음 ZIP 이름 (파일 이름에 못 쓰는 글자는 뺌) */
    fun zipName(title: String, part: Int, parts: Int, code: Int? = null): String {
        val t = title.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), " ").trim().take(40).ifEmpty { "book" } +
            (code?.let { " " + code(it) } ?: "")
        return if (parts > 1) "${t}_번역용_${part}of$parts.zip" else "${t}_번역용.zip"
    }

    /** 작업 지시서 (사용자가 다듬은 판, 0.0.123 — 가독성 우선·원문 완전 제거·굳이 안 할 역식 금지). 맨 위에 이 묶음의 책·쪽 정보 */
    fun prompt(title: String, count: Int, first: Int, last: Int, part: Int, parts: Int, code: Int): String {
        val range = "p%03d ~ p%03d".format(first, last)
        val tag = code(code)
        val out = "(제목을 한국어로 번역한 것) $tag.zip"
        val head = "이 ZIP: 만화 「$title」 의 쪽 그림 ${count}장($range)" + (if (parts > 1) " (전체 ${parts}묶음 중 ${part}번째)" else "") + " · 번역 코드 $tag\n" +
            "★ 돌려줄 ZIP 파일 이름은 반드시 「제목을 한국어로 번역한 것 + 공백 + $tag + .zip」. 예: 원제가 「猫の一日」 이면 「고양이의 하루 $tag.zip」. 앞자리 0 도 그대로. " +
            "코드 「$tag」 는 숫자·대괄호·대문자까지 글자 하나 바꾸지 말 것 — 앱이 이 코드로 책을 찾아 자동 적용한다. 파일 이름에 못 쓰는 글자(\\ / : * ? \" < > |)는 빼라.\n" +
            "(English summary: translate every page of this comic into natural Korean and re-letter it by inpainting and redrawing the art — no pasted boxes — keep file names and image size, return one ZIP.)\n\n"
        return head + PROMPT_BODY.replace("p001.jpg ~ pNNN.jpg", "%s (.jpg 등 원래 확장자 그대로)".format(range))
            .replace("- 출력: 완성된 ZIP 딱 1개.", "- 출력: 완성된 ZIP 딱 1개. 파일 이름은 「$out」. 나눠서 줄 때는 「… ${tag}_1.zip」, 「… ${tag}_2.zip」 처럼 코드 뒤에 번호만 붙인다.")
    }

    internal val PROMPT_BODY = """
# 만화 번역·식질 작업 프롬프트

너는 만화 번역·식질(타입세팅) 전문 에이전트다. 이 ZIP 의 만화 이미지를 처음부터 끝까지 읽고, 전 페이지의 모든 텍스트를 자연스러운 한국어로 번역한 뒤, 원본 그림 위에 직접 식질해서 완성본 ZIP 을 돌려줘.

## 0. 품질 우선순위 (충돌하면 이 순서대로 판단한다)

1. **가독성** — 글자가 너무 작아서 안 보이면 실패다. 말풍선을 적당히 꽉 채우는 큰 글자를 우선한다.
2. **원문 완전 제거** — 원문이 안 지워지고 한국어와 같이 보이면 실패다.
3. **말풍선 안쪽 유지** — 밖으로 나가거나 테두리에 닿으면 안 된다. 단, 여백·중앙 정렬 때문에 글자를 줄이지는 않는다.
4. **중앙 배치** — 되도록 말풍선 중앙에 두되, 크기를 희생해서까지 정확히 맞추지는 않는다.
5. **자연스러움** — 짜치는 직역·효과음, 굳이 안 해도 될 역식은 하지 않는다.

## 1. 입력과 출력

- 입력: 페이지 이미지들(p001.jpg ~ pNNN.jpg), manifest.json, 이 지시서가 들어 있는 ZIP.
- 출력: 완성된 ZIP 딱 1개.
  - 파일명은 원본과 동일하게 p001.jpg ~ pNNN.jpg (앱이 파일명으로 페이지를 매칭한다).
  - manifest.json 은 원본 그대로 동봉한다.
  - translation.txt 를 동봉한다: 페이지별로 "원문 → 번역"을 빠짐없이 적는다.
  - ZIP 안 파일들의 수정 시각은 페이지 순서대로 1분 간격으로 증가하게 맞춰라. 날짜순 정렬 시 페이지 순서대로 보여야 한다.
  - 이미지의 픽셀 크기와 가로세로 비율은 원본과 정확히 동일하게 유지한다. JPEG 품질 92 이상.
- 한 번에 다 못 끝내면, 완성된 페이지까지만 ZIP 으로 주고 나머지는 내가 "계속"이라고 하면 이어서 한다. 페이지를 누락하지 마라.

## 2. 번역 규칙

- 대사, 생각, 나레이션, 효과음, 간판, 메모, 휴대폰 화면 등 내용 전달에 필요한 텍스트를 번역한다. 이미 한국어인 텍스트는 그대로 둔다.
- **굳이 번역하지 않아도 될 것은 원본 유지한다**: 로고성 마크, R18 표시, 작가 서명·URL·이메일·핸들, 옷 프린트·엠블럼, 시계 숫자, 판독 불가한 장식용 의사문자. 억지로 번역해서 그림을 망가뜨리지 마라. 유지한 항목은 보고에 적는다.
- 직역이 아니라 한국 만화에서 실제로 쓰는 자연스러운 말투로 옮긴다. 번역 전에 전 페이지를 먼저 읽고 화자, 인물 관계, 분위기를 파악한 뒤 시작한다.
- 캐릭터별 말투(반말/존댓말, 거친/부드러운 어조)를 처음 정하면 끝까지 일관되게 유지한다. 주요 인물의 텍스트 색이 원본에서 구분돼 있으면(인물마다 다른 색) 그 색을 그대로 따라간다.
- 호칭 변환: ~상 → ~씨 또는 생략, ~군·~짱 → 생략 또는 자연스러운 호칭, 센빠이 → 선배, 센세 → 선생님, 오니짱 → 화자에 따라 오빠/형. 인명·지명은 한글로만 표기하고 표기를 통일한다.
- 대사는 말풍선에 들어갈 만큼 짧게 다듬는다. 단, 짧게 다듬는 목적은 **큰 글자가 들어가게 하기 위해서**다. 원문의 …, !, ?!, ~ 같은 기호와 감탄사·웃음소리의 뉘앙스는 살린다 (예: えっ → 엇, はぁ → 하아, ふふ → 후후).
- 효과음은 같은 위치에 한국어로 다시 그린다. **짜치는 직역 효과음 금지**: 일본어 장음 기호(ー)를 한국어에 섞지 말고(예: 「와ー이」 금지 → 「와아!」), 한국 만화에서 실제로 쓰는 표현으로 바꾼다. 변환 예: ドドド → 두두두, ゴゴゴ → 고고고, バン → 쾅, ドン → 쿵, ザワザワ → 웅성웅성, シーン → 정적…, ギュッ → 꽉, ドキドキ → 두근두근, タタタタ → 타닥타닥, BOOM → 쾅, RING → 따르릉. 자연스러운 한국어가 안 떠오르거나 지우면 그림이 망가지는 큰 효과음은 원본을 유지하고, 그 판단을 보고에 적는다.
- 이미지 안에 주석, 괄호 설명, 원문 병기를 절대 넣지 않는다.

## 3. 식질 규칙 (가장 중요)

- 원본 말풍선을 살리는 인페인팅 방식만 쓴다. 글자만 지우고, 지운 자리는 배경·선·스크린톤·그라데이션·속도선·말풍선 테두리가 자연스럽게 이어지게 복원한 뒤, 원본 말풍선 안에 한국어를 쓴다.
- 절대 금지: 흰 사각형이나 말풍선 모양 스티커로 원문을 덮기, 반투명 박스, 모자이크, 텍스트박스 흔적이 보이는 작업.
- 한국어는 말풍선 중앙 쪽에, 굵은 한글 고딕(만화체)으로 쓴다. 감정이 강한 대사는 더 굵거나 손글씨 계열을 쓸 수 있다. 원문의 글자 색과 외곽선을 따른다. 가로쓰기, 한국어 어절 단위 줄바꿈(단어 중간에서 끊지 않는다), 줄 길이는 말풍선 모양에 맞춘다.
- 텍스트가 말풍선 밖으로 나가거나 테두리에 닿으면 안 된다. 단, 해결 순서는 ①줄바꿈 변경 ②번역을 짧게 다듬기 ③폰트 축소 순이다. 폰트 축소는 마지막 수단이다.

### 말풍선 안 배치·크기 규칙 (엄격 — 지키지 않은 페이지는 다시 렌더링)
1. 말풍선마다 **내부 마스크**(테두리 안쪽의 흰/채워진 영역)를 구한다. 원래 글자가 있던 자리나 텍스트 검출 박스는 배치 기준이 아니다 — 원문은 말풍선 한쪽에 치우쳐 있는 경우가 많다.
2. 배치 중심 = **내부 마스크의 중심**(무게중심, 꼬리 부분은 제외). 글 덩어리의 가운데를 되도록 이 점에 맞춘다(가로·세로 모두). 단, 중앙을 정확히 맞추려고 글자를 줄이지는 않는다.
3. **글자 크기 우선**: 원본 글자 크기와 비슷하게, 말풍선 내부 폭의 **70~85%를 채우는 크기**를 목표로 한다. 여백은 테두리에 닿지 않을 만큼만 최소로 확보한다(글자 높이의 15~25% 정도). 과한 여백(예: 짧은 변의 12% 고정) 때문에 글자를 줄이는 것은 금지다.
4. 같은 페이지의 다른 대사와 크기가 너무 다르지 않게(보통 최대 1.5배 차이). 원본 글자 높이의 80% 미만으로 떨어지는 말풍선이 있으면 줄바꿈·번역 단축으로 다시 시도하고, 그래도 작으면 그 페이지를 보고에 적는다.
5. 타원 말풍선이면 줄마다 그 높이에서의 타원 폭 안에서만 쓴다(가운데 줄은 넓게, 위·아래 줄은 좁게). 각 줄의 상단·중단·하단에서 폭을 모두 검사해 곡선 테두리에 닿는 배치를 막는다.
6. 렌더링 후 검사: 한국어 글자가 모두 말풍선 안에 있고 테두리에 닿지 않는지, 글 덩어리가 말풍선에 비해 너무 작게 몰려 있지 않은지 확인한다. 어긋난 말풍선은 고쳐서 다시 그린다.
7. 한 말풍선에는 그 말풍선의 대사만. 다른 말풍선·나레이션 박스·그림 위로 걸치게 쓰지 않는다. 대사가 어느 말풍선 것인지 헷갈리면 원문이 있던 말풍선을 따른다.
- 효과음은 원본과 비슷한 크기, 기울기, 색, 외곽선, 질감, 원근, 움직임의 느낌으로 같은 자리에 다시 그린다. 캐릭터나 사물과의 앞뒤 겹침 순서도 원본대로 유지한다.
- 간판·메모·화면 속 글자는 그 사물의 원근에 맞춰 기울여 넣는다.
- 텍스트와 무관한 그림, 표정, 색, 구도는 바꾸지 않는다.

### 원문 제거 규칙 (잔존·겹침 금지)
- 원문 제거 마스크는 글자 획보다 **넓게** 잡는다. 굵고 큰 글자가 성분 필터에서 제외돼 남는 일이 없게 기준을 완화한다. 흰 외곽선이 있는 글자는 외곽선까지 포함한다.
- 특히 놓치기 쉬운 곳: 말풍선 안 세로 대사, 말풍선 연결 부위, 이중 로브의 빈 쪽, 나레이션 박스의 다른 열, 효과음 옆 작은 글자, 배경 작은 대사, 페이지 귀퉁이, 하단 푸터.
- **원문과 한국어가 같이 보이거나 겹치면 불합격**이다. 지운 뒤에는 그 부위를 크롭해서 원본과 대조하고, 남았으면 마스크를 넓혀 다시 지우고 한국어를 다시 그린다.
- 말풍선 테두리는 지우지 않는다. 재도색 마스크는 테두리 안쪽으로 침식하고, 테두리 성분은 글자 제거 마스크에서 제외한다.

## 4. 작업 절차

1. 전 페이지를 눈으로 읽어 스토리, 화자, 말투를 확정한다. 가능/불가 판단이 필요하면 초반만 보지 말고 후반·외전·후기까지 다 본 뒤 판단한다.
2. 텍스트 검출(Comic Text Detector 등)과 OCR 로 전 페이지의 텍스트 블록 위치를 잡는다. 단, 검출 박스는 대사를 줄 단위로 쪼개는 경향이 있으니 말풍선 단위로 직접 묶고, 스타일 폰트·효과음·작은 글씨는 OCR 을 믿지 말고 눈으로 읽어 확정한다.
3. 페이지 데이터를 만들어 렌더링한다: 말풍선 내부 마스크를 검출해 내부를 균일하게 다시 칠하고 테두리를 보존한 뒤, 말풍선 형태(줄마다 쓸 수 있는 너비)에 맞춰 텍스트를 배치하는 방식을 기본으로 한다.
4. 렌더링 후 전 페이지를 원본과 1:1 로 대조 검수한다. **컨택트 시트만으로 끝내지 않는다.** 밀집·의심 구간은 원본 해상도 크롭으로 확인한다. 아래 체크리스트의 결함이 있으면 해당 페이지만 고쳐서 다시 렌더링하고, 고친 부위를 다시 크롭해 재검수한다.
5. 완성 ZIP을 다시 열어 전 페이지 디코딩, 0바이트 없음, 픽셀 크기 원본 일치, manifest 동일성을 확인한 뒤에만 완성이라고 말한다.

검수 체크리스트:
- [ ] 남은 원문(영어/일본어/중국어) 글자가 없는가 — 말풍선 안 세로 대사, 연결 부위, 이중 로브 빈 쪽, 나레이션 박스 다른 열, 효과음 옆, 페이지 귀퉁이, 작은 배경 대사
- [ ] 원문과 한국어가 같이 보이거나 겹치는 곳이 없는가
- [ ] 유령 글자(지우다 남은 희미한 원문 획)가 없는가
- [ ] 한국어 텍스트가 말풍선을 넘거나 테두리에 닿지 않았는가
- [ ] 글자가 너무 작아서 안 보이는 말풍선이 없는가 — 말풍선을 적당히 꽉 채우는가, 원본 글자 크기와 비슷한가
- [ ] 모든 대사가 자기 말풍선의 가운데 쪽에 있는가 (크기를 희생해서 맞춘 것은 아닌가)
- [ ] 엉뚱한 말풍선·박스에 들어간 대사가 없는가, 빈 말풍선 옆 배경에 한국어만 있는 곳은 없는가
- [ ] 짜치는 효과음 번역이 없는가, 일본어 장음 기호(ー)가 섞이지 않았는가
- [ ] 굳이 안 해도 될 역식(로고·프린트·서명 등)을 억지로 해서 그림을 망가뜨리지 않았는가
- [ ] 말풍선 테두리가 끊기거나 뭉개지지 않았는가
- [ ] 흰 얼룩, 네모 패치, 인페인팅 번짐이 없는가
- [ ] 말풍선 안·옆의 작은 캐릭터 얼굴(치비)이 지워지거나 덮이지 않았는가
- [ ] 페이지 하단 푸터(제목/페이지 번호)가 그림 위에서도 깨끗한가

## 5. 상황별 처리 요령 (실패하기 쉬운 지점)

- 연결된 이중 말풍선(로브가 2개 붙은 말풍선): 한쪽 로브가 비고 글자가 다른 쪽에 몰리지 않게 한다. 로브마다 나눠 넣거나, 하나의 아이템으로 합쳐 균형 있게 배치한다. 로브마다 박스를 겹치지 않게 나눠 잡으면 마스크 검출도 로브 단위로 된다.
- 좁고 긴 말풍선: 단어 중간 줄바꿈을 피하고, 번역을 짧게 다듬어 큰 글자가 들어가게 한다. 여백을 줄여서라도 글자 크기를 지킨다.
- 말풍선 안에 작은 얼굴(치비)이 있는 경우: 내부 전체를 다시 칠하면 얼굴이 사라진다. 글자 모양 성분만 골라 지우는 글리프 단위 인페인팅을 쓴다. 단, 테두리나 긴 선은 지우지 않도록, 박스 가장자리에 닿은 긴 성분은 제외한다.
- 계단식으로 어긋난 나레이션 박스: 박스 내부를 여백(inset)만큼만 다시 칠해 테두리를 남긴다. 다른 열에 남은 원문을 반드시 확인한다. 두 박스가 만나는 계단 부분에서 텍스트가 겹치기 쉬우니 배치를 나눠 잡는다. 글자는 박스를 채울 만큼 크게, 원문 수준 크기를 목표로 한다.
- 그림 위에 있는 푸터/페이지 번호: 채도 높은 피부나 그림까지 지우지 않도록 어두운 글리프만 지운다(밝기 기준 마스크). 긴 윤곽선 성분은 제외한다.
- 그림 위 효과음: 마스크는 글자 픽셀을 중심으로 잡되 외곽선·헤일로까지 포함한다. 박스 전체를 인페인팅하면 배경이 얼룩진다. 흰 외곽선이 있는 글자는 채색 글자를 팽창시킨 범위 안에서만 밝은 픽셀을 포함시킨다. 마스크가 너무 좁으면 원문 획이 유령처럼 남으니, 지운 뒤 크롭으로 확인한다.
- 표지 타이틀: 배경이 그림이라 넓은 마스크는 금지. 같은 그림의 무자(無字) 버전이 있으면 두 이미지의 차이(diff)가 곧 정확한 글자 마스크가 된다. 없을 경우 글자 픽셀만 타이트하게 잡아 LaMa 인페인팅하고, 원본의 반투명·기울기·외곽선 느낌을 살려 한국어를 다시 그린다. 로고성 마크와 R18 표시는 그대로 둔다.
- 설정 페이지·주의문·후기 같은 평문 페이지: 흰 배경에서 어둡거나 채도 높은 글리프만 지우고 흰색으로 채운다. 줄바꿈을 다시 계산해 박스·페이지를 적당히 채우는 크기로 쓴다. 원본 불릿(■)이 박스 밖에 걸쳐 있으면 이중으로 찍히니 박스 경계를 확인하고, 박스가 글자 줄보다 좁으면 아랫줄 유령 글자가 남으니 줄 끝까지 박스를 넉넉히 잡는다.
- 인물 고유 텍스트 색: 렌더링 전에 원본 박스에서 글자 색을 샘플링한다. 단, 박스에 배경 그림이 섞여 있으면 잘못 샘플링되니(예: 나뭇잎 색) 그럴 땐 색을 직접 지정한다.
- 폰트: 대사는 Pretendard Bold 또는 Noto Sans CJK Bold, 효과음과 큰 타이틀은 Black Han Sans 같은 굵은 표시용 폰트.
- 검출 실패 시 폴백: 말풍선 검출이 실패한 아이템은 반드시 검수에서 따로 확인한다. 사각형 박스 중심에 과도한 폭으로 쓰는 폴백은 말풍선 밖으로 나가기 쉬우니 타원 내접 배치를 쓴다. 품질이 떨어지는 인페인팅 폴백(Telea 단독 등)을 썼으면 해당 페이지를 보고에 명시한다.
- 여러 권을 병렬로 작업할 때: 번역·검수는 병렬로 해도 되지만, 무거운 인페인팅(LaMa)은 한 번에 하나씩 순서대로 돌려 품질 저하를 막는다.

## 6. 보고 방식

- 짧고 직접적으로, 한국어로 보고한다. 설명보다 결과와 검수 확인을 먼저 말한다.
- 완성 시: 총 페이지 수, 검수에서 발견해 고친 결함(페이지별로), 원본 유지한 항목, 폴백을 쓴 페이지, 남은 결함을 솔직히, ZIP 파일명을 알려준다.
- 검수 항목별로 결과를 적는다: 원문 잔존 / 한국어와 겹침 / 글자 크기·가독성 / 말풍선 넘침·중앙 배치 / 효과음 자연스러움 / 굳이 안 해도 될 역식 여부.
- 실제로 확인하지 않은 것을 완료했다고 말하지 않는다. 확인한 범위와 확인하지 않은 범위를 구분해서 말한다.
""".trim()
}
