package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MegaHashcashTest {
    private val token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(48) { (it * 7 + 3).toByte() })

    @Test
    fun parseAndThreshold() {
        assertEquals(MegaHashcash.Challenge(180, token), MegaHashcash.parse("1:180:1712345678:$token"))
        assertNull(MegaHashcash.parse("2:180:1:x"))
        assertNull(MegaHashcash.parse(null))
        assertEquals(105L shl 17, MegaHashcash.threshold(180))
    }

    @Test
    fun solveEasy() {
        val c = MegaHashcash.Challenge(250, token)
        val ans = MegaHashcash.solve(c, threads = 2)
        assertTrue(ans.startsWith("1:$token:"))
        assertTrue(MegaHashcash.verify(c, ans))
    }
}
