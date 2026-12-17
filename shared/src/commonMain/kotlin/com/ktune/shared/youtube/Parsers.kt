package com.ktune.shared.youtube

import com.ktune.shared.i18n.tr
import com.ktune.shared.model.AccountInfo
import com.ktune.shared.model.ArtistDetails
import com.ktune.shared.model.ArtistLink
import com.ktune.shared.model.ArtistShelf
import com.ktune.shared.model.CollectionChunk
import com.ktune.shared.model.CollectionKind
import com.ktune.shared.model.CollectionPage
import com.ktune.shared.model.HomeSection
import com.ktune.shared.model.MusicItem
import com.ktune.shared.model.ShelfMore
import com.ktune.shared.model.Song
import kotlinx.serialization.json.JsonElement

/** YouTube Music（WEB_REMIX）のレスポンスを、アプリ用のモデルに変換する。 */
internal object Parsers {
    private val durationPattern = Regex("""^\d{1,2}(:\d{2}){1,2}$""")
    private const val ARTIST_PAGE = "MUSIC_PAGE_TYPE_ARTIST"
    private const val CHANNEL_PAGE = "MUSIC_PAGE_TYPE_USER_CHANNEL"
    private const val ALBUM_PAGE = "MUSIC_PAGE_TYPE_ALBUM"
    private val ARTIST_PAGES = setOf(ARTIST_PAGE, CHANNEL_PAGE)

    // ---------- ホーム ----------

    fun home(root: JsonElement): List<HomeSection> =
        root.findAll("musicCarouselShelfRenderer").mapNotNull { shelf ->
            val title = shelf.findFirst("musicCarouselShelfBasicHeaderRenderer")?.get("title").text
                ?: return@mapNotNull null
            val items = shelf["contents"].array.mapNotNull(::item)
            if (items.isEmpty()) null else HomeSection(title, items)
        }

    // ---------- 検索 ----------

    fun search(root: JsonElement): List<HomeSection> {
        val sections = mutableListOf<HomeSection>()
        // 「上位の検索結果」カード（アーティストなら、その人気曲も一緒に入っている）
        root.findAll("musicCardShelfRenderer").firstOrNull()?.let { card ->
            val top = cardItem(card)
            val topArtist = (top as? MusicItem.CollectionItem)?.takeIf { it.kind == CollectionKind.Artist }?.title
            val rest = card["contents"].array.mapNotNull(::item).map { item ->
                if (item is MusicItem.SongItem && item.song.artists.isBlank() && topArtist != null) {
                    MusicItem.SongItem(item.song.copy(artists = topArtist))
                } else item
            }
            val items = listOfNotNull(top) + rest
            if (items.isNotEmpty()) sections += HomeSection(card["header"]?.findFirst("title").text ?: tr("上位の検索結果", "Top result", "أفضل نتيجة", "Plej bona rezulto"), items)
        }
        // 種類ごとの棚（以前の形式）
        root.findAll("musicShelfRenderer").forEach { shelf ->
            val items = shelf["contents"].array.mapNotNull(::item)
            if (items.isNotEmpty()) sections += HomeSection(shelf["title"].text.orEmpty(), items)
        }
        // 1件ずつ並ぶ形式（2025年以降）
        val loose = root.findAll("itemSectionRenderer").flatMap { it["contents"].array.mapNotNull(::item) }
        if (loose.isNotEmpty()) sections += HomeSection(tr("検索結果", "Results", "النتائج", "Rezultoj"), loose.distinctBy(::idOf))
        return sections
    }

    /** 同じものが2回出ないように見分けるための ID。 */
    fun idOf(item: MusicItem): String = when (item) {
        is MusicItem.SongItem -> item.song.videoId
        is MusicItem.CollectionItem -> item.browseId
    }

    fun searchSuggestions(root: JsonElement): List<String> =
        root.findAll("searchSuggestionRenderer").mapNotNull { it["suggestion"].text }.distinct()

    private fun cardItem(card: JsonElement): MusicItem? {
        val title = card["title"].text ?: return null
        val subtitle = card["subtitle"].text.orEmpty()
        val thumbnail = card["thumbnail"].bestThumbnail()
        val nav = card["title"]?.get("runs")?.get(0)?.get("navigationEndpoint") ?: card["onTap"]
        nav?.findFirst("watchEndpoint")?.get("videoId").str?.let { videoId ->
            return MusicItem.SongItem(Song(videoId, title, subtitle.split(" • ").getOrElse(1) { subtitle }, thumbnailUrl = thumbnail))
        }
        val browse = nav?.findFirst("browseEndpoint") ?: return null
        val browseId = browse["browseId"].str ?: return null
        return MusicItem.CollectionItem(browseId, title, subtitle, thumbnail, kindOf(browse))
    }

