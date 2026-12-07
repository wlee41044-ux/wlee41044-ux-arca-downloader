package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private val sample = """
        {"tag_name":"v1.2.0","name":"v1.2.0","draft":false,"prerelease":false,
         "html_url":"https://github.com/o/r/releases/tag/v1.2.0",
         "body":"## 변경 내용\n- 확인 화면 추가\n",
         "assets":[
           {"name":"notes.txt","browser_download_url":"https://x/notes.txt","size":10},
           {"name":"zzal-stickerbook-1.2.0-b57.apk","browser_download_url":"https://x/z.apk","size":5},
           {"name":"arca-downloader-1.2.0-b57.apk","browser_download_url":"https://github.com/o/r/releases/download/v1.2.0/arca-downloader-1.2.0-b57.apk","size":7154765}
         ]}
    """.trimIndent()

    @Test
    fun parsesLatestRelease() {
        val r = Releases.parseLatest(sample)!!
        assertEquals("1.2.0", r.versionName)
        assertEquals(57, r.buildNumber)
        assertEquals("arca-downloader-1.2.0-b57.apk", r.apkName)
        assertEquals(7154765L, r.apkSize)
        assertTrue(r.notes.contains("확인 화면 추가"))
    }

    @Test
    fun noApkMeansNoUpdate() {
        assertNull(Releases.parseLatest("""{"tag_name":"v1","assets":[]}"""))
        assertNull(Releases.parseLatest("""{"tag_name":"v1","draft":true,"assets":[{"name":"a-b2.apk","browser_download_url":"u"}]}"""))
    }

    @Test
    fun comparesByBuildNumberFirst() {
        val r = Releases.parseLatest(sample)!!
        assertTrue(Releases.isNewer(r, currentCode = 56, currentName = "9.9.9"))
        assertFalse(Releases.isNewer(r, currentCode = 57, currentName = "0.0.1"))
        assertFalse(Releases.isNewer(r, currentCode = 60, currentName = "0.0.60-abc"))
    }

    @Test
    fun comparesVersionNames() {
        assertTrue(Releases.compareVersions("1.10.0", "1.9.2") > 0)
        assertEquals(0, Releases.compareVersions("1.0", "1.0.0"))
        assertTrue(Releases.compareVersions("0.0.12-abc", "1.0.0") < 0)
        val r = Releases.parseLatest(sample.replace("-b57", ""))!!
        assertNull(r.buildNumber)
        assertTrue(Releases.isNewer(r, 999, "1.1.9"))
    }
}
