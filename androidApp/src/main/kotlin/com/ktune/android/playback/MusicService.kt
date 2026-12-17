package com.ktune.android.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.ktune.android.KtuneApplication
import com.ktune.android.MainActivity
import com.ktune.android.R
import com.ktune.android.session.PrefsKeyValueStore
import com.ktune.shared.i18n.tr
import com.ktune.shared.model.ResolvedStream
import com.ktune.shared.network.SmbSongs
import com.ktune.shared.player.EndAction
import com.ktune.shared.player.Normalization
import com.ktune.shared.player.PlaybackDetails
import com.ktune.shared.player.QueueStore
import com.ktune.shared.settings.AppSettings
import com.ktune.shared.settings.StreamQuality
import com.ktune.shared.util.runCatchingCancellable
import com.ktune.shared.youtube.YouTubeMusic
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** バックグラウンド再生と通知・ロック画面の操作を担当するサービス。 */
@UnstableApi
class MusicService : MediaSessionService() {
    private var session: MediaSession? = null
    private var queuePersistence: QueuePersistence? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // 通知バーの左上に出るアイコンを、K-tune2 のロゴ（白黒の二値画像。元は art/notification）にする
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) },
        )
        val app = application as KtuneApplication
        val youTube = app.youTube
        val channels = ChannelAudioProcessor()
        val gain = GainAudioProcessor().apply {
            enabled = app.settings.state.value.normalizeVolume
            stable = app.settings.state.value.stableVolume
            stableAmount = app.settings.state.value.stableVolumeStrength
        }
        // ダウンロード済みの曲は、ダウンロードしたときの音源の情報を使う（通信しない）
        val streamInfo: suspend (String) -> ResolvedStream? = { id ->
            // 共有フォルダの曲には YouTube の音源の情報がない
            if (SmbSongs.isSmb(id)) null
            else if (app.downloads.isDownloaded(id)) app.downloads.storedStream(id)
            else runCatchingCancellable { youTube.resolveStream(id) }.getOrNull()
        }
        // 再生の準備のときに取得済みなので、たいていはすぐ返る。
        // 取得できていなければ、曲の出だしを待たせてでも先に調べる
        val loudnessOf: (String) -> Double? = { id ->
            runBlocking { withTimeoutOrNull(5_000) { streamInfo(id) } }?.loudnessDb
        }
        // 正規化 → モノラル・左右のバランス の順に、音声の出力の手前で処理する
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(gain, channels))
                .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
                .build()

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>,
            ) {
                super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
                // 標準の音声レンダラーを、曲の切れ目で正規化の量を切り替えるものに差し替える
                val index = out.indexOfFirst { it.javaClass == MediaCodecAudioRenderer::class.java }
                if (index >= 0) {
                    out[index] = NormalizingAudioRenderer(
                        context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback,
                        eventHandler, eventListener, audioSink, gain, loudnessOf,
                    )
                }
            }
        }.apply {
            // 端末のデコーダーで始められないときは、ほかのデコーダー（Android 標準のものなど）を試す
            setEnableDecoderFallback(true)
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(SongDataSource.Factory(youTube, app.downloads, app.smbShares)))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setLoadControl(
                // 再生開始に必要な読み込み量を、標準の2.5秒分から1秒分に減らす
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs = */ 30_000,
                        /* maxBufferMs = */ 120_000,
                        /* bufferForPlaybackMs = */ 1_000,
                        /* bufferForPlaybackAfterRebufferMs = */ 2_000,
                    )
                    .build(),
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        // イコライザーと同じ音声セッションで再生する
        player.audioSessionId = app.audioEffects.audioSessionId
        player.addListener(NextTrackPreloader(player, youTube, app.downloads::isDownloaded))
        val detailsTracker = PlaybackDetailsTracker(player, streamInfo, app.downloads::isDownloaded, app.settings, app.playbackDetails, scope)
        player.addListener(detailsTracker)
        val stableMonitor = StableGainMonitor(player, gain, app.playbackDetails, scope)
        player.addListener(stableMonitor)
        scope.launch {
            app.settings.state.collect { s ->
                channels.mono = s.mono
                channels.balance = s.balance
                gain.enabled = s.normalizeVolume
                gain.stable = s.stableVolume
                gain.stableAmount = s.stableVolumeStrength
                detailsTracker.update()
                stableMonitor.update()
            }
        }
        player.addListener(Autoplay(player, youTube, app.settings, scope))
        player.addListener(RewindAtQueueEnd(app.settings))
        SleepTimerEnforcer(player, app.sleepTimer, scope).also {
            player.addListener(it)
            it.start()
        }
        HighQualityFallback(player, youTube, app.settings, app.downloads::isDownloaded, scope).also {
            player.addListener(it)
            player.addAnalyticsListener(it)
        }
        // 前回アプリを閉じたときのキューを戻し、これからの変更を保存する
        queuePersistence = QueuePersistence(player, QueueStore(PrefsKeyValueStore(this, "playback")), scope).also {
            it.restore()
            player.addListener(it)
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(SessionCallback(app.settings))
            // 通知・ロック画面に「1曲リピート」のボタンを出す
            .setMediaButtonPreferences(listOf(repeatOneButton(player.repeatMode == Player.REPEAT_MODE_ONE)))
            .build()
        player.addListener(object : Player.Listener {
            override fun onRepeatModeChanged(repeatMode: Int) {
                session?.setMediaButtonPreferences(listOf(repeatOneButton(repeatMode == Player.REPEAT_MODE_ONE)))
            }
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 再生していなければ、アプリを閉じたときにサービスも止める
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        queuePersistence?.saveNow()
        queuePersistence = null
        session?.run {
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private class SessionCallback(private val settings: AppSettings) : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            // 通知の「1曲リピート」ボタンの命令を受け付ける（ほかは標準のまま）
            val commands = if (session.isMediaNotificationController(controller) || controller.isTrusted) {
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
            } else {
                MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_SESSION_COMMANDS
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands.buildUpon().add(TOGGLE_REPEAT_ONE).build())
                .build()
        }

        /** 通知の「1曲リピート」ボタン。オフに戻すときは、設定の「キューの最後まで再生したら」に合わせる。 */
        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction != TOGGLE_REPEAT_ONE.customAction) {
                return super.onCustomCommand(session, controller, customCommand, args)
            }
            val player = session.player
            player.repeatMode = when {
                player.repeatMode != Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ONE
                settings.state.value.endAction == EndAction.RepeatQueue -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_OFF
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** コントローラーから届いたMediaItemはURIが取り除かれているので、曲IDから付け直す。 */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map { it.withPlaybackUri() }.toMutableList())
    }
}

