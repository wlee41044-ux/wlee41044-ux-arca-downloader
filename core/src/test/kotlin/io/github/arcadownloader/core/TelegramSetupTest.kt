package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TelegramSetupTest {
    @Test
    fun adminChannels() {
        val u = Json.parseToJsonElement(
            """[
            {"my_chat_member":{"chat":{"id":-1001,"type":"channel","title":"A"},"new_chat_member":{"status":"administrator"}}},
            {"my_chat_member":{"chat":{"id":-1002,"type":"channel","title":"B"},"new_chat_member":{"status":"administrator"}}},
            {"my_chat_member":{"chat":{"id":-1001,"type":"channel","title":"A"},"new_chat_member":{"status":"left"}}},
            {"my_chat_member":{"chat":{"id":5,"type":"private"},"new_chat_member":{"status":"member"}}},
            {"channel_post":{"chat":{"id":-1003,"type":"channel","title":"C"}}}
            ]""",
        )
        assertEquals(listOf(TgChat(-1002, "B")), Telegram.adminChannels(u))
    }

    @Test
    fun token() {
        val t = "123456789:AAH" + "x".repeat(32)
        assertEquals(t, Telegram.findToken("Use this token to access the HTTP API:\n$t\nKeep it secure"))
        assertNull(Telegram.findToken("12345:short"))
        assertEquals("https://t.me/my_bot?startchannel&admin=post_messages+edit_messages+delete_messages", Telegram.addToChannelLink("my_bot"))
        assertEquals("https://t.me/BotFather?text=%2Fnewbot", Telegram.botFatherLink("/newbot"))
        assertEquals("https://t.me/BotFather?text=%EC%95%84%EC%B9%B4%20%EC%A0%80%EC%9E%A5%EC%86%8C", Telegram.botFatherLink("아카 저장소"))
        val id = Telegram.suggestBotUsername()
        org.junit.Assert.assertTrue(id, Regex("arca_[a-z0-9]{6}_bot").matches(id) && id.length in 5..32)
    }
}