    // ---------- ライブラリ ----------

    fun libraryPlaylists(root: JsonElement): List<MusicItem.CollectionItem> =
        root.findAll("musicTwoRowItemRenderer").mapNotNull { twoRow(it) as? MusicItem.CollectionItem }

    // ---------- プレイリスト / アルバム / アーティスト ----------

    fun collection(root: JsonElement): CollectionPage {
        val header = HEADER_KEYS.firstNotNullOfOrNull { root.findFirst(it) }
        val title = header?.get("title").text.orEmpty()
        val subtitle = listOfNotNull(
            header?.get("straplineTextOne").text,
            header?.get("subtitle").text,
            header?.get("secondSubtitle").text,
        ).joinToString(" • ")
        val thumbnail = header?.bestThumbnail()

        // 自分のプレイリストには「おすすめ」の棚も混ざるので、本体の棚を優先する
        val playlistShelf = root.findFirst("musicPlaylistShelfRenderer")
        val shelf = playlistShelf ?: root.findFirst("musicShelfRenderer") ?: root
        val albumArtist = header?.get("straplineTextOne").text
        // アルバムの画面なら、曲のアルバム名にアルバムの題名を入れる
        val albumTitle = title.takeIf { header != null && playlistShelf == null }
        val (rawSongs, setVideoIds) = songsWithSetVideoIds(shelf.findAll("musicResponsiveListItemRenderer"))
        val songs = rawSongs
            .map { song ->
                // アルバムの曲は個別のサムネイルやアーティスト名を持たないことがある
                song.copy(
                    thumbnailUrl = song.thumbnailUrl ?: thumbnail,
                    artists = song.artists.ifBlank { albumArtist.orEmpty() },
                    album = song.album ?: albumTitle,
                )
            }
        return CollectionPage(
            title, subtitle, thumbnail, songs, continuation(shelf),
            // 自分のプレイリストは、編集できる見出し（musicEditablePlaylistDetailHeaderRenderer）で届く
            editable = root.findFirst("musicEditablePlaylistDetailHeaderRenderer") != null,
            setVideoIds = setVideoIds,
        )
    }

    /** アーティスト（または個人のチャンネル）のページ。アーティストのページでなければ null。 */
    fun artistPage(root: JsonElement): CollectionPage? {
        val header = ARTIST_HEADER_KEYS.firstNotNullOfOrNull { root.findFirst(it) } ?: return null
        val songShelf = root.findFirst("musicShelfRenderer")
        val topSongs = songShelf["contents"].array.mapNotNull { it["musicResponsiveListItemRenderer"]?.let(::listItemSong) }
        val shelves = root.findAll("musicCarouselShelfRenderer").map(::artistShelf).filter { it.items.isNotEmpty() }
        // 個人のチャンネルには曲の棚がないので、「再生」では並んでいる動画を流す
        val songs = topSongs.ifEmpty { shelves.flatMap { it.items }.filterIsInstance<MusicItem.SongItem>().map { it.song } }
        val more = songShelf["bottomEndpoint"] ?: songShelf["title"]["runs"][0]["navigationEndpoint"]
        return CollectionPage(
            title = header["title"].text.orEmpty(),
            subtitle = header["monthlyListenerCount"].text.orEmpty(),
            // チャンネルは、横長の背景ではなく丸いアイコンのほうを使う
            thumbnailUrl = header["foregroundThumbnail"].bestThumbnail() ?: header["thumbnail"].bestThumbnail(),
            songs = songs.distinctBy { it.videoId },
            continuation = null,
            artist = ArtistDetails(
                songsTitle = songShelf["title"].text.orEmpty().takeIf { topSongs.isNotEmpty() },
                allSongsId = more["browseEndpoint"]["browseId"].str?.takeIf { it.startsWith("VL") },
                shelves = shelves,
            ),
        )
    }

    private fun artistShelf(shelf: JsonElement): ArtistShelf {
        val header = shelf["header"]["musicCarouselShelfBasicHeaderRenderer"]
        val more = header["moreContentButton"]["buttonRenderer"]["navigationEndpoint"]["browseEndpoint"]
        return ArtistShelf(
            title = header["title"].text.orEmpty(),
            items = shelf["contents"].array.mapNotNull(::item).filter(::canOpen),
            // アルバムなどの一覧（MPAD…）と、動画のプレイリスト（VL…）だけ。
            // ほか（ライブなど）と、個人のチャンネルの全動画（VLUU…）は、未ログインでは開いても中身が空
            more = more["browseId"].str
                ?.takeIf { it.startsWith("MPAD") || (it.startsWith("VL") && !it.startsWith("VLUU")) }
                ?.let { ShelfMore(it, more["params"].str) },
        )
    }

