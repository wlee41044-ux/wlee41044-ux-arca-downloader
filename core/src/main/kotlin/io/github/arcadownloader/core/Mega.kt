package io.github.arcadownloader.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** MEGA 의 파일/폴더 하나 (이름은 풀어 둔 것) */
data class MegaNode(val handle: String, val parent: String?, val type: Int, val name: String?) {
    val isFolder get() = type == 1
    val isRoot get() = type == 2
}

/** MEGA 오류 코드 (음수) */
class MegaException(val code: Int) : Exception(Mega.errorMessage(code))

object Mega {
    const val API = "https://g.api.mega.co.nz/cs"

    fun errorMessage(code: Int): String = when (code) {
        -2 -> "MEGA 요청이 잘못됐어요 (-2)"
        -3 -> "MEGA 서버가 바빠요. 잠시 뒤 다시 시도해요 (-3)"
        -4 -> "MEGA 요청이 너무 많아요. 잠시 뒤 다시 시도해요 (-4)"
        -9 -> "MEGA 이메일 또는 비밀번호가 틀렸어요"
        -15, -16 -> "MEGA 로그인이 만료됐어요. 설정에서 다시 로그인해 주세요"
        -17 -> "MEGA 저장 공간이 가득 찼어요"
        -18 -> "MEGA 를 잠시 쓸 수 없어요 (-18)"
        -26 -> "MEGA 2단계 인증 계정은 아직 지원하지 않아요"
        else -> "MEGA 오류 ($code)"
    }

    /** 다시 시도하면 될 수 있는 오류 */
    fun retryable(code: Int) = code == -3 || code == -4 || code == -18 || code == -6

    /** 세션이 끊김 (다시 로그인 필요) */
    fun sessionExpired(code: Int) = code == -15 || code == -16

    /** 응답 전체가 숫자면 오류 코드 (0 이상은 정상) */
    fun errorCode(e: JsonElement?): Int? = (e as? JsonPrimitive)?.intOrNull?.takeIf { it < 0 }

    /** 요청 하나를 보냈을 때 응답 배열의 첫 결과 (오류면 예외) */
    fun first(response: JsonElement): JsonElement {
        errorCode(response)?.let { throw MegaException(it) }
        val first = (response as? JsonArray)?.firstOrNull() ?: throw MegaException(-2)
        errorCode(first)?.let { throw MegaException(it) }
        return first
    }

    /** "f" (전체 노드) 응답에서 폴더와 루트만 이름을 풀어서 */
    fun parseNodes(fetch: JsonObject, masterKey: ByteArray): List<MegaNode> {
        val list = (fetch["f"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        return list.mapNotNull { n ->
            val h = n.str("h") ?: return@mapNotNull null
            val t = (n["t"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val name = if (t == 0 || t == 1) {
                val owner = n.str("u")
                val key = n.str("k")?.let { k -> owner?.let { MegaCrypto.decryptNodeKey(k, it, masterKey) } }
                val attr = n.str("a")
                if (key != null && attr != null) {
                    MegaCrypto.decryptAttrName(attr, if (key.size == 32) MegaCrypto.foldFileKey(key) else key)
                } else null
            } else null
            MegaNode(h, n.str("p"), t, name)
        }
    }

    /** 사용량 응답 ("uq") → (사용, 전체) */
    fun parseQuota(o: JsonObject): Pair<Long, Long> =
        ((o["cstrg"] as? JsonPrimitive)?.longOrNull ?: 0L) to ((o["mstrg"] as? JsonPrimitive)?.longOrNull ?: 0L)

    fun folderUrl(handle: String) = "https://mega.nz/fm/$handle"

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