private val TOGGLE_REPEAT_ONE = SessionCommand("com.ktune.android.TOGGLE_REPEAT_ONE", Bundle.EMPTY)

/** 通知の「1曲リピート」ボタン。今の状態をアイコンで示す（押すと切り替わる）。 */
@UnstableApi
private fun repeatOneButton(on: Boolean): CommandButton =
    CommandButton.Builder(if (on) CommandButton.ICON_REPEAT_ONE else CommandButton.ICON_REPEAT_OFF)
        .setDisplayName(
            if (on) tr("1曲リピートを解除", "Turn off repeat one", "إيقاف تكرار الأغنية", "Malŝalti ripeton de unu")
            else tr("1曲リピート", "Repeat one", "تكرار الأغنية", "Ripeti unu"),
        )
        .setSessionCommand(TOGGLE_REPEAT_ONE)
        .build()

/**
 * 「音量を一定にする」で今かけている量を、詳細の画面に出す。
 * オンで再生しているあいだだけ、0.5秒ごとに読む（止まっているときは読まない）。
 */
@UnstableApi
private class StableGainMonitor(
    private val player: Player,
    private val gain: GainAudioProcessor,
    private val details: MutableStateFlow<PlaybackDetails?>,
    private val scope: CoroutineScope,
) : Player.Listener {
    private var job: Job? = null

    override fun onIsPlayingChanged(isPlaying: Boolean) = update()

    fun update() {
        val active = gain.stable && player.isPlaying
        if (active && job?.isActive != true) {
            job = scope.launch {
                while (isActive) {
                    publish()
                    delay(500)
                }
            }
        } else if (!active) {
            job?.cancel()
            job = null
            publish()
        }
    }

    private fun publish() {
        val now = gain.stableGainDb?.toDouble()
        details.update { d ->
            if (d == null || d.videoId != player.currentMediaItem?.mediaId || d.stableGainDb == now) d else d.copy(stableGainDb = now)
        }
    }
}

/**
 * 「高音質」で選ばれる音源は、端末によっては再生できない（読み込み中のまま始まらない、デコーダーのエラーになる）。
 * そうなったら「自動」の音源で読み込み直し、この端末では以後も高音質の代わりに自動を使う（設定で戻せる）。
 */
