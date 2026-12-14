package com.ktune.android

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.ktune.android.download.AppDownloads
import com.ktune.android.playback.AudioEffects
import com.ktune.android.session.PrefsKeyValueStore
import com.ktune.android.session.PrefsPlayerConfigRepository
import com.ktune.android.session.PrefsSessionStore
import com.ktune.android.smb.SmbShares
import com.ktune.shared.player.PlaybackDetails
import com.ktune.shared.player.SleepTimer
import com.ktune.shared.session.AccountStore
import com.ktune.shared.settings.AppSettings
import com.ktune.shared.settings.appLanguage
import com.ktune.shared.settings.lyricsSourceOrder
import com.ktune.shared.storage.LocalPlaylistStore
import com.ktune.shared.storage.PinStore
import com.ktune.shared.storage.SearchHistoryStore
import com.ktune.shared.storage.SharedPlaylistStore
import com.ktune.shared.youtube.YouTubeMusic
import com.ktune.shared.youtube.streamSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class KtuneApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var youTube: YouTubeMusic
        private set
    lateinit var accountStore: AccountStore
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var pinStore: PinStore
    /** スリープタイマー。画面を閉じても動くよう、アプリ全体で1つ持つ（止めるのは MusicService）。 */
    val sleepTimer = SleepTimer()
    lateinit var sharedPlaylistStore: SharedPlaylistStore
    lateinit var searchHistoryStore: SearchHistoryStore
        private set
    lateinit var playlistStore: LocalPlaylistStore
        private set
    lateinit var audioEffects: AudioEffects
        private set
    lateinit var downloads: AppDownloads
        private set

    /** SMB（Windows の共有フォルダ・NAS）の接続先。 */
    lateinit var smbShares: SmbShares
        private set

    /** 再生中の曲の音声の情報。再生サービスが書き、画面の「詳細」が読む。 */
    val playbackDetails = MutableStateFlow<PlaybackDetails?>(null)

    override fun onCreate() {
        super.onCreate()
        // v0.5 までの1つだけのログインを、複数アカウントの保存先に移す
        val legacy = PrefsSessionStore(this)
        accountStore = AccountStore(PrefsKeyValueStore(this, "accounts"), legacySession = legacy.load())
        legacy.clear()
        val store = PrefsKeyValueStore(this)
        settings = AppSettings(store)
        pinStore = PinStore(store)
        sharedPlaylistStore = SharedPlaylistStore(store)
        searchHistoryStore = SearchHistoryStore(store)
        playlistStore = LocalPlaylistStore(store)
        // applySession の中で再生の準備（prewarm）も裏で始まる
        youTube = YouTubeMusic(playerConfigRepository = PrefsPlayerConfigRepository(this))
            .apply {
                // Wi-Fi など従量制でない回線か、モバイルデータかで音質を切り替える
                qualityProvider = {
                    val s = settings.state.value
                    if (isUnmeteredNetwork()) s.qualityWifi else s.qualityMobile
                }
                highQualityAllowedProvider = { !settings.state.value.highQualityUnsupported }
                // 曲・歌詞の取得元は設定の順番で試す
                songSourcesProvider = { settings.state.value.streamSources() }
                keepOriginalProvider = { settings.state.value.keepOriginalAudio }
                lyricsSourcesProvider = { settings.state.value.lyricsSourceOrder.filter { it.enabled }.map { it.id } }
                preferSyncedLyricsProvider = { settings.state.value.preferSyncedLyrics }
                applySession(accountStore.active?.session)
            }
        // YouTube Music から届く文字も、アプリの表示言語に合わせる
        appScope.launch { settings.state.map { it.appLanguage }.distinctUntilChanged().collect { youTube.setLanguage(it.youTubeCode) } }
        audioEffects = AudioEffects(this, settings)
        downloads = AppDownloads(this, youTube, settings)
        smbShares = SmbShares(this)
    }

    private fun isUnmeteredNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
