package io.github.arcadownloader.core

import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/**
 * 메가 API 의 작업 증명(hashcash): 서버가 HTTP 402 + `X-Hashcash: 1:<easiness>:<시각>:<토큰>` 을 주면
 * 토큰(48바이트)을 262144번 이어 붙이고 앞에 4바이트를 붙인 덩어리의 SHA-256 앞 4바이트(big-endian)가
 * 문턱 이하가 되는 4바이트를 찾아 `X-Hashcash: 1:<토큰>:<4바이트 base64url>` 로 다시 보냄 (메가 SDK 와 같은 방식).
 */
object MegaHashcash {
    private const val REPEAT = 262144

    data class Challenge(val easiness: Int, val token: String)

    fun parse(header: String?): Challenge? {
        val p = header?.trim()?.split(':') ?: return null
        if (p.size < 4 || p[0] != "1") return null
        val e = p[1].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        return Challenge(e, p[3])
    }

    fun threshold(easiness: Int): Long =
        ((((easiness and 63) shl 1) + 1).toLong() shl ((easiness shr 6) * 7 + 3)) and 0xFFFFFFFFL

    private fun b64d(s: String): ByteArray = Base64.getUrlDecoder().decode(s.trimEnd('=').replace('+', '-').replace('/', '_'))
    private fun b64e(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    /** 답의 4바이트 찾기 (스레드 [threads] 개로 나눠서). 찾으면 보낼 헤더 값 */
    fun solve(c: Challenge, threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4), cancelled: () -> Boolean = { false }): String {
        val token = b64d(c.token)
        val limit = threshold(c.easiness)
        val found = AtomicReference<ByteArray?>(null)
        val workers = (0 until threads).map { t ->
            Thread {
                val buf = ByteArray(4 + REPEAT * token.size)
                for (i in 0 until REPEAT) System.arraycopy(token, 0, buf, 4 + i * token.size, token.size)
                val md = MessageDigest.getInstance("SHA-256")
                var n = t.toLong()
                while (found.get() == null && n <= 0xFFFFFFFFL) {
                    buf[0] = n.toByte(); buf[1] = (n shr 8).toByte(); buf[2] = (n shr 16).toByte(); buf[3] = (n shr 24).toByte()
                    val h = md.digest(buf)
                    val v = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
                    if (v <= limit) { found.compareAndSet(null, buf.copyOf(4)); break }
                    if (cancelled()) break
                    n += threads
                }
            }.apply { isDaemon = true; start() }
        }
        workers.forEach { it.join() }
        val prefix = found.get() ?: throw java.io.IOException("MEGA 확인 계산을 못 했어요")
        return "1:${c.token}:${b64e(prefix)}"
    }

    /** 답이 맞는지 (테스트용) */
    fun verify(c: Challenge, answer: String): Boolean {
        val p = answer.split(':')
        if (p.size != 3 || p[1] != c.token) return false
        val token = b64d(c.token)
        val buf = ByteArray(4 + REPEAT * token.size)
        System.arraycopy(b64d(p[2]), 0, buf, 0, 4)
        for (i in 0 until REPEAT) System.arraycopy(token, 0, buf, 4 + i * token.size, token.size)
        val h = MessageDigest.getInstance("SHA-256").digest(buf)
        val v = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
        return v <= threshold(c.easiness)
    }
}
