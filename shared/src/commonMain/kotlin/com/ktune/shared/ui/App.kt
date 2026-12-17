package com.ktune.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ktune.shared.download.Downloads
import com.ktune.shared.i18n.I18n
import com.ktune.shared.i18n.Tr
import com.ktune.shared.i18n.tr
import com.ktune.shared.model.ArtistLink
import com.ktune.shared.model.ArtistShelf
import com.ktune.shared.model.AccountInfo
import com.ktune.shared.model.CollectionKind
import com.ktune.shared.model.CollectionPage
import com.ktune.shared.model.CommentPage
import com.ktune.shared.model.MusicItem
import com.ktune.shared.model.Song
import com.ktune.shared.model.SongSort
import com.ktune.shared.network.NetworkShares
import com.ktune.shared.network.SmbServer
import com.ktune.shared.network.SmbSongs
import com.ktune.shared.player.PlaybackDetails
import com.ktune.shared.player.PlayerController
import com.ktune.shared.player.SleepTimer
import com.ktune.shared.session.AccountStore
import com.ktune.shared.session.SavedAccount
import com.ktune.shared.settings.AppSettings
import com.ktune.shared.settings.EqualizerInfo
import com.ktune.shared.storage.LocalPlaylistStore
import com.ktune.shared.storage.PinStore
import com.ktune.shared.storage.SearchHistoryStore
import com.ktune.shared.storage.SharedPlaylistStore
import com.ktune.shared.update.AppUpdate
import com.ktune.shared.update.UpdateChecker
import com.ktune.shared.util.LruCache
import com.ktune.shared.util.runCatchingCancellable
import com.ktune.shared.youtube.MAX_MIX_SONGS
import com.ktune.shared.youtube.PlaylistRef
import com.ktune.shared.youtube.YouTubeMusic
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private enum class Tab(private val labelTr: Tr, val icon: ImageVector) {
    Home(Tr("ホーム", "Home", "الرئيسية", "Hejmo"), Icons.Default.Home),
    Search(Tr("検索", "Search", "بحث", "Serĉi"), Icons.Default.Search),
    Library(Tr("ライブラリ", "Library", "المكتبة", "Biblioteko"), Icons.Default.LibraryMusic),
    ;

    val label: String get() = labelTr.text
}

/** タブの上に重ねて開く画面。 */
private sealed interface Route {
    /** [fromPlayer] なら再生画面から開いたもので、戻ると再生画面に戻る。 */
    data class Collection(
        val item: MusicItem.CollectionItem,
        val fromPlayer: Boolean = false,
        /** アーティストの画面の中身と位置。アルバムなどを開いて戻ったとき、読み込み直さずに元の位置から見せる。 */
        val artistState: ArtistPageState = ArtistPageState(),
    ) : Route
    /** アーティストの画面の棚の「すべて表示」。 */
    data class Shelf(val shelf: ArtistShelf, val state: ShelfState = ShelfState()) : Route
    data object Account : Route
    data object Settings : Route
    data object Equalizer : Route
    data object LyricsSources : Route
    data object SongSources : Route
    data object Licenses : Route
    data class LocalPlaylist(val id: String) : Route
    data class SmbFolder(val serverId: String, val path: String) : Route
}


/** 共有フォルダの追加・編集のダイアログ。 */
private sealed interface SmbDialog {
    data object Add : SmbDialog
    data class Edit(val server: SmbServer) : SmbDialog
}

/** プラットフォームごとの機能。無いものは null。 */
class PlatformFeatures(
    val appVersion: String = "",
    /** 再生デバイス（スピーカー・Bluetoothなど）を選ぶ画面を開く。 */
    val openOutputSwitcher: (() -> Unit)? = null,
    /** 端末のイコライザー。無ければ null。 */
    val equalizer: EqualizerInfo? = null,
    /** 再生中の曲の音声の情報（音質・正規化の量など）。 */
    val playbackDetails: StateFlow<PlaybackDetails?>? = null,
    /** 曲のダウンロード。対応していない環境では null。 */
    val downloads: Downloads? = null,
    /** 共有フォルダ（SMB）への接続。対応していない環境では null。 */
    val networkShares: NetworkShares? = null,
    /** スリープタイマー。対応していない環境では null。 */
    val sleepTimer: SleepTimer? = null,
)

