package com.ktune.shared

import com.ktune.shared.youtube.thumbnailUrl
import kotlin.test.Test
import kotlin.test.assertEquals

class ThumbnailsTest {
    @Test
    fun googleImagesAreResized() {
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w144-h144-l90-rj",
            thumbnailUrl("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj", 144),
        )
    }

    @Test
    fun channelImagesAreResized() {
        assertEquals(
            "https://yt3.googleusercontent.com/abc=w525-h525-l90-rj",
            thumbnailUrl("https://yt3.googleusercontent.com/abc=w544-c-h544-k-c0x00ffffff-no-l90-rj", 525),
        )
    }

    @Test
    fun videoThumbnailsPickQualityAndDropQuery() {
        assertEquals(
            "https://i.ytimg.com/vi/abc/default.jpg",
            thumbnailUrl("https://i.ytimg.com/vi/abc/hqdefault.jpg?sqp=xyz&rs=sig", 100),
        )
    }

    @Test
    fun customPlaylistImagesKeepTheirSignature() {
        // 自分で設定したプレイリストの画像は、クエリの署名がないと読み込めない
        val url = "https://i.ytimg.com/pl_c/PLabc/studio_square_thumbnail.jpg?sqp=xyz&rs=sig"
        assertEquals(url, thumbnailUrl(url, 144))
    }
}
