package com.ktune.shared.youtube

import com.ktune.shared.i18n.tr
import com.ktune.shared.lyrics.KuGouLyrics
import com.ktune.shared.lyrics.LrcLib
import com.ktune.shared.lyrics.LrcRedLyrics
import com.ktune.shared.lyrics.Lyrics
import com.ktune.shared.model.AccountInfo
import com.ktune.shared.model.ArtistLink
import com.ktune.shared.model.ArtistShelf
import com.ktune.shared.model.AuthSession
import com.ktune.shared.model.CollectionChunk
import com.ktune.shared.model.CollectionPage
import com.ktune.shared.model.CommentPage
import com.ktune.shared.model.HomeSection
import com.ktune.shared.model.ImportedPlaylist
import com.ktune.shared.model.MusicItem
import com.ktune.shared.model.ResolvedStream
import com.ktune.shared.model.Song
import com.ktune.shared.model.SongMatch
import com.ktune.shared.model.SongText
import com.ktune.shared.network.createHttpClient
import com.ktune.shared.settings.SourceIds
import com.ktune.shared.settings.StreamQuality
import com.ktune.shared.util.LruCache
import com.ktune.shared.util.runCatchingCancellable
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeClient
import io.ktor.client.HttpClient
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlinx.serialization.json.JsonObject

/**
 * YouTube Musicとの通信をまとめたクラス。
 * 通信・再生URLの解決はInnerTubeX（GPL-3.0）に任せ、レスポンスの解析だけ自前で行う。
 */
