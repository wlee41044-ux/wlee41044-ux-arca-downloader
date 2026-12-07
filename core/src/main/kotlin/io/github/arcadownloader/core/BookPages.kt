package io.github.arcadownloader.core

/**
 * 책 읽기 화면의 펼침 계산 (사진 순서 i 는 0부터, -1 = 속표지).
 * 펼침 0 = 덮인 책(표지), 펼침 s(1~) = 왼쪽 2s-3, 오른쪽 2s-2.
 */
object BookPages {
    fun left(s: Int) = 2 * s - 3
    fun right(s: Int) = 2 * s - 2

    /** 사진 i 가 보이는 펼침 (책갈피로 건너뛸 때) */
    fun spreadOf(i: Int) = (i.coerceAtLeast(0) + 3) / 2

    /** 마지막 펼침 */
    fun lastSpread(count: Int) = (count + 2) / 2
}
