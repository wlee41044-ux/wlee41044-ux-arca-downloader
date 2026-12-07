package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TwitterTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test
    fun tweetIdFromVariousUrls() {
        assertEquals("123", Twitter.tweetId("https://x.com/user_1/status/123"))
        assertEquals("123", Twitter.tweetId("https://twitter.com/user/status/123/photo/1?s=20"))
        assertEquals("123", Twitter.tweetId("https://mobile.twitter.com/user/status/123"))
        assertEquals("123", Twitter.tweetId("https://vxtwitter.com/user/status/123"))
        assertEquals("123", Twitter.tweetId("https://x.com/i/web/status/123"))
        assertNull(Twitter.tweetId("https://x.com/user"))
        assertNull(Twitter.tweetId("https://example.com/user/status/123"))
    }

    @Test
    fun tokenMatchesJavascript() {
        // node: ((Number(id)/1e15)*Math.PI).toString(36).replace(/(0+|\.)/g,'')
        assertEquals("bhi2ay3f28n", Twitter.token("1"))
        assertEquals("6dq1a2xwd93", Twitter.token("20"))
        assertEquals("3qtjq6rf78", Twitter.token("1544932306434793472"))
        assertEquals("4jzysmv3z3", Twitter.token("1879290911470432257"))
    }

    @Test
    fun parseSyndicationPhotosAndBestVideo() {
        val t = Twitter.parseSyndication(res("tweet_syndication.json"))!!
        assertEquals("artist_kr", t.user)
        assertEquals(
            listOf(
                "https://pbs.twimg.com/media/GhAAAAA.jpg?name=orig",
                "https://pbs.twimg.com/media/GhBBBBB.png?name=orig",
                "https://video.twimg.com/ext_tw_video/1/pu/vid/1280x720/high.mp4?tag=12",
                "https://video.twimg.com/tweet_video/GhCCCCC.mp4",
            ),
            t.files.map { it.url },
        )
        assertEquals(listOf("https://pbs.twimg.com/media/GhAAAAA.jpg"), t.files[0].fallbacks)
        assertEquals("@artist_kr 오늘의 그림", t.title)
        assertEquals("mp4", FileNames.extension(t.files[2].url))
        assertEquals("png", FileNames.extension(t.files[1].url))
    }

    @Test
    fun tombstoneAndEmptyAreNull() {
        assertNull(Twitter.parseSyndication("""{"__typename":"TweetTombstone","tombstone":{}}"""))
        assertNull(Twitter.parseSyndication("""{"__typename":"Tweet","id_str":"1","text":"글만"}"""))
        assertNull(Twitter.parseSyndication("not json"))
    }

    @Test
    fun parseFxTwitter() {
        val t = Twitter.parseFx(res("tweet_fx.json"))!!
        assertEquals(
            listOf(
                "https://pbs.twimg.com/media/FXaaaa.jpg?name=orig",
                "https://video.twimg.com/amplify_video/9/vid/avc1/1920x1080/best.mp4",
                "https://video.twimg.com/tweet_video/FXgif.mp4",
            ),
            t.files.map { it.url },
        )
        assertEquals("@nsfw_acc 민감한 트윗", t.title)
    }

    @Test
    fun oldFormatPhotoUrl() {
        assertEquals("https://pbs.twimg.com/media/AB.png?name=orig", Twitter.photo("https://pbs.twimg.com/media/AB?format=png&name=small").url)
    }

    @Test
    fun jsNumberRadix() {
        assertEquals("a", JsNumber.toString(10.0, 36))
        assertEquals("0.5", JsNumber.toString(0.5, 10))
        assertEquals("0.1", JsNumber.toString(0.1, 10))
        assertEquals("11.1", JsNumber.toString(3.5, 2))
    }
}