/**
 * アプリのルート画面。Android・PCで共通。
 * ログイン画面と再生の仕組みだけはプラットフォーム側から受け取る。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KtuneApp(
    youTube: YouTubeMusic,
    player: PlayerController,
    pinStore: PinStore,
    sharedPlaylistStore: SharedPlaylistStore,
    searchHistoryStore: SearchHistoryStore,
    settings: AppSettings,
    playlistStore: LocalPlaylistStore,
    accountStore: AccountStore,
    onLoginClick: () -> Unit,
    platform: PlatformFeatures = PlatformFeatures(),
) {
    val appSettings by settings.state.collectAsState()
    KtuneTheme(appSettings) {
        val session by youTube.session.collectAsState()
        val playerState by player.state.collectAsState()
        val pins by pinStore.pins.collectAsState()
        val sharedPlaylists by sharedPlaylistStore.playlists.collectAsState()
        val localPlaylists by playlistStore.playlists.collectAsState()
        val playlistDialogs = remember { PlaylistDialogState() }
        val smbServers = platform.networkShares?.servers?.collectAsState()?.value
        var smbDialog by remember { mutableStateOf<SmbDialog?>(null) }
        // YouTube Music のプレイリストの作成・削除のダイアログ
        var creatingYouTubePlaylist by remember { mutableStateOf(false) }
        // URL からプレイリスト・ミックスリストを取り込むダイアログ
        var importingPlaylist by remember { mutableStateOf(false) }
        // ライブラリで選んでいるタブ（プレイリストを開いて戻っても同じタブにする）
        val libraryTabs = remember { LibraryTabs() }
        // 検索の言葉・結果（開いて戻っても消えないようにする）と、検索の履歴
        val searchState = remember { SearchState() }
        val searchHistory by searchHistoryStore.queries.collectAsState()
        // 「共有」のプレイリストの名前・画像を読み込み直している（引っ張って更新）
        var sharedRefreshing by remember { mutableStateOf(false) }
        var deletingYouTubePlaylist by remember { mutableStateOf<MusicItem.CollectionItem?>(null) }
        // 手で並べ替えている画面（[reorderKey]）。ほかの画面へ移ったら終わる
        var reorderingKey by remember { mutableStateOf<String?>(null) }
        val downloadEntries = platform.downloads?.entries?.collectAsState()?.value
        val downloadStates = remember(downloadEntries) { downloadEntries?.associateBy { it.song.videoId } }
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }

        var tab by remember { mutableStateOf(Tab.Home) }
        val stack = remember { mutableStateListOf<Route>() }
        var nowPlayingOpen by remember { mutableStateOf(false) }
        /** 再生画面を開いた回数。開くたびに画面を作り直す（下にスワイプして閉じた位置が残らないように）。 */
        var nowPlayingOpenCount by remember { mutableIntStateOf(0) }
        fun openNowPlaying() {
            nowPlayingOpenCount++
            nowPlayingOpen = true
        }
        var infoSong by remember { mutableStateOf<Song?>(null) }
        // アーティストが何人もいる曲で、どのアーティストを開くか選んでいる
        var choosingArtist by remember { mutableStateOf<List<ArtistLink>?>(null) }
        var artistJob by remember { mutableStateOf<Job?>(null) }
        fun openArtistPage(artist: ArtistLink) {
            // もう開いているアーティストなら、重ねて開かない
            if ((stack.lastOrNull() as? Route.Collection)?.item?.browseId != artist.browseId) {
                val item = MusicItem.CollectionItem(artist.browseId, artist.name, "", null, CollectionKind.Artist)
                stack += Route.Collection(item, fromPlayer = nowPlayingOpen)
            }
            nowPlayingOpen = false
        }
        /** 1つ前の画面に戻る。 */
        fun goBack() {
            val closed = stack.removeLastOrNull()
            if (closed is Route.Collection && closed.fromPlayer) openNowPlaying()
        }

        val (home, retryHome) = rememberLoad(session, I18n.language) { youTube.home() }
        val libraryLoad = rememberRefreshableLoad(session) { if (session != null) youTube.libraryPlaylists() else emptyList() }
        val library = libraryLoad.load
        val retryLibrary = libraryLoad.refresh
        val (account, _) = rememberLoad(session) { youTube.account() }
        val savedAccounts by accountStore.accounts.collectAsState()
        val activeAccountId by accountStore.activeId.collectAsState()
        // 名前やアイコンを取得できたら、アカウントの一覧に保存しておく
        LaunchedEffect(account, activeAccountId) {
            val info = (account as? Load.Ready)?.value ?: return@LaunchedEffect
            activeAccountId?.let { accountStore.updateInfo(it, info) }
        }

        // プレイリストの全曲（まだ読み込んでいない続きも含む）。何度も取りに行かないよう、最近開いたものだけ覚えておく。
        // アカウントを切り替えたら中身が変わるので、覚え直す
        val fullLists = remember(session) { LruCache<String, Deferred<List<Song>>>(20) }
        /** [page] とその続きの全曲。続きを取れなかったときは取れた分だけ返し、覚えない（次に開いたとき取り直す）。 */
        fun allSongsAsync(browseId: String, page: suspend () -> CollectionPage?): Deferred<List<Song>> = scope.async {
            val first = page() ?: return@async emptyList()
            val rest = runCatchingCancellable { youTube.collectionRest(first) }
            if (rest.isFailure && fullLists[browseId] === coroutineContext[Job]) fullLists.removeIf { it == browseId }
            (first.songs + rest.getOrDefault(emptyList())).distinctBy { it.videoId }
        }
        fun fullSongs(browseId: String, page: CollectionPage): Deferred<List<Song>> =
            fullLists.getOrPut(browseId) { allSongsAsync(browseId) { page } }
        /**
         * 自分のプレイリストを変える。変更が終わってから YouTube の今の中身で全曲を取り直す
         * （開いたときの古い一覧を覚えたままだと、「すべて再生」で消した曲が流れたり、並べ替える前の順になったりする）。
         * 取り直せなかったときは [fallback] の曲を使う。
         */
        fun editYouTubePlaylist(browseId: String, fallback: CollectionPage?, edit: suspend () -> Unit) {
            val editing = scope.launch { edit() }
            fullLists[browseId] = allSongsAsync(browseId) {
                editing.join()
                runCatchingCancellable { youTube.collection(browseId) }.getOrNull() ?: fallback
            }
        }

        fun toast(message: String) {
            scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(message) }
        }

        /** 「共有」のプレイリストの名前・画像を、YouTube の今の内容に合わせる。読めなかったもの（削除・非公開など）はそのまま。 */
        fun refreshShared() {
            if (sharedRefreshing || sharedPlaylists.isEmpty()) return
            scope.launch {
                sharedRefreshing = true
                try {
                    sharedPlaylists.map { item ->
                        async {
                            runCatchingCancellable { youTube.collection(item.browseId) }.getOrNull()
                                ?.let { p -> sharedPlaylistStore.refresh(item.browseId, p.title, p.subtitle, p.thumbnailUrl) }
                        }
                    }.awaitAll()
                } finally {
                    sharedRefreshing = false
                }
            }
        }

        // 曲を追加できる YouTube Music のプレイリスト。「高く評価した曲」（LM）は追加先にしない
        fun List<MusicItem.CollectionItem>.addable() =
            filter { it.kind == CollectionKind.Playlist && it.browseId.startsWith("VL") && it.browseId != "VLLM" }
        // 「プレイリストに追加」に出す YouTube Music のプレイリスト（読み込み中・失敗も伝える）。ログインしていなければ null
        val addableYouTubePlaylists: Load<List<MusicItem.CollectionItem>>? = if (session == null) null else when (val l = library) {
            is Load.Ready -> Load.Ready(l.value.addable())
            is Load.Failed -> l
            Load.Loading -> Load.Loading
        }
        // 「プレイリストに追加」を開いたときにライブラリの読み込みに失敗していたら、読み込み直す
        val addingSongs = playlistDialogs.adding != null
        LaunchedEffect(addingSongs) { if (addingSongs && library is Load.Failed) retryLibrary() }

        // 新しいバージョンのお知らせ。起動したときに1回だけ調べる
        var availableUpdate by remember { mutableStateOf<AppUpdate?>(null) }
        LaunchedEffect(Unit) {
            if (!settings.state.value.checkUpdates) return@LaunchedEffect
            val update = runCatchingCancellable { UpdateChecker.check(platform.appVersion) }.getOrNull()
            if (update != null && update.tag != settings.state.value.skippedUpdate) availableUpdate = update
        }
        fun checkUpdateNow() {
            if (UpdateChecker.parseVersion(platform.appVersion) == null) {
                toast(tr("開発版では確認できません", "Can't check in a development build", "لا يمكن التحقق في نسخة التطوير", "Ne eblas kontroli en disvolva versio"))
                return
            }
            scope.launch {
                val result = runCatchingCancellable { UpdateChecker.check(platform.appVersion) }
                when {
                    result.isFailure -> toast(tr("確認できませんでした", "Couldn't check", "تعذّر التحقق", "Ne eblis kontroli"))
                    result.getOrNull() == null -> toast(tr("最新のバージョンです", "You're on the latest version", "لديك أحدث إصدار", "Vi havas la plej novan version"))
                    else -> availableUpdate = result.getOrNull()
                }
            }
        }

        fun switchAccount(id: String) {
            if (id == activeAccountId) return
            val target = accountStore.switchTo(id) ?: return
            youTube.applySession(target.session)
            stack.clear()
            toast(tr("${target.info?.name ?: "アカウント"} に切り替えました", "Switched to ${target.info?.name ?: "account"}", "تم التبديل إلى ${target.info?.name ?: "الحساب"}", "Ŝanĝis al ${target.info?.name ?: "konto"}"))
        }

        fun removeAccount(id: String) {
            val wasActive = id == activeAccountId
            val next = accountStore.remove(id)
            if (wasActive) {
                youTube.applySession(next?.session)
                stack.clear()
            }
            toast(if (wasActive && next != null) tr("ログアウトし、${next.info?.name ?: "別のアカウント"} に切り替えました", "Logged out and switched to ${next.info?.name ?: "another account"}", "تم تسجيل الخروج والتبديل إلى ${next.info?.name ?: "حساب آخر"}", "Elsalutis kaj ŝanĝis al ${next.info?.name ?: "alia konto"}") else tr("ログアウトしました", "Logged out", "تم تسجيل الخروج", "Elsalutis"))
        }

        val songActions = remember(player) {
            object : SongActions {
                override fun playNext(songs: List<Song>) {
                    player.playNext(songs); toast(tr("次に再生します", "Playing next", "سيُشغَّل تاليًا", "Ludos poste"))
                }

                override fun addToQueue(songs: List<Song>) {
                    player.addToQueue(songs); toast(tr("再生キューに追加しました", "Added to queue", "أُضيفت إلى قائمة التشغيل", "Aldonita al la vico"))
                }

                override fun showInfo(song: Song) {
                    infoSong = song
                }

                override fun download(songs: List<Song>) {
                    val downloads = platform.downloads ?: return
                    downloads.download(songs)
                    val wifiOnly = settings.state.value.downloadWifiOnly
                    toast(
                        (if (songs.size == 1) tr("ダウンロードを開始しました", "Download started", "بدأ التنزيل", "Elŝuto komenciĝis") else tr("${songs.size}曲のダウンロードを開始しました", "Started downloading ${songs.size} songs", "بدأ تنزيل الأغاني (${songs.size})", "Komencis elŝuti ${songs.size} kantojn")) +
                            if (wifiOnly) tr("（Wi-Fi のときだけ）", " (on Wi-Fi only)", " (عبر Wi-Fi فقط)", " (nur per Wi-Fi)") else "",
                    )
                }

                override fun addToPlaylist(songs: List<Song>) {
                    if (songs.isNotEmpty()) playlistDialogs.adding = songs
                }

                override fun openArtist(song: Song) {
                    artistJob?.cancel()
                    artistJob = scope.launch {
                        // すぐに見つからないときだけ、調べていることを伝える
                        val notice = launch {
                            delay(700)
                            toast(tr("アーティストを調べています…", "Looking up the artist…", "جارٍ البحث عن الفنان…", "Serĉante la artiston…"))
                        }
                        // 共有フォルダの曲には、アーティストのページがない
                        val result = runCatchingCancellable { if (SmbSongs.isSmb(song.videoId)) emptyList() else youTube.songArtists(song.videoId) }
                        // 「調べています」を出していたら、結果が出たので消す
                        if (notice.isCompleted) snackbar.currentSnackbarData?.dismiss() else notice.cancel()
                        val artists = result.getOrNull()
                        when {
                            artists == null -> toast(tr("アーティストを調べられませんでした。通信状態を確かめてください", "Couldn't look up the artist. Check your connection", "تعذّر البحث عن الفنان. تحقّق من الاتصال", "Ne eblis serĉi la artiston. Kontrolu la konekton"))
                            artists.isEmpty() -> toast(tr("この曲のアーティストのページは見つかりませんでした", "No artist page found for this song", "لم يُعثر على صفحة فنان لهذه الأغنية", "Neniu artista paĝo trovita por ĉi tiu kanto"))
                            artists.size == 1 -> openArtistPage(artists.single())
                            else -> choosingArtist = artists
                        }
                    }
                }

                override fun removeDownload(song: Song) {
                    platform.downloads?.remove(listOf(song.videoId))
                    toast(tr("ダウンロードを削除しました", "Download removed", "أُزيل التنزيل", "Elŝuto forigita"))
                }
            }
        }

        /**
         * 曲一覧から1曲選んだとき：一覧の全曲をキューに入れ、選んだ曲から再生する。
         * 選んだ曲より前の曲もキューに残るので、「前の曲」で戻れる。
         */
        fun playFromList(songs: List<Song>, index: Int) {
            player.playQueue(songs, index)
        }

        /** 曲一覧の「再生」「シャッフル」と曲のタップ。シャッフルなら一覧の全曲を並べ替えて入れる。 */
        fun playSongs(songs: List<Song>, index: Int, shuffle: Boolean) {
            if (shuffle) player.playQueue(songs, 0, shuffle = true) else playFromList(songs, index)
        }

        fun openItem(item: MusicItem, siblings: List<MusicItem> = emptyList()) {
            when (item) {
                is MusicItem.SongItem -> {
                    val songs = siblings.filterIsInstance<MusicItem.SongItem>().map { it.song }
                    val index = songs.indexOfFirst { it.videoId == item.song.videoId }
                    if (index >= 0) playFromList(songs, index) else player.playQueue(listOf(item.song))
                }
                is MusicItem.CollectionItem -> stack += Route.Collection(item)
            }
        }

        PlatformBackHandler(enabled = nowPlayingOpen || stack.isNotEmpty() || reorderingKey != null) {
            when {
                nowPlayingOpen -> nowPlayingOpen = false
                reorderingKey != null -> reorderingKey = null
                else -> goBack()
            }
        }

        CompositionLocalProvider(LocalSongActions provides songActions, LocalDownloadStates provides downloadStates) {
            Box(Modifier.fillMaxSize()) {
                val route = stack.lastOrNull()
                // 開いているプレイリストの読み込み結果（上部バーのメニューでも使う）
                val collectionRoute = route as? Route.Collection
                val (page, retryPage) = rememberLoad(collectionRoute?.item?.browseId, session) {
                    collectionRoute?.let { r ->
                        r.artistState.page ?: youTube.collection(r.item.browseId).also { if (it.artist != null) r.artistState.page = it }
                    }
                }
                // 「共有」のプレイリストを開いたら、一覧に出す名前・画像も今の内容にする
                LaunchedEffect(page) {
                    val p = (page as? Load.Ready)?.value ?: return@LaunchedEffect
                    collectionRoute?.item?.browseId?.let { sharedPlaylistStore.refresh(it, p.title, p.subtitle, p.thumbnailUrl) }
                }
                // 開いているプレイリストの曲の並べ方。プレイリストごとに保存して、次に起動したときも同じ並べ方にする
                val collectionId = collectionRoute?.item?.browseId
                val collectionSort = collectionId?.let { appSettings.collectionSorts[it] }?.forPlaylist() ?: SongSort.Default
                fun setCollectionSort(sort: SongSort) {
                    val id = collectionId ?: return
                    settings.update {
                        it.copy(collectionSorts = if (sort == SongSort.Default) it.collectionSorts - id else it.collectionSorts + (id to sort))
                    }
                }
                val reorderKey = route?.reorderKey()
                val reordering = reorderingKey != null && reorderingKey == reorderKey
                LaunchedEffect(reorderKey) { if (reorderingKey != reorderKey) reorderingKey = null }

                fun withFullSongs(action: (List<Song>) -> Unit) {
                    val r = collectionRoute ?: return
                    val p = (page as? Load.Ready)?.value ?: return
                    scope.launch {
                        val deferred = fullSongs(r.item.browseId, p)
                        if (!deferred.isCompleted) toast(tr("曲を読み込んでいます…", "Loading songs…", "جارٍ تحميل الأغاني…", "Ŝargante kantojn…"))
                        action(deferred.await())
                    }
                }

                /** 開いている一覧の曲を再生する。画面にまだ出ていない残りの曲も、裏で取得してキューの後ろに足す。 */
                fun playCollection(songs: List<Song>, index: Int) {
                    playFromList(songs, index)
                    val r = collectionRoute ?: return
                    val p = (page as? Load.Ready)?.value ?: return
                    if (p.continuation == null && p.artist?.allSongsId == null) return
                    scope.launch {
                        val all = fullSongs(r.item.browseId, p).await()
                        val queued = songs.mapTo(HashSet()) { it.videoId }
                        player.addToQueue(all.filterNot { it.videoId in queued })
                    }
                }

                Scaffold(
                    // 再生画面を開いているあいだは、その上に出す（下に隠れて見えないため）
                    snackbarHost = { if (!nowPlayingOpen) SnackbarHost(snackbar) },
                    topBar = {
                        if (route != null) {
                            TopAppBar(
                                title = {
                                    Text(
                                        route.title(
                                            playlistName = { id -> localPlaylists.firstOrNull { it.id == id }?.name },
                                            serverName = { id -> smbServers?.firstOrNull { it.id == id }?.name },
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                navigationIcon = {
                                    IconButton(onClick = ::goBack) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("戻る", "Back", "رجوع", "Reen"))
                                    }
                                },
                                actions = {
                                    if (reordering) {
                                        TextButton(onClick = { reorderingKey = null }) { Text(tr("完了", "Done", "تم", "Farite")) }
                                    } else if (route is Route.Collection && route.item.kind != CollectionKind.Artist) {
                                        val pinned = pins.any { it.browseId == route.item.browseId }
                                        val editable = (page as? Load.Ready)?.value?.editable == true
                                        val browseId = route.item.browseId
                                        // ミックスリスト（曲から自動で作られるリスト）。今の曲をローカルに取り込める
                                        val isMix = browseId.startsWith("VL") && PlaylistRef(browseId.removePrefix("VL")).isMix
                                        // 他の人のプレイリスト。「共有」に追加できる（自分のもの・追加済み・アルバムなどは除く）
                                        val canAddShared = !isMix && route.item.kind == CollectionKind.Playlist && browseId.startsWith("VL") &&
                                            browseId != "VLLM" && !editable && sharedPlaylists.none { it.browseId == browseId } &&
                                            (library as? Load.Ready)?.value.orEmpty().none { it.browseId == browseId }
                                        CollectionActions(
                                            pinned = pinned,
                                            onTogglePin = {
                                                val p = (page as? Load.Ready)?.value
                                                pinStore.toggle(
                                                    route.item.copy(
                                                        thumbnailUrl = route.item.thumbnailUrl ?: p?.thumbnailUrl,
                                                        subtitle = route.item.subtitle.ifBlank { p?.subtitle.orEmpty() },
                                                    ),
                                                )
                                                toast(if (pinned) tr("ピン止めを外しました", "Unpinned", "أُلغي التثبيت", "Malfiksita") else tr("ライブラリにピン止めしました", "Pinned to library", "ثُبّتت في المكتبة", "Fiksita en la biblioteko"))
                                            },
                                            canDownload = platform.downloads != null,
                                            withFullSongs = ::withFullSongs,
                                            onDelete = if (editable) ({ deletingYouTubePlaylist = route.item }) else null,
                                            onSaveMix = if (isMix) ({
                                                val p = (page as? Load.Ready)?.value
                                                if (p == null) {
                                                    toast(tr("読み込み中です", "Still loading", "لا يزال التحميل جاريًا", "Ankoraŭ ŝargante"))
                                                } else {
                                                    scope.launch {
                                                        // 画面に出ている曲を先に、足りなければ続きを読んで、最大 MAX_MIX_SONGS 曲を保存する
                                                        val more = if (p.songs.size < MAX_MIX_SONGS) {
                                                            runCatchingCancellable { youTube.collectionRest(p.continuation, maxPages = 3) }.getOrDefault(emptyList())
                                                        } else emptyList()
                                                        val songs = (p.songs + more).distinctBy { it.videoId }.take(MAX_MIX_SONGS)
                                                        val name = p.title.ifBlank { route.item.title }
                                                        val id = playlistStore.create(name, songs)
                                                        toast(tr("「$name」をローカルに保存しました（${songs.size}曲）", "Saved \"$name\" to Local (${songs.size} songs)", "حُفظت «$name» في المحلي (الأغاني: ${songs.size})", "Konservis „$name“ en Lokaj (${songs.size} kantojn)"))
                                                        stack += Route.LocalPlaylist(id)
                                                    }
                                                }
                                            }) else null,
                                            onAddShared = if (canAddShared) ({
                                                val p = (page as? Load.Ready)?.value
                                                sharedPlaylistStore.add(
                                                    route.item.copy(
                                                        title = p?.title?.ifBlank { null } ?: route.item.title,
                                                        subtitle = p?.subtitle?.ifBlank { null } ?: route.item.subtitle,
                                                        thumbnailUrl = p?.thumbnailUrl ?: route.item.thumbnailUrl,
                                                    ),
                                                )
                                                toast(tr("「共有」に追加しました", "Added to Shared", "أُضيفت إلى «المشتركة»", "Aldonita al Komunaj"))
                                            }) else null,
                                            onRemoveShared = if (sharedPlaylists.any { it.browseId == route.item.browseId }) ({
                                                sharedPlaylistStore.remove(route.item.browseId)
                                                toast(tr("「共有」から外しました", "Removed from Shared", "أُزيلت من «المشتركة»", "Forigita el Komunaj"))
                                                stack.removeLastOrNull()
                                            }) else null,
                                            onReorder = if (editable) ({
                                                // 並べ替えは、YouTube Music に並べてある順（デフォルト）で行う
                                                setCollectionSort(SongSort.Default)
                                                reorderingKey = reorderKey
                                            }) else null,
                                        )
                                    } else if (route is Route.LocalPlaylist) {
                                        val songs = localPlaylists.firstOrNull { it.id == route.id }?.songs.orEmpty()
                                        LocalPlaylistMenuButton(
                                            hasSongs = songs.isNotEmpty(),
                                            onPlayNext = { songActions.playNext(songs) },
                                            onAddToQueue = { songActions.addToQueue(songs) },
                                            onDownloadAll = platform.downloads?.let { { songActions.download(songs) } },
                                            onRename = { playlistDialogs.renaming = route.id },
                                            onDelete = { playlistDialogs.deleting = route.id },
                                            onReorder = if (songs.size > 1) ({
                                                settings.update { it.copy(localPlaylistSort = SongSort.Default) }
                                                reorderingKey = reorderKey
                                            }) else null,
                                        )
                                    }
                                },
                            )
                        }
                    },
                    bottomBar = {
                        Column {
                            playerState.error?.let { ErrorBanner(it, onDismiss = player::clearError) }
                            MiniPlayer(playerState, player, onExpand = ::openNowPlaying)
                            BottomBar(tab) { tab = it; stack.clear() }
                        }
                    },
                ) { padding ->
                    val content = Modifier.padding(top = padding.calculateTopPadding())
                    val listPadding = PaddingValues(bottom = padding.calculateBottomPadding())
                    Box(content) {
                        val artistPage = (page as? Load.Ready)?.value?.takeIf { it.artist != null }
                        when (route) {
                            is Route.Shelf -> ShelfScreen(
                                shelf = route.shelf,
                                state = route.state,
                                load = youTube::shelfItems,
                                onItemClick = { item, items -> openItem(item, items) },
                                contentPadding = listPadding,
                            )
                            is Route.Collection -> if (artistPage != null) ArtistScreen(
                                page = artistPage,
                                state = route.artistState,
                                currentVideoId = playerState.current?.videoId,
                                onPlayAll = { shuffle -> withFullSongs { player.playQueue(it, 0, shuffle) } },
                                onPlaySong = { index -> playCollection(artistPage.songs, index) },
                                onItemClick = { item, items -> openItem(item, items) },
                                onShowAll = { shelf ->
                                    val more = shelf.more
                                    stack += if (more?.isPlaylist == true) {
                                        Route.Collection(MusicItem.CollectionItem(more.browseId, shelf.title, artistPage.title, null, CollectionKind.Playlist))
                                    } else {
                                        Route.Shelf(shelf)
                                    }
                                },
                                contentPadding = listPadding,
                            ) else CollectionScreen(
                                load = page.mapReady { it ?: CollectionPage("", "", null, emptyList(), null) },
                                onRetry = retryPage,
                                loadMore = youTube::collectionMore,
                                currentVideoId = playerState.current?.videoId,
                                onPlaySongs = ::playCollection,
                                onPlayAll = { shuffle -> withFullSongs { player.playQueue(it, 0, shuffle) } },
                                contentPadding = listPadding,
                                sortable = route.item.kind != CollectionKind.Album,
                                sort = collectionSort,
                                onSortChange = { setCollectionSort(it) },
                                reordering = reordering,
                                onRemoveSong = { song, setVideoId ->
                                    val browseId = route.item.browseId
                                    editYouTubePlaylist(browseId, (page as? Load.Ready)?.value) {
                                        runCatchingCancellable { youTube.removeFromPlaylist(browseId, setVideoId, song.videoId) }
                                            .onSuccess { toast(tr("「${song.title}」をプレイリストから削除しました", "Removed \"${song.title}\" from the playlist", "أُزيلت «${song.title}» من القائمة", "Forigis „${song.title}“ el la ludlisto")) }
                                            .onFailure { toast(it.message ?: "Error"); retryPage() }
                                    }
                                },
                                onMoveSong = { setVideoId, successor ->
                                    val browseId = route.item.browseId
                                    editYouTubePlaylist(browseId, (page as? Load.Ready)?.value) {
                                        runCatchingCancellable { youTube.movePlaylistSong(browseId, setVideoId, successor) }
                                            .onFailure { toast(it.message ?: "Error"); retryPage() }
                                    }
                                },
                            )
                            is Route.LocalPlaylist -> {
                                val playlist = localPlaylists.firstOrNull { it.id == route.id }
                                if (playlist == null) {
                                    LaunchedEffect(Unit) { stack.removeLastOrNull() }
                                } else {
                                    LocalPlaylistScreen(
                                        playlist = playlist,
                                        currentVideoId = playerState.current?.videoId,
                                        onPlay = ::playSongs,
                                        sort = appSettings.localPlaylistSort.forPlaylist(),
                                        onSortChange = { s -> settings.update { it.copy(localPlaylistSort = s) } },
                                        onMove = { from, to -> playlistStore.move(playlist.id, from, to) },
                                        onRemove = { index ->
                                            playlistStore.removeAt(playlist.id, index)
                                            toast(tr("プレイリストから削除しました", "Removed from playlist", "أُزيلت من القائمة", "Forigita el la ludlisto"))
                                        },
                                        contentPadding = listPadding,
                                        reordering = reordering,
                                    )
                                }
                            }
                            Route.Account -> AccountScreen(
                                accounts = savedAccounts,
                                activeId = activeAccountId,
                                onSwitch = ::switchAccount,
                                onAddAccount = onLoginClick,
                                onLogout = ::removeAccount,
                                contentPadding = listPadding,
                            )
                            Route.Settings -> SettingsScreen(
                                settings = appSettings,
                                onChange = settings::update,
                                equalizerAvailable = platform.equalizer != null,
                                onCheckUpdate = ::checkUpdateNow,
                                onOpenEqualizer = { stack += Route.Equalizer },
                                onOpenLyricsSources = { stack += Route.LyricsSources },
                                onOpenSongSources = { stack += Route.SongSources },
                                onOpenLicenses = { stack += Route.Licenses },
                                appVersion = platform.appVersion,
                                contentPadding = listPadding,
                                downloadSummary = downloadEntries?.let(::downloadSummary),
                                onDeleteAllDownloads = platform.downloads?.let { d -> { d.removeAll(); toast(tr("ダウンロードした曲をすべて削除しました", "All downloaded songs deleted", "حُذفت كل الأغاني المنزّلة", "Ĉiuj elŝutitaj kantoj forigitaj")) } },
                            )
                            is Route.SmbFolder -> {
                                val shares = platform.networkShares
                                val server = smbServers?.firstOrNull { it.id == route.serverId }
                                if (shares != null && server != null) {
                                    SmbFolderScreen(
                                        server = server,
                                        path = route.path,
                                        shares = shares,
                                        currentVideoId = playerState.current?.videoId,
                                        onOpenFolder = { stack += Route.SmbFolder(server.id, it) },
                                        onPlay = ::playSongs,
                                        contentPadding = listPadding,
                                    )
                                }
                            }
                            Route.Licenses -> LicensesScreen(contentPadding = listPadding)
                            Route.LyricsSources -> LyricsSourcesScreen(
                                settings = appSettings,
                                onChange = settings::update,
                                contentPadding = listPadding,
                            )
                            Route.SongSources -> SongSourcesScreen(
                                settings = appSettings,
                                onChange = settings::update,
                                contentPadding = listPadding,
                            )
                            Route.Equalizer -> EqualizerScreen(
                                settings = appSettings,
                                onChange = settings::update,
                                onPreview = settings::preview,
                                info = platform.equalizer,
                                contentPadding = listPadding,
                            )
                            null -> when (tab) {
                                Tab.Home -> HomeScreen(
                                    load = home,
                                    onRetry = retryHome,
                                    onItemClick = { item ->
                                        val section = (home as? Load.Ready)?.value?.firstOrNull { item in it.items }
                                        openItem(item, section?.items.orEmpty())
                                    },
                                    accountButton = {
                                        AccountMenu(
                                            account = (account as? Load.Ready)?.value,
                                            otherAccounts = savedAccounts.filter { it.id != activeAccountId },
                                            onSwitch = ::switchAccount,
                                            onAddAccount = onLoginClick,
                                            onManage = { stack += Route.Account },
                                            onSettings = { stack += Route.Settings },
                                        )
                                    },
                                    contentPadding = listPadding,
                                )
                                Tab.Search -> SearchScreen(
                                    youTube = youTube,
                                    currentVideoId = playerState.current?.videoId,
                                    onPlaySong = { item, sectionSongs -> openItem(item, sectionSongs) },
                                    onOpen = { openItem(it) },
                                    contentPadding = listPadding,
                                    state = searchState,
                                    history = searchHistory,
                                    onAddHistory = searchHistoryStore::add,
                                    onRemoveHistory = searchHistoryStore::remove,
                                    onClearHistory = searchHistoryStore::clear,
                                )
                                Tab.Library -> LibraryScreen(
                                    isLoggedIn = session != null,
                                    pins = pins,
                                    load = library,
                                    onRetry = retryLibrary,
                                    onLogin = onLoginClick,
                                    onOpen = { openItem(it) },
                                    contentPadding = listPadding,
                                    downloads = downloadEntries,
                                    currentVideoId = playerState.current?.videoId,
                                    onPlayDownloads = ::playSongs,
                                    onRetryDownload = { songActions.download(listOf(it)) },
                                    downloadSort = appSettings.downloadSort,
                                    onDownloadSortChange = { s -> settings.update { it.copy(downloadSort = s) } },
                                    localPlaylists = localPlaylists,
                                    onOpenLocalPlaylist = { stack += Route.LocalPlaylist(it.id) },
                                    onCreatePlaylist = { playlistDialogs.creating = true },
                                    onCreateYouTubePlaylist = { creatingYouTubePlaylist = true },
                                    onImportPlaylist = { importingPlaylist = true },
                                    libraryRefreshing = libraryLoad.refreshing || sharedRefreshing,
                                    onRefreshLibrary = { retryLibrary(); refreshShared() },
                                    sharedPlaylists = sharedPlaylists,
                                    tabs = libraryTabs,
                                    smbServers = smbServers,
                                    onOpenSmb = { stack += Route.SmbFolder(it.id, it.path) },
                                    onEditSmb = { smbDialog = SmbDialog.Edit(it) },
                                    onAddSmb = { smbDialog = SmbDialog.Add },
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = nowPlayingOpen && playerState.current != null,
                    enter = slideInVertically { it },
                    exit = slideOutVertically { it },
                ) {
                    // 閉じるアニメーションの途中で開き直すと、前の画面（下にずらしたまま）が使われてしまうので作り直す
                    key(nowPlayingOpenCount) {
                        NowPlayingScreen(
                            state = playerState,
                            controller = player,
                            onCollapse = { nowPlayingOpen = false },
                            onOutputDevice = platform.openOutputSwitcher,
                            onMessage = ::toast,
                            settings = appSettings,
                            details = platform.playbackDetails,
                            equalizer = platform.equalizer,
                            loadLyrics = youTube::lyrics,
                            // 共有フォルダの曲にはコメントがない
                            loadComments = { id -> if (SmbSongs.isSmb(id)) CommentPage(emptyList(), null) else youTube.comments(id) },
                            loadMoreComments = youTube::moreComments,
                            sleepTimer = platform.sleepTimer,
                        )
                    }
                }

                if (nowPlayingOpen) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())

                choosingArtist?.let { artists ->
                    ArtistChoiceDialog(artists, onSelect = ::openArtistPage, onDismiss = { choosingArtist = null })
                }
                infoSong?.let { song ->
                    SongInfoDialog(
                        song,
                        onDismiss = { infoSong = null },
                        // 共有フォルダの曲には再生回数がない
                        loadViewCount = if (SmbSongs.isSmb(song.videoId)) null else youTube::viewCount,
                    )
                }
                availableUpdate?.let { update ->
                    UpdateDialog(
                        update = update,
                        currentVersion = platform.appVersion,
                        onDismiss = { availableUpdate = null },
                        onSkip = {
                            settings.update { it.copy(skippedUpdate = update.tag) }
                            availableUpdate = null
                        },
                    )
                }
                PlaylistDialogs(
                    state = playlistDialogs,
                    store = playlistStore,
                    onMessage = ::toast,
                    onCreated = { id -> stack += Route.LocalPlaylist(id) },
                    onDeleted = { id -> if ((stack.lastOrNull() as? Route.LocalPlaylist)?.id == id) stack.removeLastOrNull() },
                    remotePlaylists = addableYouTubePlaylists,
                    onRetryRemote = retryLibrary,
                    onCreateRemote = { name, songs ->
                        scope.launch {
                            runCatchingCancellable {
                                val browseId = youTube.createPlaylist(name)
                                youTube.addToPlaylist(browseId, songs.map { it.videoId })
                            }
                                .onSuccess {
                                    toast(tr("YouTube Music にプレイリスト「$name」を作成しました（非公開）", "Created private YouTube Music playlist \"$name\"", "أُنشئت القائمة الخاصة «$name» في YouTube Music", "Kreis la privatan ludliston „$name“ en YouTube Music"))
                                    retryLibrary()
                                }
                                .onFailure { toast(it.message ?: "Error") }
                        }
                    },
                    onAddRemote = { p, songs ->
                        editYouTubePlaylist(p.browseId, fallback = null) {
                            runCatchingCancellable { youTube.addToPlaylist(p.browseId, songs.map { it.videoId }) }
                                .onSuccess {
                                    toast(
                                        if (songs.size == 1) tr("「${p.title}」に追加しました", "Added to \"${p.title}\"", "أُضيفت إلى «${p.title}»", "Aldonita al „${p.title}“")
                                        else tr("「${p.title}」に${songs.size}曲を追加しました", "Added ${songs.size} songs to \"${p.title}\"", "أُضيفت الأغاني (${songs.size}) إلى «${p.title}»", "Aldonis ${songs.size} kantojn al „${p.title}“"),
                                    )
                                    // 開いているなら、追加した曲が見えるよう読み直す
                                    if (collectionRoute?.item?.browseId == p.browseId) retryPage()
                                }
                                .onFailure { toast(it.message ?: "Error") }
                        }
                    },
                )
                if (importingPlaylist) {
                    ImportPlaylistDialog(
                        onImport = { ref ->
                            if (ref.isMix) {
                                // ミックスリストは開くたびに中身が変わるので、今の曲をアプリ内のプレイリスト（ローカル）に保存する
                                val imported = youTube.importPlaylist(ref)
                                val id = playlistStore.create(imported.title, imported.songs)
                                importingPlaylist = false
                                val n = imported.songs.size
                                toast(tr("「${imported.title}」をローカルに保存しました（${n}曲）", "Saved \"${imported.title}\" to Local ($n songs)", "حُفظت «${imported.title}» في المحلي (الأغاني: $n)", "Konservis „${imported.title}“ en Lokaj ($n kantojn)"))
                                stack += Route.LocalPlaylist(id)
                            } else {
                                // ふつうのプレイリストは曲を写さず、YouTube のプレイリストのまま「共有」に登録する（開くたびに最新になる）
                                val browseId = "VL${ref.playlistId}"
                                val p = youTube.collection(browseId)
                                if (p.title.isBlank() && p.songs.isEmpty()) {
                                    error(tr("プレイリストが見つかりませんでした（非公開か、削除された可能性があります）", "Playlist not found (it may be private or deleted)", "لم يُعثر على القائمة (ربما خاصة أو محذوفة)", "Ludlisto ne trovita (eble privata aŭ forigita)"))
                                }
                                val item = MusicItem.CollectionItem(browseId, p.title, p.subtitle, p.thumbnailUrl, CollectionKind.Playlist)
                                importingPlaylist = false
                                val own = p.editable || (library as? Load.Ready)?.value.orEmpty().any { it.browseId == browseId }
                                if (own) {
                                    toast(tr("「${p.title}」は「自分」にあるプレイリストです", "\"${p.title}\" is already in Mine", "«${p.title}» موجودة بالفعل في «قوائمي»", "„${p.title}“ jam estas en Miaj"))
                                } else {
                                    sharedPlaylistStore.add(item)
                                    toast(tr("「${p.title}」を「共有」に追加しました", "Added \"${p.title}\" to Shared", "أُضيفت «${p.title}» إلى «المشتركة»", "Aldonis „${p.title}“ al Komunaj"))
                                }
                                stack += Route.Collection(item)
                            }
                        },
                        onDismiss = { importingPlaylist = false },
                    )
                }
                if (creatingYouTubePlaylist) {
                    PlaylistNameDialog(
                        title = tr("YouTube Music に新しいプレイリスト", "New YouTube Music playlist", "قائمة جديدة في YouTube Music", "Nova ludlisto en YouTube Music"),
                        confirmLabel = tr("作成", "Create", "إنشاء", "Krei"),
                        onConfirm = { name ->
                            creatingYouTubePlaylist = false
                            scope.launch {
                                runCatchingCancellable { youTube.createPlaylist(name) }
                                    .onSuccess { browseId ->
                                        toast(tr("プレイリスト「$name」を作成しました（非公開）", "Created private playlist \"$name\"", "أُنشئت القائمة الخاصة «$name»", "Kreis la privatan ludliston „$name“"))
                                        retryLibrary()
                                        stack += Route.Collection(MusicItem.CollectionItem(browseId, name, "", null, CollectionKind.Playlist))
                                    }
                                    .onFailure { toast(it.message ?: "Error") }
                            }
                        },
                        onDismiss = { creatingYouTubePlaylist = false },
                    )
                }
                deletingYouTubePlaylist?.let { item ->
                    ConfirmDialog(
                        title = tr("「${item.title}」を削除しますか？", "Delete \"${item.title}\"?", "حذف «${item.title}»؟", "Ĉu forigi „${item.title}“?"),
                        text = tr(
                            "YouTube Music からプレイリストが削除されます。元に戻せません。",
                            "The playlist will be deleted from YouTube Music. This can't be undone.",
                            "ستُحذف القائمة من YouTube Music. لا يمكن التراجع عن ذلك.",
                            "La ludlisto estos forigita el YouTube Music. Tio ne malfareblas.",
                        ),
                        confirmLabel = tr("削除", "Delete", "حذف", "Forigi"),
                        onConfirm = {
                            deletingYouTubePlaylist = null
                            scope.launch {
                                runCatchingCancellable { youTube.deletePlaylist(item.browseId) }
                                    .onSuccess {
                                        stack.removeAll { it is Route.Collection && it.item.browseId == item.browseId }
                                        if (pins.any { it.browseId == item.browseId }) pinStore.toggle(item)
                                        fullLists.removeIf { it == item.browseId }
                                        retryLibrary()
                                        toast(tr("プレイリストを削除しました", "Playlist deleted", "حُذفت القائمة", "Ludlisto forigita"))
                                    }
                                    .onFailure { toast(it.message ?: "Error") }
                            }
                        },
                        onDismiss = { deletingYouTubePlaylist = null },
                    )
                }
                val shares = platform.networkShares
                smbDialog?.let { dialog ->
                    if (shares == null) return@let
                    SmbServerDialog(
                        initial = (dialog as? SmbDialog.Edit)?.server,
                        shares = shares,
                        onDismiss = { smbDialog = null },
                        onSaved = { server ->
                            smbDialog = null
                            val isNew = dialog == SmbDialog.Add
                            if (isNew) stack += Route.SmbFolder(server.id, server.path)
                            toast(if (isNew) tr("「${server.name}」を追加しました", "Added \"${server.name}\"", "تمت إضافة «${server.name}»", "Aldonis „${server.name}“") else tr("保存しました", "Saved", "تم الحفظ", "Konservita"))
                        },
                        onDeleted = { server ->
                            smbDialog = null
                            stack.removeAll { it is Route.SmbFolder && it.serverId == server.id }
                            toast(tr("「${server.name}」を削除しました", "Removed \"${server.name}\"", "تمت إزالة «${server.name}»", "Forigis „${server.name}“"))
                        },
                    )
                }
            }
        }
    }
}

/** プレイリスト・アルバムを開いているときの上部バーのボタン（ピン止めとメニュー）。全曲に対する操作は [withFullSongs] で全曲を揃えてから行う。 */
@Composable
private fun CollectionActions(
    pinned: Boolean,
    onTogglePin: () -> Unit,
    canDownload: Boolean,
    withFullSongs: ((List<Song>) -> Unit) -> Unit,
    /** 自分の YouTube Music のプレイリストを削除する。null なら出さない。 */
    onDelete: (() -> Unit)? = null,
    onReorder: (() -> Unit)? = null,
    /** ライブラリの「共有」から外す。null なら出さない。 */
    onRemoveShared: (() -> Unit)? = null,
    onSaveMix: (() -> Unit)? = null,
    onAddShared: (() -> Unit)? = null,
) {
    val songActions = LocalSongActions.current
    IconButton(onClick = onTogglePin) {
        Icon(
            if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
            contentDescription = tr("ピン止め", "Pin", "تثبيت", "Fiksi"),
            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
    CollectionMenuButton(
        onPlayNext = { withFullSongs(songActions::playNext) },
        onAddToQueue = { withFullSongs(songActions::addToQueue) },
        onAddToQueueShuffled = { withFullSongs { songActions.addToQueue(it.shuffled()) } },
        onDownloadAll = if (canDownload) ({ withFullSongs(songActions::download) }) else null,
        onAddToPlaylist = { withFullSongs(songActions::addToPlaylist) },
        onDeletePlaylist = onDelete,
        onReorder = onReorder,
        onRemoveShared = onRemoveShared,
        onSaveMix = onSaveMix,
        onAddShared = onAddShared,
    )
}

/** 手で並べ替えられる画面を見分けるキー。並べ替えられない画面は null。 */
private fun Route.reorderKey(): String? = when (this) {
    is Route.Collection -> "yt:${item.browseId}"
    is Route.LocalPlaylist -> "local:$id"
    else -> null
}

/** 上部バーに出す画面の題名。 */
private fun Route.title(playlistName: (String) -> String?, serverName: (String) -> String?): String = when (this) {
    is Route.Collection -> item.title
    is Route.Shelf -> shelf.title
    Route.Account -> tr("アカウントの管理", "Manage accounts", "إدارة الحسابات", "Administri kontojn")
    Route.Settings -> tr("設定", "Settings", "الإعدادات", "Agordoj")
    Route.Equalizer -> tr("イコライザー・バランス", "Equalizer & balance", "المعادل والتوازن", "Egaligilo kaj balanco")
    Route.LyricsSources -> tr("歌詞の取得元", "Lyrics sources", "مصادر الكلمات", "Fontoj de kantotekstoj")
    Route.SongSources -> tr("曲の取得元", "Song sources", "مصادر الأغاني", "Fontoj de kantoj")
    Route.Licenses -> tr("オープンソースライセンス", "Open source licenses", "تراخيص المصادر المفتوحة", "Malfermkodaj permesiloj")
    is Route.LocalPlaylist -> playlistName(id).orEmpty()
    is Route.SmbFolder -> path.substringAfterLast('/').ifBlank { serverName(serverId).orEmpty() }
}

private fun <T, R> Load<T>.mapReady(transform: (T) -> R): Load<R> = when (this) {
    Load.Loading -> Load.Loading
    is Load.Failed -> this
    is Load.Ready -> Load.Ready(transform(value))
}

/** 下部メニュー。標準の NavigationBar より低く、文字も小さくしている。 */
@Composable
private fun BottomBar(selected: Tab, onSelect: (Tab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp)) {
            Tab.entries.forEach { t ->
                val active = t == selected
                val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.weight(1f).fillMaxHeight().clickable { onSelect(t) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(t.icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
                    Text(t.label, color = color, fontSize = 10.sp, lineHeight = 12.sp)
                }
            }
        }
    }
}

/** ホーム右上のアカウントボタンと、そのメニュー。 */
@Composable
private fun AccountMenu(
    account: AccountInfo?,
    otherAccounts: List<SavedAccount>,
    onSwitch: (String) -> Unit,
    onAddAccount: () -> Unit,
    onManage: () -> Unit,
    onSettings: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        AccountButton(account, onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // ほかのアカウントへの切り替え
            otherAccounts.forEach { other ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(other.info?.name ?: tr("アカウント", "Account", "الحساب", "Konto"), maxLines = 1)
                            other.info?.email?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    },
                    leadingIcon = { AccountAvatar(other.info, 28.dp) },
                    onClick = { open = false; onSwitch(other.id) },
                )
            }
            if (otherAccounts.isNotEmpty()) HorizontalDivider()
            DropdownMenuItem(
                text = { Text(tr("アカウントを追加", "Add account", "إضافة حساب", "Aldoni konton")) },
                leadingIcon = { Icon(Icons.Default.PersonAdd, null) },
                onClick = { open = false; onAddAccount() },
            )
            DropdownMenuItem(
                text = { Text(tr("アカウントの管理", "Manage accounts", "إدارة الحسابات", "Administri kontojn")) },
                leadingIcon = { Icon(Icons.Default.ManageAccounts, null) },
                onClick = { open = false; onManage() },
            )
            DropdownMenuItem(
                text = { Text(tr("設定", "Settings", "الإعدادات", "Agordoj")) },
                leadingIcon = { Icon(Icons.Default.Settings, null) },
                onClick = { open = false; onSettings() },
            )
        }
    }
}
