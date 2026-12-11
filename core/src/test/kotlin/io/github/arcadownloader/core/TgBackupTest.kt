package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class TgBackupTest {
    @Test
    fun roundTrip() {
        val b = TgBackup.Backup(
            savedAt = 123L,
            categories = listOf("만화", "단편"),
            books = listOf(
                TgBackup.Book(
                    postUrl = "https://arca.live/b/x/1", title = "제목", channel = "x", accountEmail = null, folderId = null,
                    location = "https://t.me/c/1/2", imageCount = 2, totalBytes = 10, createdAt = 5, lastViewedAt = null,
                    category = "만화", origTitle = "原題", code = 3,
                    images = listOf(
                        TgBackup.Img(1, "001.jpg", "tg:10:abc", 4, 7, origRef = "tg:9:old", origSize = 3),
                        TgBackup.Img(2, "002.mp4", "mega:h:k:e", 6, null),
                    ),
                    marks = listOf(TgBackup.Mark(2, "여기", 8)),
                ),
            ),
        )
        assertEquals(b, TgBackup.decode(TgBackup.encode(b)))
    }

    @Test
    fun pinned() {
        val chat = Json.parseToJsonElement(
            """{"id":-100,"pinned_message":{"message_id":42,"date":100,"edit_date":200,"document":{"file_name":"arca-backup.json.gz","file_id":"F"}}}""",
        )
        assertEquals(TgBackup.Pinned(42, "F", 200_000), TgBackup.pinned(chat))
        val other = Json.parseToJsonElement("""{"id":-100,"pinned_message":{"message_id":1,"date":1,"document":{"file_name":"a.jpg","file_id":"F"}}}""")
        assertNull(TgBackup.pinned(other))
        assertNull(TgBackup.pinned(Json.parseToJsonElement("""{"id":-100}""")))
    }
}
