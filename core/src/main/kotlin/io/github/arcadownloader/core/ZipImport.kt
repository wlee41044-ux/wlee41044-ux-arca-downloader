package io.github.arcadownloader.core

/** 직접 올리기에서 고른 ZIP 을 풀 때: 어떤 파일을 꺼내고 어떤 순서로 올릴지 */
object ZipImport {
    fun isZip(name: String?, mime: String?): Boolean =
        mime == "application/zip" || mime == "application/x-zip-compressed" || name?.lowercase()?.endsWith(".zip") == true

    /** 꺼낼 항목: 사진·영상만. 폴더, 맥 찌꺼기(__MACOSX, ._*), 숨김 파일은 뺌 */
    fun keep(path: String, isDirectory: Boolean): Boolean {
        if (isDirectory) return false
        val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        if (parts.any { it == "__MACOSX" || it.startsWith(".") }) return false
        val name = parts.last()
        return FileNames.isImage(name) || FileNames.isVideo(name)
    }

    /** 파일 이름만 (경로 빼고) */
    fun baseName(path: String): String = path.replace('\\', '/').substringAfterLast('/')

    /** 사람이 보는 순서: 폴더 → 이름, 숫자는 크기대로 (2 < 10) */
    val order: Comparator<String> = Comparator { a, b ->
        val x = a.replace('\\', '/').lowercase()
        val y = b.replace('\\', '/').lowercase()
        compareNatural(x, y).takeIf { it != 0 } ?: x.compareTo(y)
    }

    private fun compareNatural(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei
                j = ej
            } else {
                if (ca != cb) return ca - cb
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
