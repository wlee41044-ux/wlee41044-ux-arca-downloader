package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 텔레그램 백업: 텔레그램(+메가)에 올린 책들의 보관함 기록만 JSON 으로.
 * DB 버전과 상관없이 읽을 수 있게 필드를 직접 적음. 토큰·메가 세션 같은 비밀은 넣지 않음.
 */
object TgBackup {
    const val FILE_NAME = "arca-backup.json.gz"
    const val FORMAT = 1

    data class Img(
        val idx: Int,
        val fileName: String,
        val ref: String?,
        val size: Long,
        val uploadedAt: Long?,
        /** 번역본으로 바꾼 쪽이면 원래 파일 */
        val origRef: String? = null,
        val origSize: Long = 0,
    )

    data class Mark(val page: Int, val name: String, val createdAt: Long)

    data class Book(
        val postUrl: String,
        val title: String,
        val channel: String?,
        val accountEmail: String?,
        val folderId: String?,
        val location: String?,
        val imageCount: Int,
        val totalBytes: Long,
        val createdAt: Long,
        val lastViewedAt: Long?,
        val category: String?,
        /** 번역 제목을 넣기 전 원래 제목 */
        val origTitle: String? = null,
        /** 번역 코드 번호 (N[MGTL]) */
        val code: Int? = null,
        val images: List<Img>,
        val marks: List<Mark> = emptyList(),
    )

    data class Backup(val savedAt: Long, val categories: List<String>, val books: List<Book>)

    /** 채널에 고정된 백업 메시지 */
    data class Pinned(val messageId: Long, val fileId: String, val date: Long)

    fun encode(b: Backup): String = buildJsonObject {
        put("format", FORMAT)
        put("savedAt", b.savedAt)
        put("categories", buildJsonArray { b.categories.forEach { add(JsonPrimitive(it)) } })
        put("books", buildJsonArray {
            b.books.forEach { k ->
                add(buildJsonObject {
                    put("postUrl", k.postUrl); put("title", k.title); put("channel", k.channel)
                    put("accountEmail", k.accountEmail); put("folderId", k.folderId); put("location", k.location)
                    put("imageCount", k.imageCount); put("totalBytes", k.totalBytes); put("createdAt", k.createdAt)
                    put("lastViewedAt", k.lastViewedAt); put("category", k.category); put("origTitle", k.origTitle)
                    put("code", k.code)
                    put("images", buildJsonArray {
                        k.images.forEach { i ->
                            add(buildJsonObject {
                                put("idx", i.idx); put("fileName", i.fileName); put("ref", i.ref); put("size", i.size)
                                put("uploadedAt", i.uploadedAt)
                                if (i.origRef != null) { put("origRef", i.origRef); put("origSize", i.origSize) }
                            })
                        }
                    })
                    put("marks", buildJsonArray {
                        k.marks.forEach { m -> add(buildJsonObject { put("page", m.page); put("name", m.name); put("createdAt", m.createdAt) }) }
                    })
                })
            }
        })
    }.toString()

    fun decode(text: String): Backup {
        val o = Json.parseToJsonElement(text) as? JsonObject ?: throw IllegalArgumentException("백업 파일이 아니에요")
        if (o.int("format") == null) throw IllegalArgumentException("백업 파일이 아니에요")
        val cats = (o["categories"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val books = (o["books"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { k ->
            Book(
                postUrl = k.str("postUrl") ?: return@mapNotNull null,
                title = k.str("title") ?: "",
                channel = k.str("channel"),
                accountEmail = k.str("accountEmail"),
                folderId = k.str("folderId"),
                location = k.str("location"),
                imageCount = k.int("imageCount") ?: 0,
                totalBytes = k.long("totalBytes") ?: 0,
                createdAt = k.long("createdAt") ?: 0,
                lastViewedAt = k.long("lastViewedAt"),
                category = k.str("category"),
                origTitle = k.str("origTitle"),
                code = k.int("code"),
                images = (k["images"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { i ->
                    Img(
                        idx = i.int("idx") ?: return@mapNotNull null,
                        fileName = i.str("fileName") ?: return@mapNotNull null,
                        ref = i.str("ref"),
                        size = i.long("size") ?: 0,
                        uploadedAt = i.long("uploadedAt"),
                        origRef = i.str("origRef"),
                        origSize = i.long("origSize") ?: 0,
                    )
                },
                marks = (k["marks"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { m ->
                    Mark(m.int("page") ?: return@mapNotNull null, m.str("name") ?: "", m.long("createdAt") ?: 0)
                },
            )
        }
        return Backup(o.long("savedAt") ?: 0, cats, books)
    }

    /** getChat 결과에서 고정된 백업 파일 찾기 */
    fun pinned(chat: JsonElement): Pinned? {
        val msg = (chat as? JsonObject)?.get("pinned_message") as? JsonObject ?: return null
        val doc = msg["document"] as? JsonObject ?: return null
        if (doc.str("file_name") != FILE_NAME) return null
        val id = msg.long("message_id") ?: return null
        val fileId = doc.str("file_id") ?: return null
        return Pinned(id, fileId, (msg.long("edit_date") ?: msg.long("date") ?: 0) * 1000)
    }

    /** 이미 있는 책인지 비교하는 열쇠 (같은 글 주소 + 같은 저장 시각) */
    fun key(postUrl: String, createdAt: Long) = "$postUrl\n$createdAt"

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.contentOrNull
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
}