class YouTubeMusic(
    private val httpClient: HttpClient = createHttpClient(),
    /** 暗号解読のヒント（Faraday）を保存する場所。Metrolistと同じ仕組みで、2回目以降の起動が速くなる。 */
    playerConfigRepository: PlayerConfigRepository = PlayerConfigRepository.disabled(),
) {
    private val innerTube = InnerTube(httpClient).apply { locale = systemYouTubeLocale() }
    private val client = YouTubeClient.WEB_REMIX
    private val json = Json { ignoreUnknownKeys = true }

    private val configStore = RemotePlayerConfigStore(httpClient, playerConfigRepository)
    private val cipher = YouTubeCipherService(httpClient, configStore)
    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(httpClient, innerTube, configStore, cipherService = cipher),
        cipherService = cipher,
        innerTube = innerTube,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _session = MutableStateFlow<AuthSession?>(null)
    val session: StateFlow<AuthSession?> = _session.asStateFlow()

    private val isLoggedIn: Boolean get() = _session.value != null

    // ---------- ログイン ----------

    /** YouTube Music から届く文字（ホームの見出しなど）の言語を変える。地域は端末の設定のまま。 */
    fun setLanguage(code: String) {
        innerTube.locale = youTubeLocaleOf(code, systemLocaleParts().second)
    }

    fun applySession(session: AuthSession?) {
        innerTube.cookie = session?.cookie
        innerTube.visitorData = session?.visitorData
        innerTube.dataSyncId = session?.dataSyncId
        session?.authUser?.takeIf { it.isNotBlank() }?.let { innerTube.authUser = it }
        innerTube.useLoginForBrowse = session != null
        _session.value = session
        scope.launch { streamMutex.withLock { streamCache.clear() } }
        // ログイン状態が変わると使える再生方式も変わるので、準備をやり直す
        prewarmJob?.cancel()
        prewarm()
    }

    suspend fun account(): AccountInfo? {
        if (!isLoggedIn) return null
        return Parsers.account(innerTube.accountMenu(client).json())
    }

    // ---------- 一覧の取得 ----------

    suspend fun home(): List<HomeSection> =
        Parsers.home(innerTube.browse(client, browseId = "FEmusic_home", setLogin = isLoggedIn).json())

    suspend fun libraryPlaylists(): List<MusicItem.CollectionItem> {
        check(isLoggedIn) { tr("ログインが必要です", "You need to log in", "يلزم تسجيل الدخول", "Vi devas ensaluti") }
        val first = innerTube.browse(client, browseId = "FEmusic_liked_playlists", setLogin = true).json()
        val items = Parsers.libraryPlaylists(first).toMutableList()
        var token = Parsers.continuation(first)
        var pages = 0
        while (token != null && pages++ < 10) {
            val next = innerTube.browse(client, continuation = token, setLogin = true).json()
            items += Parsers.libraryPlaylists(next)
            token = Parsers.continuation(next)
        }
        return items.distinctBy { it.browseId }
    }

    /** プレイリスト・アルバム・アーティストのページ。 */
    suspend fun collection(browseId: String): CollectionPage {
        val root = innerTube.browse(client, browseId = browseId, setLogin = isLoggedIn).json()
        return Parsers.artistPage(root) ?: Parsers.collection(root)
    }

    /**
     * アーティストのページの棚の「すべて表示」。棚に出ていたものの後ろに、続きにしかないものを足す
     * （続きが空だったり、棚に出ていたものが続きに入っていなかったりするため）。
     */
    suspend fun shelfItems(shelf: ArtistShelf): List<MusicItem> {
        val more = shelf.more ?: return shelf.items
        var page = innerTube.browse(client, browseId = more.browseId, params = more.params, setLogin = isLoggedIn).json()
        val items = (shelf.items + Parsers.shelfItems(page)).toMutableList()
        var token = Parsers.continuation(page)
        var pages = 0
        while (token != null && pages++ < 10) {
            page = innerTube.browse(client, continuation = token, setLogin = isLoggedIn).json()
            val next = Parsers.shelfItems(page)
            if (next.isEmpty()) break
            items += next
            token = Parsers.continuation(page)
        }
        return items.distinctBy(Parsers::idOf)
    }

    /** ページに出ていない残りの曲。アーティストなら全曲のプレイリストの曲（ページに出ている曲も含む）。 */
    suspend fun collectionRest(page: CollectionPage): List<Song> {
        val all = page.artist?.allSongsId?.let { collection(it) } ?: return collectionRest(page.continuation)
        return all.songs + collectionRest(all.continuation)
    }

    private val artistCache = LruCache<String, List<ArtistLink>>(200)
    private val artistMutex = Mutex()

    /**
     * 曲のアーティストのうち、ページを開けるもの。どのアーティストのページもわからなければ空。
     * 一覧の曲はアーティストの名前しか持っていない（保存したキューやプレイリストも同じ）ので、開くときに曲の ID から調べる。
     */
    suspend fun songArtists(videoId: String): List<ArtistLink> {
        artistMutex.withLock { artistCache[videoId] }?.let { return it }
        val artists = Parsers.songArtists(innerTube.next(client, videoId = videoId).json(), videoId)
        if (artists.isNotEmpty()) artistMutex.withLock { artistCache[videoId] = artists }
        return artists
    }

    suspend fun collectionMore(continuation: String): CollectionChunk =
        Parsers.collectionContinuation(
            innerTube.browse(client, continuation = continuation, setLogin = isLoggedIn).json(),
        )

    /** プレイリストの残り（まだ読み込んでいない部分）をすべて取得する。 */
    suspend fun collectionRest(continuation: String?, maxPages: Int = 30): List<Song> {
        val songs = mutableListOf<Song>()
        var token = continuation
        var pages = 0
        while (token != null && pages++ < maxPages) {
            val chunk = collectionMore(token)
            songs += chunk.songs
            token = chunk.continuation
        }
        return songs
    }

    // ---------- 自分のプレイリストの編集 ----------

    /** YouTube Music に非公開のプレイリストを作り、その browseId（VL…）を返す。 */
    suspend fun createPlaylist(title: String): String {
        requireLogin()
        val body = innerTube.createPlaylist(client, title).requireSuccess()
        val id = body.findFirst("playlistId").str ?: error(tr("プレイリストを作成できませんでした", "Couldn't create the playlist", "تعذّر إنشاء القائمة", "Ne eblis krei la ludliston"))
        return "VL$id"
    }

    suspend fun deletePlaylist(browseId: String) {
        requireLogin()
        innerTube.deletePlaylist(client, browseId.removePrefix("VL")).requireSuccess()
    }

    /** 曲をプレイリストの最後に追加する。 */
    suspend fun addToPlaylist(browseId: String, videoIds: List<String>) {
        requireLogin()
        for (videoId in videoIds) innerTube.addToPlaylist(client, browseId, videoId).requireSuccess()
    }

    /** プレイリストから曲を消す。[setVideoId] はプレイリストの中での曲の ID。 */
    suspend fun removeFromPlaylist(browseId: String, setVideoId: String, videoId: String) {
        requireLogin()
        innerTube.removePlaylistSong(client, browseId, setVideoId, videoId).requireSuccess()
    }

    /** 曲を、[successorSetVideoId] の曲の前へ動かす（null なら最後へ）。 */
    suspend fun movePlaylistSong(browseId: String, setVideoId: String, successorSetVideoId: String?) {
        requireLogin()
        innerTube.movePlaylistSong(client, browseId, setVideoId, successorSetVideoId).requireSuccess()
    }

    private fun requireLogin() = check(isLoggedIn) { tr("ログインが必要です", "You need to log in", "يلزم تسجيل الدخول", "Vi devas ensaluti") }

    /** 変更の結果を確かめる。失敗なら例外にする。 */
    private suspend fun HttpResponse.requireSuccess(): JsonElement {
        val body = runCatchingCancellable { json() }.getOrNull()
        val failed = !status.isSuccess() || body?.findFirst("status").str.let { it != null && it != "STATUS_SUCCEEDED" }
        if (failed) {
            val message = body?.findFirst("error")?.get("message").str
            error(tr("YouTube Music で変更できませんでした", "YouTube Music didn't accept the change", "لم يقبل YouTube Music التغيير", "YouTube Music ne akceptis la ŝanĝon") + (message?.let { " ($it)" } ?: " (HTTP ${status.value})"))
        }
        return body ?: JsonObject(emptyMap())
    }

    suspend fun search(query: String): List<HomeSection> =
        Parsers.search(innerTube.search(client, query = query, setLogin = isLoggedIn).json())

    suspend fun searchSuggestions(input: String): List<String> =
        if (input.isBlank()) emptyList()
        else Parsers.searchSuggestions(innerTube.getSearchSuggestions(client, input).json())

    /** 1曲から始まる「ラジオ」の再生キュー。 */
    suspend fun radio(videoId: String): List<Song> =
        Parsers.watchQueue(innerTube.next(client, videoId = videoId, playlistId = "RDAMVM$videoId").json())

    /**
     * 共有された URL のプレイリスト・ミックスリストの曲をすべて取る。
     * ミックスリストは開くたびに中身が変わるので、今の再生キュー（最大で [MAX_MIX_SONGS] 曲）を取る。
     */
    suspend fun importPlaylist(ref: PlaylistRef): ImportedPlaylist {
        val imported = if (ref.isMix) importMix(ref) else {
            val page = collection("VL${ref.playlistId}")
            ImportedPlaylist(page.title, (page.songs + collectionRest(page.continuation)).distinctBy { it.videoId })
        }
        if (imported.songs.isEmpty()) error(tr("曲が見つかりませんでした", "No songs found", "لم يُعثر على أغانٍ", "Neniuj kantoj trovitaj"))
        return imported
    }

    private suspend fun importMix(ref: PlaylistRef): ImportedPlaylist {
        // RDAMVM… は、後ろが元の曲の ID
        val videoId = ref.videoId ?: ref.playlistId.removePrefix("RDAMVM").takeIf { ref.playlistId.startsWith("RDAMVM") }
        val first = innerTube.next(client, videoId = videoId, playlistId = ref.playlistId).json()
        val songs = Parsers.watchQueue(first).toMutableList()
        var token = Parsers.watchQueueContinuation(first)
        var pages = 0
        while (token != null && songs.distinctBy { it.videoId }.size < MAX_MIX_SONGS && pages++ < 5) {
            val next = innerTube.next(client, playlistId = ref.playlistId, continuation = token).json()
            val more = Parsers.watchQueue(next)
            if (more.isEmpty()) break
            songs += more
            token = Parsers.watchQueueContinuation(next)
        }
        val unique = songs.distinctBy { it.videoId }.take(MAX_MIX_SONGS)
        // YouTube Music は名前を返さないので、YouTube と同じく「ミックスリスト - 最初の曲」にする
        val mix = tr("ミックスリスト", "Mix", "مزيج", "Miksaĵo")
        val title = Parsers.watchQueueTitle(first) ?: unique.firstOrNull()?.let { "$mix - ${it.title}" } ?: mix
        return ImportedPlaylist(title, unique)
    }

    // ---------- 歌詞 ----------

    private val lrcLib = LrcLib(httpClient)
    private val kuGou = KuGouLyrics(httpClient)
    private val lrcRed = LrcRedLyrics(httpClient)
    private val lyricsCache = LruCache<String, Lyrics?>(200)
    private val lyricsMutex = Mutex()

    /** 歌詞を探す順番（設定の「歌詞の取得元」で有効なもの）。 */
    var lyricsSourcesProvider: () -> List<String> = { SourceIds.lyricsBuiltins }

    /** 順番に関係なく、同期歌詞を優先するか。 */
    var preferSyncedLyricsProvider: () -> Boolean = { true }

    /**
     * 曲の歌詞。設定の順番で取得元を試す。「同期歌詞を優先」なら、
     * 同期歌詞が見つかるまで次の取得元も試し、なければ最初に見つかった歌詞を使う。
     * 見つからなければ null。
     */
    suspend fun lyrics(song: Song): Lyrics? {
        val order = lyricsSourcesProvider()
        val preferSynced = preferSyncedLyricsProvider()
        val key = song.videoId + "|" + order.joinToString(",") + "|" + preferSynced
        lyricsMutex.withLock { if (key in lyricsCache) return lyricsCache[key] }
        var firstPlain: Lyrics? = null
        var result: Lyrics? = null
        var anyFailed = false
        for (id in order) {
            val found = runCatchingCancellable {
                when (id) {
                    SourceIds.LRCLIB -> lrcLib.find(song)
                    SourceIds.YT_MUSIC -> youTubeMusicLyrics(song.videoId)
                    SourceIds.KUGOU -> kuGou.find(song)
                    SourceIds.LRC_RED -> lrcRed.find(song)
                    else -> null
                }
            }.onFailure { anyFailed = true }.getOrNull()?.takeUnless { it.isBlank } ?: continue
            if (found.synced || !preferSynced) {
                result = found
                break
            }
            if (firstPlain == null) firstPlain = found
        }
        // 同期歌詞がどこにもなければ、見つかった中でいちばん上の取得元の歌詞
        if (result == null) result = firstPlain
        // 通信の失敗で見つからなかったときは覚えない（覚えると、つながってからも「歌詞なし」のままになる）。
        // 同期歌詞を探す途中で失敗したときも、次は同期歌詞が見つかるかもしれないので覚えない。
        if (!anyFailed || (result != null && (result.synced || !preferSynced))) {
            lyricsMutex.withLock { lyricsCache[key] = result }
        }
        return result
    }

    private suspend fun youTubeMusicLyrics(videoId: String): Lyrics? {
        val next = innerTube.next(client, videoId = videoId).json()
        val browseId = ExtraParsers.lyricsBrowseId(next) ?: return null
        return ExtraParsers.lyrics(innerTube.browse(client, browseId = browseId, setLogin = isLoggedIn).json())
    }

    // ---------- コメント ----------

    /** 曲（動画）のコメントの最初のページ。コメントがオフなら空。 */
    suspend fun comments(videoId: String): CommentPage {
        val page = innerTube.next(YouTubeClient.WEB, videoId = videoId).json()
        val token = ExtraParsers.commentsToken(page) ?: return CommentPage(emptyList(), null)
        return moreComments(token)
    }

    suspend fun moreComments(continuation: String): CommentPage =
        ExtraParsers.comments(innerTube.next(YouTubeClient.WEB, continuation = continuation).json())

    // ---------- 再生URLの解決 ----------

    // 曲IDと音質ごとに覚えておく（再生とダウンロードで音質が違うことがある）
    private data class StreamKey(val videoId: String, val quality: StreamQuality, val sources: String, val keepOriginal: Boolean)
    private val streamCache = LruCache<StreamKey, ResolvedStream>(100)
    private val inFlight = mutableMapOf<StreamKey, Deferred<ResolvedStream>>()
    private val streamMutex = Mutex()
    private var prewarmJob: Job? = null

    /**
     * 再生の準備（プレイヤーのスクリプトの取得・解析など）を先に済ませる。
     * これをしないと、起動して最初の1曲の再生開始に10秒以上かかる。
     */
    fun prewarm() {
        if (prewarmJob?.isActive == true) return
        prewarmJob = scope.launch { runCatchingCancellable { extractor.prewarm() } }
    }

    /** 次に再生する曲のURLを、裏で先に取得しておく。 */
    fun preload(videoId: String) {
        scope.launch { runCatchingCancellable { resolveStream(videoId) } }
    }

    /**
     * 再生URLを取得する。同じ曲を同時に頼まれても通信は1回だけで、
     * 別の曲どうしは並行して取得する。
     */
    suspend fun resolveStream(videoId: String, requested: StreamQuality = qualityProvider()): ResolvedStream {
        val quality = effectiveQuality(requested)
        val sources = songSourcesProvider()
        val keepOriginal = keepOriginalProvider()
        val key = StreamKey(videoId, quality, sources.joinToString(",") { it.signature }, keepOriginal)
        val job = streamMutex.withLock {
            val now = Clock.System.now().toEpochMilliseconds()
            streamCache[key]
                ?.takeIf { (it.expiresAtEpochMs ?: Long.MAX_VALUE) - now > 60_000 }
                ?.let { return it }
            inFlight[key] ?: scope.async {
                // 頼んだ側が途中でやめても取得は続け、終わったら（失敗でも）自分で片付ける。
                // 頼んだ側の後始末に任せると、取り消されたときに終わった取得が残り、
                // 古い失敗や期限切れの URL を次に頼んだ人へ返してしまう。
                try {
                    resolveFromSources(videoId, quality, sources, keepOriginal).also { resolved ->
                        streamMutex.withLock { streamCache[key] = resolved }
                    }
                } finally {
                    withContext(NonCancellable) { streamMutex.withLock { inFlight.remove(key) } }
                }
            }.also { inFlight[key] = it }
        }
        return job.await()
    }

    /**
     * 今の通信状態で使う音質。Android では Wi-Fi かモバイルデータかで設定を切り替える。
     */
    var qualityProvider: () -> StreamQuality = { StreamQuality.High }

    /** 「高音質」の音源が使えるか。端末によっては再生できないので、そのときは false を返す。 */
    var highQualityAllowedProvider: () -> Boolean = { true }

    /** 実際に使う音質。高音質が使えない端末では、高音質の代わりに「自動」にする。 */
    fun effectiveQuality(requested: StreamQuality = qualityProvider()): StreamQuality =
        if (requested == StreamQuality.High && !highQualityAllowedProvider()) StreamQuality.Auto else requested

    /** 曲の音声を取る順番（設定の「曲の取得元」で有効なもの）。 */
    var songSourcesProvider: () -> List<StreamSource> = { listOf(StreamSource.YouTubeMusic, StreamSource.YouTube) }

    /** 登録されている動画の音声をそのまま流すか（設定の「登録されている音源をそのまま流す」）。 */
    var keepOriginalProvider: () -> Boolean = { false }

    /** 曲名やアーティスト名（アドオンや、音源版・MV版を探すのに使う）。再生キューに入れた曲を覚えておく。 */
    private val songHints = LruCache<String, Song>(1000)

    fun rememberSong(song: Song) {
        if (song.title.isBlank()) return
        scope.launch { streamMutex.withLock { songHints[song.videoId] = song } }
    }

    private val versionCache = LruCache<Pair<String, Boolean>, String?>(500)
    private val addonClient = SongAddonClient(httpClient)

    /** 取得元を順番に試す。 */
    private suspend fun resolveFromSources(
        videoId: String,
        quality: StreamQuality,
        sources: List<StreamSource>,
        keepOriginal: Boolean,
    ): ResolvedStream {
        if (sources.isEmpty()) error(tr("曲の取得元がすべてオフになっています（設定 → 曲の取得元）", "All song sources are turned off (Settings → Song sources)", "كل مصادر الأغاني متوقفة (الإعدادات ← مصادر الأغاني)", "Ĉiuj fontoj de kantoj estas malŝaltitaj (Agordoj → Fontoj de kantoj)"))
        val hint = streamMutex.withLock { songHints[videoId] }
        var original: Result<YouTubeAudio>? = null
        suspend fun original(): YouTubeAudio =
            (original ?: runCatchingCancellable { extractYouTube(videoId, quality) }.also { original = it }).getOrThrow()
        val failures = mutableListOf<String>()
        for (source in sources) {
            try {
                val resolved = when (source) {
                    StreamSource.YouTubeMusic, StreamSource.YouTube -> {
                        val wantSong = source == StreamSource.YouTubeMusic
                        val base = runCatchingCancellable { original() }.getOrNull()
                        if (base != null && (keepOriginal || base.isSong(wantSong))) {
                            base.stream
                        } else if (keepOriginal) {
                            // 別の動画では代わりにしない。取れなかった理由をそのまま伝える
                            original().stream
                        } else {
                            // 曲そのものが求める版でなければ、同じ曲の音源版・MV版を探す
                            val info = hint ?: base?.asSong(videoId) ?: error(tr("曲の情報がありません", "No song details", "لا توجد تفاصيل للأغنية", "Neniuj detaloj pri la kanto"))
                            val otherId = findVersion(info, wantSong) ?: error(tr("見つかりませんでした", "Not found", "لم يُعثر على شيء", "Nenio trovita"))
                            val other = extractYouTube(otherId, quality)
                            if (!other.isSong(wantSong)) error(tr("見つかりませんでした", "Not found", "لم يُعثر على شيء", "Nenio trovita"))
                            other.stream.copy(videoId = videoId, sourceVideoId = otherId)
                        }
                    }
                    is StreamSource.Addon -> {
                        val info = hint ?: runCatchingCancellable { original() }.getOrNull()?.asSong(videoId) ?: Song(videoId, "", "")
                        addonClient.resolve(source, info) ?: error(tr("見つかりませんでした", "Not found", "لم يُعثر على شيء", "Nenio trovita"))
                    }
                }
                return resolved.copy(
                    videoId = videoId,
                    quality = quality.name,
                    sourceId = source.id,
                    // そのまま流す設定なら、どの取得元でも登録されている動画の音声
                    sourceLabel = if (keepOriginal && source !is StreamSource.Addon) {
                        tr("登録されている動画", "Saved video", "الفيديو المحفوظ", "Konservita filmeto")
                    } else {
                        source.label
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += source.label
            }
        }
        // どれも駄目なら、元の動画の取得の失敗理由を伝える
        original?.exceptionOrNull()?.let { throw it }
        error(tr("どの取得元からも取得できませんでした（${failures.joinToString("、")}）", "Couldn't get the song from any source (${failures.joinToString(", ")})", "تعذّر الحصول على الأغنية من أي مصدر (${failures.joinToString("، ")})", "Ne eblis akiri la kanton el iu ajn fonto (${failures.joinToString(", ")})"))
    }

    /** YouTube から取った音声と、その動画の種類（音源・MVなど）。 */
    private class YouTubeAudio(
        val stream: ResolvedStream,
        val musicVideoType: String?,
        val title: String?,
        val author: String?,
        val durationSeconds: Long?,
    ) {
        /** 音源版（曲）か。MV やユーザーの動画なら false。種類がわからなければどちらとしても使う。 */
        fun isSong(wantSong: Boolean): Boolean {
            val type = musicVideoType ?: return true
            val isVideo = type == "MUSIC_VIDEO_TYPE_OMV" || type == "MUSIC_VIDEO_TYPE_UGC"
            return if (wantSong) !isVideo else isVideo
        }

        fun asSong(videoId: String): Song? = title?.let {
            Song(videoId, it, author?.removeSuffix(" - Topic").orEmpty(), durationText = durationSeconds?.let(SongText::formatDuration))
        }
    }

    /**
     * 同じ曲の音源版（[wantSong]）または MV 版を、YouTube Music の検索で探す。
     * 別バージョン（インスト・ライブなど）や長さが合わないものは使わず、いちばん近いものを選ぶ（[SongMatch.pick]）。
     */
    private suspend fun findVersion(song: Song, wantSong: Boolean): String? {
        val cacheKey = song.videoId to wantSong
        streamMutex.withLock { if (cacheKey in versionCache) return versionCache[cacheKey] }
        val found = searchVersion(song, wantSong)?.videoId
        streamMutex.withLock { versionCache[cacheKey] = found }
        return found
    }

    /** [findVersion] の検索と選択（覚えておかない）。良い候補がなければ null。 */
    internal suspend fun searchVersion(song: Song, wantSong: Boolean): Song? {
        val title = SongText.cleanTitle(song.title)
        val artist = SongText.mainArtist(song.artists)
        val params = if (wantSong) SEARCH_SONGS else SEARCH_VIDEOS
        val results = innerTube.search(client, query = "$title $artist".trim(), params = params, setLogin = isLoggedIn).json()
        val candidates = Parsers.search(results).flatMap { it.items }.filterIsInstance<MusicItem.SongItem>().map { it.song }
        // 音源を探すなら元は MV、MV を探すなら元は音源
        val rule = if (wantSong) SongMatch.DurationRule.OriginalIsVideo else SongMatch.DurationRule.CandidateIsVideo
        return SongMatch.pick(song, candidates, rule)
    }

    private val videoTypeCache = LruCache<String, String?>(500)

    /** 曲（動画）の再生回数。取得できなければ null。 */
    suspend fun viewCount(videoId: String): Long? {
        val fromMusic = runCatchingCancellable {
            innerTube.player(client, videoId).json().findFirst("videoDetails")?.get("viewCount").str?.toLongOrNull()
        }.getOrNull()
        // YouTube Music のクライアントで返ってこないときは、通常の YouTube から取る
        return fromMusic ?: innerTube.player(YouTubeClient.WEB, videoId).json().findFirst("videoDetails")?.get("viewCount").str?.toLongOrNull()
    }

    /**
     * 動画の種類（MUSIC_VIDEO_TYPE_ATV＝音源、_OMV＝公式MV、_UGC＝ユーザーの動画 など）。
     * 再生URLの取得に使うクライアントによっては返ってこないので、YouTube Music の情報から調べる。
     */
    private suspend fun musicVideoTypeOf(videoId: String): String? {
        streamMutex.withLock { if (videoId in videoTypeCache) return videoTypeCache[videoId] }
        val fromPlayer = runCatchingCancellable {
            innerTube.player(client, videoId).json().findFirst("videoDetails")?.get("musicVideoType").str
        }.getOrNull()
        if (fromPlayer != null) {
            streamMutex.withLock { videoTypeCache[videoId] = fromPlayer }
            return fromPlayer
        }
        val fromNext = runCatchingCancellable {
            innerTube.next(client, videoId = videoId, playlistId = "RDAMVM$videoId").json()
                .findAll("playlistPanelVideoRenderer")
                .firstOrNull { it["videoId"].str == videoId }
                ?.findFirst("musicVideoType").str
        }
        // 通信の失敗で分からなかったときは覚えない（次の再生で調べ直す）
        fromNext.onSuccess { type -> streamMutex.withLock { videoTypeCache[videoId] = type } }
        return fromNext.getOrNull()
    }

    private suspend fun extractYouTube(videoId: String, quality: StreamQuality): YouTubeAudio = coroutineScope {
        // 種類の確認は、再生URLの取得と同時に進める
        val typeJob = async { musicVideoTypeOf(videoId) }
        val audio = extractYouTubeStream(videoId, quality)
        if (audio.musicVideoType != null) {
            typeJob.cancel()
            audio
        } else {
            YouTubeAudio(audio.stream, typeJob.await(), audio.title, audio.author, audio.durationSeconds)
        }
    }

    /** 「ログインが必要」と断られた曲と、そのときの詳細。同じ曲の2回目以降は、ライブラリが詳細を返さないことがある。 */
    private val refusals = LruCache<String, String>(100)

    private suspend fun streamFailure(videoId: String, e: StreamResolveException): IllegalStateException {
        val details = if (isLoginRefusal(e)) {
            describeFailure(e).also { streamMutex.withLock { refusals[videoId] = it } }
        } else if (e.diagnostics == null && e.reason == StreamResolveException.Reason.UNAVAILABLE) {
            streamMutex.withLock { refusals[videoId] }
        } else {
            null
        }
        return if (details != null) StreamRefusedException(loginRefusalMessage(details), e) else IllegalStateException(describeFailure(e), e)
    }

    private suspend fun extractYouTubeStream(videoId: String, quality: StreamQuality): YouTubeAudio {
        val excluded = mutableSetOf<String>()
        repeat(3) {
            val stream = try {
                extractor.extract(
                    videoId = videoId,
                    hints = ContentHints(wantVideo = false),
                    excludedClients = excluded,
                    audioQuality = when (quality) {
                        StreamQuality.High -> AudioQuality.HIGH
                        StreamQuality.Auto -> AudioQuality.AUTO
                        StreamQuality.Low -> AudioQuality.LOW
                    },
                )
            } catch (e: StreamResolveException) {
                throw streamFailure(videoId, e)
            } ?: error(tr("再生できるストリームが見つかりませんでした", "No playable stream found", "لم يُعثر على بث قابل للتشغيل", "Neniu ludebla fluo troviĝis"))

            // SABR方式（独自の分割配信）はまだ未対応なので、別のクライアントで取り直す
            if (stream.sabrBootstrap != null || stream.audioUrl.isBlank()) {
                excluded += stream.profileId
                return@repeat
            }
            val meta = stream.mediaMetadata
            return YouTubeAudio(ResolvedStream(
                videoId = videoId,
                url = stream.audioUrl,
                headers = stream.headers,
                contentLength = stream.contentLengthBytes,
                mimeType = stream.mimeType,
                chunkSize = stream.rangeChunkSizeBytes.coerceIn(256L * 1024, 1024L * 1024),
                expiresAtEpochMs = stream.expiresAt?.toEpochMilliseconds(),
                loudnessDb = stream.loudnessDb ?: stream.perceptualLoudnessDb,
                quality = quality.name,
                itag = stream.itag,
                codecs = stream.codecs,
                bitrate = stream.bitrate,
                sampleRate = stream.sampleRate,
                clientName = stream.clientName,
            ), meta?.musicVideoType, meta?.title, meta?.author, meta?.durationSeconds)
        }
        error(tr("対応している形式のストリームが見つかりませんでした", "No stream in a supported format found", "لم يُعثر على بث بتنسيق مدعوم", "Neniu fluo en subtenata formato troviĝis"))
    }

    /**
     * 取得の失敗に、実際に問い合わせた方式ごとの結果を添える（例: 「VISIONOS=playability:LOGIN_REQUIRED」）。
     * 回線によって YouTube の答えが変わることがあり、メッセージだけでは原因がわからないため。
     */
    private fun describeFailure(e: StreamResolveException): String {
        val tried = e.diagnostics?.attempts.orEmpty()
            .filterNot { it.outcome.startsWith("selection:") }
            .map { "${it.clientName}=${it.outcome}" }
            .distinct()
        return if (tried.isEmpty()) e.message.orEmpty() else "${e.message} (${tried.joinToString(", ")})"
    }

    /** URLの期限切れ（HTTP 403など）のときに呼び、次回は取り直す。 */
    suspend fun invalidateStream(videoId: String) {
        streamMutex.withLock { streamCache.removeIf { it.videoId == videoId } }
    }

    private companion object {
        /** 検索の絞り込み（曲だけ・動画だけ）。 */
        const val SEARCH_SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
        const val SEARCH_VIDEOS = "EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D"
    }

    fun close() {
        scope.cancel()
        innerTube.close()
        httpClient.close()
    }

    private suspend fun HttpResponse.json(): JsonElement {
        val body = bodyAsText()
        if (!status.isSuccess()) error(tr("YouTube Music の通信に失敗しました (HTTP ${status.value})", "Request to YouTube Music failed (HTTP ${status.value})", "فشل الطلب إلى YouTube Music (HTTP ${status.value})", "Peto al YouTube Music malsukcesis (HTTP ${status.value})"))
        return json.parseToJsonElement(body)
    }
}
