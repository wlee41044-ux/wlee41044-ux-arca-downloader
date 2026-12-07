package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramTest {
    @Test
    fun parseResults() {
        val ok = Telegram.parse("""{"ok":true,"result":[{"message_id":10},{"message_id":11}]}""") as TgResult.Ok
        assertEquals(listOf(10L, 11L), Telegram.messageIds(ok.result))
        assertEquals(TgResult.Wait(17), Telegram.parse("""{"ok":false,"error_code":429,"description":"Too Many Requests: retry after 17","parameters":{"retry_after":17}}"""))
        val err = Telegram.parse("""{"ok":false,"error_code":400,"description":"Bad Request: chat not found"}""") as TgResult.Error
        assertEquals(400, err.code)
        assertTrue(Telegram.parse("<html>") is TgResult.Error)
    }

    @Test
    fun findChannels() {
        val body = """{"ok":true,"result":[
          {"update_id":1,"my_chat_member":{"chat":{"id":-1005801682096,"title":"아카 다운로더 보관함","type":"channel"}}},
          {"update_id":2,"channel_post":{"message_id":3,"chat":{"id":-1005801682096,"title":"아카 다운로더 보관함","type":"channel"}}},
          {"update_id":3,"message":{"message_id":4,"chat":{"id":123,"type":"private"}}}]}"""
        val r = Telegram.parse(body) as TgResult.Ok
        assertEquals(listOf(TgChat(-1005801682096, "아카 다운로더 보관함")), Telegram.channels(r.result))
    }

    @Test
    fun linksAndCaptions() {
        assertEquals("https://t.me/c/5801682096/42", Telegram.messageLink(-1005801682096, 42))
        assertEquals("제목\nhttps://arca.live/b/x/1\n(2/3)", Telegram.caption("제목", "https://arca.live/b/x/1", 2, 3))
        assertEquals("제목\nu", Telegram.caption("제목", "u", 1, 1))
        assertTrue(Telegram.caption("가".repeat(2000), "u", 1, 1).length <= 1024)
        assertEquals(35_000L, Telegram.pauseAfter(10))
        assertEquals(3_500L, Telegram.pauseAfter(1))
    }

    @Test
    fun documentsAndRefs() {
        val body = """{"ok":true,"result":[
          {"message_id":7,"document":{"file_id":"AAA","file_name":"001.jpg"}},
          {"message_id":8,"video":{"file_id":"BBB"}},
          {"message_id":9}]}"""
        val r = Telegram.parse(body) as TgResult.Ok
        assertEquals(listOf(7L to "AAA", 8L to "BBB", 9L to null), Telegram.documents(r.result))
        assertEquals("p/1.jpg", Telegram.filePath(Telegram.parse("""{"ok":true,"result":{"file_id":"A","file_path":"p/1.jpg"}}""").let { (it as TgResult.Ok).result }))
        assertEquals(7L to "AAA", Telegram.parseRef("tg:7:AAA"))
        assertEquals(7L to null, Telegram.parseRef("tg:7"))
        assertEquals(null, Telegram.parseRef("mega:x"))
    }

    @Test
    fun groupsKeepEachRequestUnderLimit() {
        val mb = 1024L * 1024
        // 8MB 사진 27장 → 45MB 이하로 5장씩
        val big = List(27) { 8 * mb }
        val g = Telegram.groups(big, { it })
        assertTrue(g.all { grp -> grp.sum() <= Telegram.REQUEST_LIMIT && grp.size <= Telegram.GROUP })
        assertEquals(27, g.sumOf { it.size })
        assertEquals(listOf(5, 5, 5, 5, 5, 2), g.map { it.size })
        // 작은 사진은 10장씩
        assertEquals(listOf(10, 10, 5), Telegram.groups(List(25) { mb }, { it }).map { it.size })
        // 혼자 한도를 넘는 파일은 혼자
        assertEquals(listOf(1, 1, 1), Telegram.groups(listOf(mb, 48 * mb, mb), { it }).map { it.size })
    }
}