    /** 棚の「すべて表示」で開く、カードの一覧。 */
    fun shelfItems(root: JsonElement): List<MusicItem> =
        root.findAll("musicTwoRowItemRenderer").mapNotNull(::twoRow).filter(::canOpen)

    /** アプリで開けるものか。ポッドキャストなどは開いても曲の一覧にならないので除く。 */
    private fun canOpen(item: MusicItem): Boolean = when (item) {
        is MusicItem.SongItem -> true
        is MusicItem.CollectionItem -> item.kind != CollectionKind.Other
    }

    /** 続きの読み込み（continuation）レスポンスから曲を取り出す。 */
    fun collectionContinuation(root: JsonElement): CollectionChunk {
        val (songs, setVideoIds) = songsWithSetVideoIds(root.findAll("musicResponsiveListItemRenderer"))
        return CollectionChunk(songs, continuation(root), setVideoIds)
    }

    /**
     * 一覧の行から、曲と、プレイリストの中での曲の ID（playlistSetVideoId、無ければ null）を同じ並びで取り出す。
     * 同じ曲が何回入っていても、行ごとに別々に取り出す。
     */
    private fun songsWithSetVideoIds(items: List<JsonElement>): Pair<List<Song>, List<String?>> {
        val rows = items.mapNotNull { r ->
            listItemSong(r)?.let { it to r["playlistItemData"]?.get("playlistSetVideoId").str }
        }
        return rows.map { it.first } to rows.map { it.second }
    }

    fun continuation(root: JsonElement): String? =
        root.findFirst("continuationCommand")?.get("token").str
            ?: root.findFirst("nextContinuationData")?.get("continuation").str

    // ---------- 次に再生（ラジオ） ----------

    /** ミックスリストの名前（再生キューの見出し）。 */
    fun watchQueueTitle(root: JsonElement): String? =
        root.findFirst("playlistPanelRenderer")?.get("title").text?.takeIf { it.isNotBlank() }

    /** ミックスリストの続きを取るためのトークン。 */
    fun watchQueueContinuation(root: JsonElement): String? =
        root.findFirst("nextRadioContinuationData")?.get("continuation").str
            ?: root.findFirst("nextContinuationData")?.get("continuation").str

    fun watchQueue(root: JsonElement): List<Song> =
        root.findAll("playlistPanelVideoRenderer").mapNotNull { r ->
            val videoId = r["videoId"].str ?: return@mapNotNull null
            Song(
                videoId = videoId,
                title = r["title"].text.orEmpty(),
                artists = r["shortBylineText"].text ?: r["longBylineText"].text.orEmpty(),
                durationText = r["lengthText"].text,
                thumbnailUrl = r["thumbnail"].bestThumbnail(),
            )
        }

    /** 「次に再生」のレスポンスから、曲のアーティストのうちページを開けるものを取り出す。名前だけでページのない人は入らない。 */
    fun songArtists(root: JsonElement, videoId: String): List<ArtistLink> {
        val panels = root.findAll("playlistPanelVideoRenderer")
        val song = panels.firstOrNull { it["videoId"].str == videoId } ?: panels.firstOrNull()
        return song["longBylineText"]["runs"].array
            .filter { pageTypeOf(it) in ARTIST_PAGES }
            .mapNotNull { run ->
                val id = run["navigationEndpoint"]["browseEndpoint"]["browseId"].str ?: return@mapNotNull null
                ArtistLink(id, run["text"].str.orEmpty())
            }
            .distinctBy { it.browseId }
    }

    // ---------- アカウント ----------

    fun account(root: JsonElement): AccountInfo? {
        val header = root.findFirst("activeAccountHeaderRenderer") ?: return null
        return AccountInfo(
            name = header["accountName"].text ?: return null,
            email = header["email"].text ?: header["channelHandle"].text,
            photoUrl = header["accountPhoto"].bestThumbnail(),
        )
    }

    // ---------- 個々のアイテム ----------

    private fun item(element: JsonElement): MusicItem? {
        element["musicTwoRowItemRenderer"]?.let { return twoRow(it) }
        element["musicResponsiveListItemRenderer"]?.let { r ->
            listItemSong(r)?.let { return MusicItem.SongItem(it) }
            return listItemCollection(r)
        }
        return null
    }