@UnstableApi
private class HighQualityFallback(
    private val player: ExoPlayer,
    private val youTube: YouTubeMusic,
    private val settings: AppSettings,
    private val isDownloaded: (String) -> Boolean,
    private val scope: CoroutineScope,
) : Player.Listener, AnalyticsListener {
    private var watch: Job? = null

    /** 再生が始まった曲。途中で読み込み中になっても（電波が悪いなど）、それは見張らない。 */
    private var startedId: String? = null

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) startedId = player.currentMediaItem?.mediaId
    }

    /** 読み込みが通信のエラーになった曲。電波が悪いだけなので、待たされても高音質のせいにしない。 */
    private var loadErrorFor: String? = null

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean,
    ) {
        loadErrorFor = player.currentMediaItem?.mediaId
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) startedId = null
        if (events.containsAny(
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION,
            )
        ) {
            watchStart()
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        // 形式の読み取り・デコード・音声の出力のエラー（通信のエラーは除く）
        if (error.errorCode in PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED..PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED) {
            fallBack(resume = true)
        }
    }

    /** 再生しようとしているのに、始まらないまま読み込み中になっていないか見張る。 */
    private fun watchStart() {
        if (!isStuckAtStart() || !isStreamingHigh()) {
            watch?.cancel()
            watch = null
            return
        }
        if (watch?.isActive == true) return
        val id = player.currentMediaItem?.mediaId
        watch = scope.launch {
            var waited = 0L
            while (isActive && player.currentMediaItem?.mediaId == id && isStuckAtStart()) {
                delay(1_000)
                waited += 1_000
                // 再生に足りる分は読み込めているのに始まらない（デコーダーが止まっている）か、
                // 通信のエラーもないのに、読み込みが進まないまま長く待たされている
                val hasData = player.totalBufferedDuration >= 2_000
                if ((hasData && waited >= STALL_WITH_DATA_MS) || (loadErrorFor != id && waited >= STALL_MS)) {
                    fallBack(resume = false)
                    return@launch
                }
            }
        }
    }

    private fun isStuckAtStart(): Boolean =
        player.playWhenReady && player.playbackState == Player.STATE_BUFFERING && player.currentMediaItem?.mediaId != startedId

    /** 今の曲を、ネットから「高音質」で再生しているか。 */
    private fun isStreamingHigh(): Boolean {
        val id = player.currentMediaItem?.mediaId ?: return false
        return !SmbSongs.isSmb(id) && !isDownloaded(id) && youTube.effectiveQuality() == StreamQuality.High
    }

    private fun fallBack(resume: Boolean) {
        if (!isStreamingHigh()) return
        watch?.cancel()
        watch = null
        settings.update { it.copy(highQualityUnsupported = true) }
        // 読み込み直すと、再生URLを「自動」の音質で取り直す
        val position = player.currentPosition
        val index = player.currentMediaItemIndex
        player.stop()
        player.seekTo(index, position)
        player.prepare()
        if (resume) player.play()
    }

    private companion object {
        const val STALL_WITH_DATA_MS = 8_000L
        const val STALL_MS = 30_000L
    }
}

/** 曲が切り替わったら、次の曲の再生URLを先に取得しておく。曲送りがすぐ終わる。 */
private class NextTrackPreloader(
    private val player: Player,
    private val youTube: YouTubeMusic,
    private val isDownloaded: (String) -> Boolean,
) : Player.Listener {
    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) {
            preloadNext()
        }
    }

    private fun preloadNext() {
        val next = player.nextMediaItemIndex
        if (next == C.INDEX_UNSET) return
        val item = player.getMediaItemAt(next)
        val id = item.mediaId
        if (!isDownloaded(id) && !SmbSongs.isSmb(id)) {
            youTube.rememberSong(item.toSong())
            youTube.preload(id)
        }
    }
}

/**
 * 「似た曲を続けて再生」：キューの最後の曲になったら、その曲のラジオから似た曲をキューに足す。
 * 画面を閉じていても続くよう、サービス側で行う。
 */
