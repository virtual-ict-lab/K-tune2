package com.ktune.shared

import com.ktune.shared.model.ArtistLink
import com.ktune.shared.model.ArtistShelf
import com.ktune.shared.model.CollectionKind
import com.ktune.shared.model.MusicItem
import com.ktune.shared.model.ShelfMore
import com.ktune.shared.network.configureCommon
import com.ktune.shared.youtube.Parsers
import com.ktune.shared.youtube.YouTubeMusic
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 曲からアーティストの曲一覧を開く（K-tune2-pc の issue #14）。応答の形は 2026-12-17 の WEB_REMIX に合わせている。 */
class ArtistPageTest {
    private fun link(text: String, id: String, type: String) =
        """{"text":"$text","navigationEndpoint":{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_$type"}}}}}"""

    private fun plain(text: String) = """{"text":"$text"}"""

    private fun next(videoId: String, vararg byline: String) =
        """{"playlistPanelVideoRenderer":{"videoId":"$videoId","title":{"runs":[${plain("T")}]},"longBylineText":{"runs":[${byline.joinToString(",")}]}}}"""

    /** アーティストの全曲プレイリストの行。列は [曲名, アーティスト, 再生回数, アルバム]。 */
    private fun row(videoId: String) = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$videoId"},"flexColumns":[
        ${listOf(plain("Title $videoId"), link("=LOVE", "UClove", "ARTIST"), plain("再生回数 2944万 回"), link("Album $videoId", "MPRE$videoId", "ALBUM"))
        .joinToString(",") { """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[$it]}}}""" }}]}}"""

    private val artistPage = """{"header":{"musicImmersiveHeaderRenderer":{"title":{"runs":[${plain("=LOVE")}]},
        "monthlyListenerCount":{"runs":[${plain("月間視聴者数: 1000万 人")}]},
        "thumbnail":{"thumbnails":[{"url":"https://img.test/love"}]}}},
        "contents":[{"musicShelfRenderer":{"title":{"runs":[${link("人気曲", "VLall", "PLAYLIST")}]},"contents":[${row("a")}],
        "bottomEndpoint":{"browseEndpoint":{"browseId":"VLall"}}}}]}"""

    private val allSongs = """{"header":{"musicResponsiveHeaderRenderer":{"title":{"runs":[${plain("ベストセラー曲")}]}}},
        "contents":{"musicPlaylistShelfRenderer":{"contents":[${row("a")},${row("b")},${row("c")}]}}}"""

    private fun parse(text: String) = Json.parseToJsonElement(text)

    private fun youTube() = YouTubeMusic(
        HttpClient(
            MockEngine { request ->
                val headers = headersOf(HttpHeaders.ContentType, "application/json")
                val body = request.body.toByteArray().decodeToString()
                when {
                    "\"UClove\"" in body -> respond(artistPage, headers = headers)
                    "\"VLall\"" in body -> respond(allSongs, headers = headers)
                    else -> respond("{}", headers = headers)
                }
            },
        ) { configureCommon() },
    )

    @Test
    fun findsEveryArtistOfASong() {
        val artists = Parsers.songArtists(
            parse(next("v", link("米津玄師", "UC1", "ARTIST"), plain("、"), link("宇多田ヒカル", "UC2", "ARTIST"), plain(" • "), link("JANE DOE", "MPRE1", "ALBUM"), plain(" • "), plain("2025年"))),
            "v",
        )
        assertEquals(listOf(ArtistLink("UC1", "米津玄師"), ArtistLink("UC2", "宇多田ヒカル")), artists)
    }

    @Test
    fun findsChannelsAndSkipsNamesWithoutAPage() {
        val artists = Parsers.songArtists(
            parse(next("v", link("THE FIRST TAKE", "UC3", "USER_CHANNEL"), plain("、"), plain("初音ミク"), plain(" • "), plain("1018万回視聴"))),
            "v",
        )
        assertEquals(listOf(ArtistLink("UC3", "THE FIRST TAKE")), artists)
    }

    @Test
    fun songWithoutArtistPagesGivesAnEmptyList() {
        assertTrue(Parsers.songArtists(parse(next("v", plain("家元シスターズ"))), "v").isEmpty())
        assertTrue(Parsers.songArtists(parse("{}"), "v").isEmpty())
    }

    @Test
    fun artistShowsTopSongsAndCanLoadAllSongsWithRealAlbumNames() = runBlocking {
        val youTube = youTube()
        val page = youTube.collection("UClove")
        assertEquals("=LOVE", page.title)
        assertEquals("月間視聴者数: 1000万 人", page.subtitle)
        assertEquals("https://img.test/love", page.thumbnailUrl)
        assertEquals("人気曲", page.artist?.songsTitle)
        assertEquals(listOf("a"), page.songs.map { it.videoId })
        val all = youTube.collectionRest(page)
        assertEquals(listOf("a", "b", "c"), all.map { it.videoId })
        // 再生回数やアーティスト名を、アルバム名にしない
        assertEquals(listOf<String?>("Album a", "Album b", "Album c"), all.map { it.album })
        assertEquals(setOf("=LOVE"), all.map { it.artists }.toSet())
    }

    private fun card(title: String, id: String, type: String): String {
        val nav = (parse(link(title, id, type)) as JsonObject)["navigationEndpoint"]
        return """{"musicTwoRowItemRenderer":{"title":{"runs":[${plain(title)}]},"navigationEndpoint":$nav}}"""
    }

    private fun shelf(title: String, moreId: String?, vararg items: String): String {
        val more = moreId?.let { ""","moreContentButton":{"buttonRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"$it","params":"P"}}}}""" }.orEmpty()
        return """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[${plain(title)}]}$more}},
            "contents":[${items.joinToString(",")}]}}"""
    }

    @Test
    fun shelvesKeepTheirOrderAndDropWhatCannotBeOpened() {
        val page = Parsers.artistPage(
            parse(
                """{"header":{"musicImmersiveHeaderRenderer":{"title":{"runs":[${plain("A")}]}}},"contents":[
                ${shelf("アルバム", "MPADUC1", card("Al", "MPREb_1", "ALBUM"))},
                ${shelf("動画", "VLOLAK1", video("v1", plain("A")))},
                ${shelf("ライブ", "UC1", video("v2", plain("A")))},
                ${shelf("ポッドキャスト", null, card("Pod", "MPSP1", "PODCAST_SHOW_DETAIL_PAGE"))},
                ${shelf("おすすめのアーティスト", null, card("B", "UC2", "ARTIST"))}]}""",
            ),
        )!!
        val shelves = page.artist!!.shelves
        assertEquals(listOf("アルバム", "動画", "ライブ", "おすすめのアーティスト"), shelves.map { it.title })
        assertEquals(listOf(ShelfMore("MPADUC1", "P"), ShelfMore("VLOLAK1", "P"), null, null), shelves.map { it.more })
        assertEquals(CollectionKind.Artist, (shelves.last().items.single() as MusicItem.CollectionItem).kind)
    }

    private fun album(title: String) = MusicItem.CollectionItem("MPRE$title", title, "", null, CollectionKind.Album)

    @Test
    fun showAllKeepsTheShelfAndAddsOnlyNewItems() = runBlocking {
        val bodies = mutableListOf<String>()
        fun youTube(body: String) = YouTubeMusic(
            HttpClient(
                MockEngine { request ->
                    bodies += request.body.toByteArray().decodeToString()
                    respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                },
            ) { configureCommon() },
        )
        val shown = ArtistShelf("シングル", listOf(album("1"), album("2")), ShelfMore("MPADUC1", "P"))
        val grid = """{"gridRenderer":{"items":[${card("2", "MPRE2", "ALBUM")},${card("3", "MPRE3", "ALBUM")}]}}"""
        assertEquals(listOf("1", "2", "3"), youTube(grid).shelfItems(shown).map { it.title })
        // 続きが空でも、棚に出ていたものは残る
        assertEquals(listOf("1", "2"), youTube("{}").shelfItems(shown).map { it.title })
        // params がないと、アルバムとシングルが混ざって返る
        assertEquals(2, bodies.count { "\"params\":\"P\"" in it })
    }

    private fun video(id: String, vararg subtitle: String) = """{"musicTwoRowItemRenderer":{"title":{"runs":[${plain("Video $id")}]},
        "subtitle":{"runs":[${subtitle.joinToString(",")}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"$id"}}}}"""

    private fun carousel(vararg items: String) = """{"musicCarouselShelfRenderer":{
        "header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[${plain("動画")}]}}},"contents":[${items.joinToString(",")}]}}"""

    @Test
    fun personalChannelShowsItsVideos() {
        val playlist = """{"musicTwoRowItemRenderer":{"title":{"runs":[${plain("List")}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VLx"}}}}"""
        val root = parse(
            """{"header":{"musicVisualHeaderRenderer":{"title":{"runs":[${plain("メガテラゼロ")}]}}},"contents":[
                ${carousel(video("v1", link("メガテラ・ゼロ", "UC4", "ARTIST"), plain(" • "), plain("76万回視聴")))}, ${carousel(playlist)}]}""",
        )
        val page = Parsers.artistPage(root)!!
        assertEquals("メガテラゼロ", page.title)
        assertEquals(listOf("v1"), page.songs.map { it.videoId })
        assertEquals(null, page.artist?.allSongsId)
        // 曲の棚がないので「人気曲」は出さず、動画とプレイリストの棚だけにする
        assertEquals(null, page.artist?.songsTitle)
        assertEquals(2, page.artist?.shelves?.size)
    }

    @Test
    fun viewCountIsNotPartOfTheArtistName() {
        val root = parse(
            carousel(
                video("v1", link("=LOVE", "UClove", "ARTIST"), plain(" • "), plain("再生回数 1億 回")),
                video("v2", plain("名前だけ"), plain(" • "), plain("再生回数 5 回")),
            ),
        )
        val songs = Parsers.home(root).single().items.map { (it as MusicItem.SongItem).song.artists }
        assertEquals(listOf("=LOVE", "名前だけ"), songs)
    }
}