    private fun twoRow(r: JsonElement): MusicItem? {
        val title = r["title"].text ?: return null
        val subtitle = r["subtitle"].text.orEmpty()
        val thumbnail = r["thumbnailRenderer"].bestThumbnail()
        val nav = r["navigationEndpoint"]
        nav["watchEndpoint"]?.get("videoId").str?.let { videoId ->
            return MusicItem.SongItem(
                Song(videoId = videoId, title = title, artists = artistNames(r["subtitle"]), thumbnailUrl = thumbnail),
            )
        }
        val browse = nav["browseEndpoint"] ?: return null
        val browseId = browse["browseId"].str ?: return null
        return MusicItem.CollectionItem(browseId, title, subtitle, thumbnail, kindOf(browse))
    }

    private fun listItemSong(r: JsonElement): Song? {
        val videoId = r["playlistItemData"]?.get("videoId").str
            ?: r["overlay"]?.findFirst("watchEndpoint")?.get("videoId").str
            ?: return null
        val columns = r["flexColumns"].array.map { it.findFirst("text") }
        val title = columns.getOrNull(0).text ?: return null
        val runs = columns.drop(1).flatMap { it?.get("runs").array }

        val artists = artistNames(columns.getOrNull(1), runs)
        val album = runs.firstOrNull { pageTypeOf(it) == ALBUM_PAGE }?.get("text").str
        val duration = r["fixedColumns"].array.firstOrNull()?.findFirst("text").text
            ?: runs.mapNotNull { it["text"].str }.firstOrNull { durationPattern.matches(it.trim()) }

        return Song(
            videoId = videoId,
            title = title,
            artists = artists,
            album = album,
            durationText = duration,
            thumbnailUrl = r["thumbnail"].bestThumbnail(),
        )
    }

    /**
     * 曲の説明の行から、アーティスト名だけを取り出す。「=LOVE • 再生回数 1億 回」のような行の、再生回数などは入れない。
     * [runs] はアーティストのページへのリンクを探す範囲。
     */
    private fun artistNames(line: JsonElement?, runs: List<JsonElement> = line["runs"].array): String {
        val linked = runs.filter { pageTypeOf(it) in ARTIST_PAGES }
        if (linked.isNotEmpty()) return linked.joinToString(", ") { it["text"].str.orEmpty() }
        // リンクがなければ、「曲 • アーティスト • 3:21」のような形式から、それらしい部分を取る
        return line.text.orEmpty()
            .split(" • ").map { it.trim() }
            .filterNot { durationPattern.matches(it) || it in TYPE_LABELS }
            .firstOrNull()
            .orEmpty()
    }

    private fun listItemCollection(r: JsonElement): MusicItem.CollectionItem? {
        val browse = r["navigationEndpoint"]?.get("browseEndpoint") ?: return null
        val browseId = browse["browseId"].str ?: return null
        val columns = r["flexColumns"].array.map { it.findFirst("text") }
        return MusicItem.CollectionItem(
            browseId = browseId,
            title = columns.getOrNull(0).text ?: return null,
            subtitle = columns.getOrNull(1).text.orEmpty(),
            thumbnailUrl = r["thumbnail"].bestThumbnail(),
            kind = kindOf(browse),
        )
    }

    private fun pageTypeOf(run: JsonElement): String? =
        run["navigationEndpoint"]?.get("browseEndpoint")?.findFirst("pageType").str

    private fun kindOf(browse: JsonElement): CollectionKind =
        when (browse.findFirst("pageType").str) {
            "MUSIC_PAGE_TYPE_PLAYLIST" -> CollectionKind.Playlist
            ALBUM_PAGE, "MUSIC_PAGE_TYPE_AUDIOBOOK" -> CollectionKind.Album
            ARTIST_PAGE, CHANNEL_PAGE -> CollectionKind.Artist
            else -> if (browse["browseId"].str?.startsWith("VL") == true) CollectionKind.Playlist else CollectionKind.Other
        }

    /** 検索結果の「曲 • 3:05」のような、種類を表すだけの文字。アーティスト名と間違えないよう除く。 */
    private val TYPE_LABELS = setOf(
        "曲", "動画", "アルバム", "シングル", "EP", "アーティスト", "プレイリスト", "エピソード", "ポッドキャスト",
        "Song", "Video", "Album", "Single", "Artist", "Playlist", "Episode", "Podcast",
    )

    /** アーティストのページと、個人のチャンネルのページの見出し。 */
    private val ARTIST_HEADER_KEYS = listOf("musicImmersiveHeaderRenderer", "musicVisualHeaderRenderer")

    private val HEADER_KEYS = listOf(
        "musicResponsiveHeaderRenderer",
        "musicDetailHeaderRenderer",
        "musicImmersiveHeaderRenderer",
        "musicVisualHeaderRenderer",
        "musicHeaderRenderer",
    )
}
