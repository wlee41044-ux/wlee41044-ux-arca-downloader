package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** GitHub Releases 의 최신 릴리스 정보 */
data class ReleaseInfo(
    val tag: String,
    val versionName: String,
    /** APK 파일 이름의 -b<번호> (= versionCode). 없으면 null */
    val buildNumber: Int?,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
    val pageUrl: String,
)

object Releases {
    private val json = Json { ignoreUnknownKeys = true }
    private val BUILD = Regex("""-b(\d+)\.apk$""", RegexOption.IGNORE_CASE)

    /** https://api.github.com/repos/{repo}/releases/latest 응답 파싱. APK 가 없으면 null */
    fun parseLatest(body: String): ReleaseInfo? {
        val obj = json.parseToJsonElement(body).jsonObject
        if (obj.bool("draft") == true) return null
        val tag = obj.str("tag_name") ?: return null
        val apk = obj["assets"]?.jsonArray
            ?.map { it.jsonObject }
            ?.filter { it.str("name")?.endsWith(".apk", ignoreCase = true) == true }
            // 같은 릴리스의 짤 스티커북 APK 는 앱 업데이트 대상이 아님
            ?.let { list -> list.firstOrNull { it.str("name")?.startsWith("arca-downloader", ignoreCase = true) == true } ?: list.firstOrNull { it.str("name")?.startsWith("zzal-", ignoreCase = true) != true } }
            ?: return null
        val name = apk.str("name")!!
        return ReleaseInfo(
            tag = tag,
            versionName = tag.removePrefix("v"),
            buildNumber = buildNumber(name),
            notes = obj.str("body").orEmpty().trim(),
            apkUrl = apk.str("browser_download_url") ?: return null,
            apkName = name,
            apkSize = apk["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0,
            pageUrl = obj.str("html_url").orEmpty(),
        )
    }

    fun buildNumber(apkName: String): Int? = BUILD.find(apkName)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * 새 버전인가?
     * APK 이름에 빌드 번호(versionCode)가 있으면 그걸로 비교 (덮어 설치 가능 여부와 같은 기준),
     * 없으면 버전 이름(1.2.3) 비교.
     */
    fun isNewer(release: ReleaseInfo, currentCode: Int, currentName: String): Boolean {
        release.buildNumber?.let { return it > currentCode }
        return compareVersions(release.versionName, currentName) > 0
    }

    /** "1.10.0" > "1.9.2". 숫자 아닌 꼬리(-dev 등)는 무시 */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val c = (pa.getOrElse(i) { 0 }).compareTo(pb.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    private fun JsonObject.str(key: String): String? = this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
    private fun JsonObject.bool(key: String): Boolean? = this[key]?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() }
}
