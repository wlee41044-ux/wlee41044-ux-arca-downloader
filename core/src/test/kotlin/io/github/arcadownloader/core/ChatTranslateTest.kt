package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTranslateTest {
    @Test fun `쪽 중간에서 안 나누고 빠짐없이 묶음`() {
        val lines = (1..10).map { ChatTranslate.Line(it, (it - 1) / 3 + 1, "대사$it") }
        val parts = ChatTranslate.parts(lines, 4)
        assertEquals(lines, parts.flatten())
        assertEquals(listOf(3, 3, 4), parts.map { it.size })
        assertTrue(ChatTranslate.prompt(parts[0], 1, 3, "제목", "유이: 반말").let { it.contains("2| 대사2") && it.contains("유이: 반말") })
    }

    @Test fun `돌려받은 글에서 번역만 꺼냄`() {
        val got = ChatTranslate.parse("물론이죠!\n\n# 1쪽\n1| 안녕\n**2| 잘 지냈어?**\n3: 응, 2시에 봐\n[4] | 그래\n| 5| 버림\n99| 없음\n도움이 됐으면 좋겠어요.", 5)
        assertEquals(mapOf(1 to "안녕", 2 to "잘 지냈어?", 3 to "응, 2시에 봐", 4 to "그래"), got)
    }
}
