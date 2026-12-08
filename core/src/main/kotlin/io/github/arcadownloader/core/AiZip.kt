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

    fun manifest(archiveId: Long, title: String, pages: Map<String, Long>): String = buildJsonObject {
        put("app", "arca-downloader")
        put("archive", archiveId)
        put("title", title)
        put("pages", buildJsonObject { for ((k, v) in pages) put(k, v) })
    }.toString()

    data class Manifest(val archiveId: Long, val title: String, val pages: Map<Int, Long>)

    fun parseManifest(text: String): Manifest? = runCatching {
        val o = json.parseToJsonElement(text).jsonObject
        val id = o["archive"]!!.jsonPrimitive.longOrNull!!
        val pages = (o["pages"] as? JsonObject)?.mapNotNull { (k, v) ->
            val no = pageNo(k) ?: return@mapNotNull null
            v.jsonPrimitive.longOrNull?.let { no to it }
        }?.toMap().orEmpty()
        Manifest(id, o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), pages)
    }.getOrNull()

    /** 묶음 ZIP 이름 (파일 이름에 못 쓰는 글자는 뺌) */
    fun zipName(title: String, part: Int, parts: Int): String {
        val t = title.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), " ").trim().take(40).ifEmpty { "book" }
        return if (parts > 1) "${t}_번역용_${part}of$parts.zip" else "${t}_번역용.zip"
    }

    /** 작업 지시서 */
    fun prompt(title: String, count: Int, first: Int, last: Int, part: Int, parts: Int): String = """
# 만화 번역·식자 작업 지시서

이 ZIP 에는 만화 「$title」 의 쪽 그림 ${count}장(p%03d ~ p%03d)이 들어 있습니다.${if (parts > 1) " (전체 ${parts}묶음 중 ${part}번째)" else ""}
(English summary: translate every page of this comic into natural Korean and re-letter it by actually redrawing the art — no pasted boxes — keep file names and image size, return one ZIP.)

## 할 일
모든 쪽의 모든 글자(대사·생각·해설·효과음·간판 등)를 자연스러운 한국어로 번역하고, 그림 위에 직접 다시 그려서(식자) 한국판 만화처럼 만들어 주세요.

## 식자 방법 (가장 중요)
1. 원래 글자를 지운 자리는 **글자에 가려졌던 그림(배경, 선, 스크린톤, 그라데이션, 집중선, 말풍선 테두리)을 주변과 자연스럽게 이어지도록 다시 그려서** 채웁니다.
   - 흰 네모, 말풍선 모양 스티커, 반투명 상자, 모자이크를 덮어 가리는 방식은 절대 쓰지 마세요.
2. **대사**: 말풍선 안 가운데에, 말풍선 크기에 맞는 큰 글씨로. 한국 만화 대사용 글꼴 느낌(굵은 고딕, 감정이 큰 대사는 더 굵거나 손글씨), 원래 글자색·외곽선을 따름. 가로쓰기, 어절(띄어쓰기) 단위 줄바꿈, 말풍선 모양에 맞춰 줄 길이를 조절.
3. **효과음(의성어·의태어)**: 이것도 번역합니다. 원래 효과음을 지우고 배경을 복원한 뒤, 같은 자리에 **같은 크기·기울기·색·외곽선·질감·원근·움직임 느낌으로 손으로 그린 한국어 레터링**을 그려 넣습니다.
   - 예: ドドド → 두두두, ゴゴゴ → 고고고, バン → 쾅, ドン → 쿵, ザワザワ → 웅성웅성, シーン → 정적…, ギュッ → 꽉, ドキドキ → 두근두근, BOOM → 쾅.
   - 인물이나 물체에 겹친 효과음은 겹친 순서(앞/뒤)를 지켜서 그립니다.
4. 간판·쪽지·휴대폰 화면 등 내용에 필요한 글자도 같은 방식으로 그 물체의 원근에 맞춰 그립니다.
5. 글자와 관계없는 부분(인물, 표정, 색, 구도)은 바꾸지 마세요. **그림 크기(가로×세로 픽셀)와 비율은 원본과 똑같이** 유지합니다.

## 번역 방법
- 한국 만화 번역가처럼: 직역이 아니라 장면과 감정에 맞는 자연스러운 우리말. 먼저 모든 쪽을 다 읽고 누가 누구에게 말하는지, 관계와 분위기를 파악한 뒤 번역하세요.
- 인물마다 말투(반말/존댓말, 성격, 사투리 느낌)를 처음부터 끝까지 일정하게.
- 호칭: ~상 → ~씨 또는 생략, ~군·~짱 → 생략하거나 자연스러운 애칭, 센빠이 → 선배, 센세 → 선생님, 오니짱 → 오빠/형(말하는 사람에 따라).
- 이름·지명은 한글 표기로(로마자 금지), 같은 이름은 항상 같은 표기로.
- 말풍선에 들어가게 원문만큼 짧게. "…", "!", "?!", "~" 는 원문처럼. 감탄사·웃음소리는 우리말로(えっ → 엇, はぁ → 하아, ふふ → 후후).
- 번역문에 주석·괄호 설명·원문 병기 금지. 이미 한국어인 글자는 그대로 둡니다.

## 돌려줄 것
- 번역·식자한 그림을 원래와 **똑같은 파일 이름**(p%03d.jpg …)으로 저장해서 **ZIP 파일 하나**로 묶어 보내 주세요. 파일 이름이 같아야 앱이 쪽을 맞춥니다.
- 한 번에 다 못 하면 끝낸 쪽까지 ZIP 으로 주고, "계속" 이라고 하면 이어서 해 주세요. 빠뜨리는 쪽이 없게 해 주세요.
- 가능하면 ZIP 안에 translation.txt (쪽마다 "원문 → 번역" 목록)도 넣어 주세요.
- $MANIFEST 은 앱이 쓰는 파일이니 그대로 다시 넣어 주세요.
""".trimIndent().replaceFirst("p%03d ~ p%03d", "p%03d ~ p%03d".format(first, last)).replace("p%03d.jpg", "p%03d.jpg".format(first))
}
