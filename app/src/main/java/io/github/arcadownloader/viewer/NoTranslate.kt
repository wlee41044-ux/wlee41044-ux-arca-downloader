package io.github.arcadownloader.viewer

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** 사용자가 "이미 한국어·번역됨" 으로 정한 책들: 번역할 책 고르기·한국어 없는 만화 찾기에 안 띄움. filesDir/no-translate.txt = 책 ID 한 줄씩 */
object NoTranslate {
    val ids = MutableStateFlow<Set<Long>>(emptySet())
    private fun file(context: Context) = File(context.filesDir, "no-translate.txt")

    @Synchronized
    fun load(context: Context) {
        ids.value = file(context).takeIf { it.isFile }?.readLines().orEmpty().mapNotNull { it.trim().toLongOrNull() }.toSet()
    }

    @Synchronized
    fun set(context: Context, books: Collection<Long>, on: Boolean) {
        val next = if (on) ids.value + books else ids.value - books.toSet()
        file(context).writeText(next.joinToString("\n"))
        ids.value = next
    }
}