private class Autoplay(
    private val player: Player,
    private val youTube: YouTubeMusic,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
) : Player.Listener {
    private var requestedFor: String? = null

    // キューの最後の曲に移ったとき、または最後の曲を再生し終えたときだけ足す。
    // （キューを全削除した直後などに、勝手に曲が増えないようにするため）
    override fun onEvents(player: Player, events: Player.Events) {
        val ended = events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED
        if (ended) requestedFor = null
        if (ended || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) maybeExtend()
    }

    private fun maybeExtend() {
        if (settings.state.value.endAction != EndAction.Autoplay || player.repeatMode != Player.REPEAT_MODE_OFF) return
        val count = player.mediaItemCount
        if (count == 0 || player.currentMediaItemIndex != count - 1) return
        val seed = player.currentMediaItem?.mediaId?.takeUnless { SmbSongs.isSmb(it) } ?: return
        if (requestedFor == seed) return
        requestedFor = seed
        scope.launch {
            val radio = runCatchingCancellable { youTube.radio(seed) }.getOrNull() ?: run { requestedFor = null; return@launch }
            val queued = (0 until player.mediaItemCount).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
            val songs = radio.filterNot { it.videoId in queued }
            if (songs.isNotEmpty()) {
                val wasEnded = player.playbackState == Player.STATE_ENDED
                player.addMediaItems(songs.map { it.toMediaItem() })
                if (wasEnded) {
                    player.seekTo(player.currentMediaItemIndex + 1, 0L)
                    player.play()
                }
            }
        }
    }
}

/**
 * 「再生キューの最後まで来たら：停止」：最後の曲を再生し終えたら、キューの最初の曲の最初に戻して止める。
 * 再生ボタンを押すと、キューの最初から聞き直せる。
 */
private class RewindAtQueueEnd(private val settings: AppSettings) : Player.Listener {
    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) || player.playbackState != Player.STATE_ENDED) return
        if (settings.state.value.endAction != EndAction.Stop || player.repeatMode != Player.REPEAT_MODE_OFF) return
        if (player.mediaItemCount == 0) return
        // 先に止めておかないと、戻したあとにそのまま再生が始まる
        player.playWhenReady = false
        player.seekTo(0, 0L)
    }
}

/**
 * 再生中の曲の音声の情報（音質・正規化の量など）を [details] に書く。
 * （音量そのものは GainAudioProcessor が変える）
 */
private class PlaybackDetailsTracker(
    private val player: Player,
    private val streamInfo: suspend (String) -> ResolvedStream?,
    private val isDownloaded: (String) -> Boolean,
    private val settings: AppSettings,
    private val details: MutableStateFlow<PlaybackDetails?>,
    private val scope: CoroutineScope,
) : Player.Listener {
    private var job: Job? = null

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) update()
        // 曲を開いたときに音源の情報を取れなかった（通信の失敗など）なら、再生の準備ができたときに取り直す。
        // そうしないと「詳細」が「読み込み中…」のまま変わらない
        else if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_READY &&
            details.value?.let { it.videoId == player.currentMediaItem?.mediaId && it.stream == null } == true
        ) update()
        if (events.containsAny(Player.EVENT_TRACKS_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) updateFormat()
    }

    fun update() {
        val videoId = player.currentMediaItem?.mediaId ?: run { details.value = null; return }
        if (details.value?.videoId != videoId) details.value = PlaybackDetails(videoId)
        job?.cancel()
        job = scope.launch {
            // 再生URLの取得時に一緒に届く値。たいていは取得済みなので通信は起きない
            val stream = streamInfo(videoId)
            if (player.currentMediaItem?.mediaId != videoId) return@launch
            // 音量そのものは GainAudioProcessor が曲の頭から変える。ここでは表示用に量を求める
            val result = Normalization.of(settings.state.value.normalizeVolume, stream?.loudnessDb)
            details.update {
                (it?.takeIf { d -> d.videoId == videoId } ?: PlaybackDetails(videoId))
                    .copy(stream = stream ?: it?.stream, gainDb = result.gainDb, gainLimited = result.limited, offline = isDownloaded(videoId))
            }
            updateFormat()
        }
    }

    /** 再生中の音声トラックの形式（チャンネル数など）を読む。 */
    private fun updateFormat() {
        val videoId = player.currentMediaItem?.mediaId ?: return
        val format = player.currentTracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.let { group -> (0 until group.length).firstOrNull { group.isTrackSelected(it) }?.let(group::getTrackFormat) }
            ?: return
        details.update {
            (it?.takeIf { d -> d.videoId == videoId } ?: PlaybackDetails(videoId)).copy(
                channelCount = format.channelCount.takeIf { c -> c > 0 },
                sampleRateHz = format.sampleRate.takeIf { r -> r > 0 },
            )
        }
    }
}
