package com.ktune.shared.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.FilterNone
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TimerOff
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ktune.shared.i18n.tr
import com.ktune.shared.lyrics.Lyrics
import com.ktune.shared.model.CommentPage
import com.ktune.shared.model.Song
import com.ktune.shared.network.SmbSongs
import com.ktune.shared.player.EndAction
import com.ktune.shared.player.PlaybackDetails
import com.ktune.shared.player.PlayerController
import com.ktune.shared.player.PlayerState
import com.ktune.shared.player.SleepTimer
import com.ktune.shared.player.SleepTimerMode
import com.ktune.shared.player.duplicateIndices
import com.ktune.shared.player.formatRemaining
import com.ktune.shared.settings.EqualizerInfo
import com.ktune.shared.settings.Settings
import com.ktune.shared.settings.StreamQuality
import com.ktune.shared.util.runCatchingCancellable
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** 画面下に出る小さなプレイヤー。 */
@Composable
fun MiniPlayer(state: PlayerState, controller: PlayerController, onExpand: () -> Unit) {
    val song = state.current ?: return
    Surface(tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
        Column {
            val progress = if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs else 0f
            ForceLtr {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = LocalSeekBarColor.current.takeOrElse { MaterialTheme.colorScheme.primary },
                )
            }
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onExpand).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(song.thumbnailUrl, 44.dp, shape = RoundedCornerShape(6.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    // 長い曲名は見切れずに流れる
                    MarqueeText(song.title, fontWeight = FontWeight.Medium)
                    MarqueeText(
                        song.artists,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PlayPauseButton(state, controller, small = true)
                IconButton(onClick = controller::next, enabled = state.hasNext) {
                    Icon(Icons.Default.SkipNext, contentDescription = tr("次の曲", "Next", "التالي", "Sekva"))
                }
            }
        }
    }
}

@Composable
private fun PlayPauseButton(state: PlayerState, controller: PlayerController, small: Boolean) {
    if (state.isBuffering && !small) {
        Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (small) {
        IconButton(onClick = controller::togglePlayPause) {
            if (state.isBuffering) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = tr("再生/一時停止", "Play/pause", "تشغيل/إيقاف مؤقت", "Ludi/paŭzi"))
            }
        }
    } else {
        FilledIconButton(onClick = controller::togglePlayPause, modifier = Modifier.size(72.dp)) {
            Icon(
                if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = tr("再生/一時停止", "Play/pause", "تشغيل/إيقاف مؤقت", "Ludi/paŭzi"),
                modifier = Modifier.size(40.dp),
            )
        }
    }
}

private enum class NowPlayingPanel { Artwork, Details, Lyrics, Comments, Queue }

/** 全画面の「再生中」画面。 */
@Composable
fun NowPlayingScreen(
    state: PlayerState,
    controller: PlayerController,
    onCollapse: () -> Unit,
    onOutputDevice: (() -> Unit)?,
    onMessage: (String) -> Unit,
    settings: Settings = Settings(),
    details: StateFlow<PlaybackDetails?>? = null,
    equalizer: EqualizerInfo? = null,
    loadLyrics: (suspend (Song) -> Lyrics?)? = null,
    loadComments: (suspend (String) -> CommentPage)? = null,
    loadMoreComments: (suspend (String) -> CommentPage)? = null,
    sleepTimer: SleepTimer? = null,
) {
    val song = state.current ?: return
    var panel by remember { mutableStateOf(NowPlayingPanel.Artwork) }
    fun toggle(p: NowPlayingPanel) {
        panel = if (panel == p) NowPlayingPanel.Artwork else p
    }

    Surface(Modifier.fillMaxSize().swipeDownToClose(onCollapse)) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCollapse) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = tr("閉じる", "Close", "إغلاق", "Fermi")) }
                Text(
                    when (panel) {
                        NowPlayingPanel.Artwork -> tr("再生中", "Now playing", "قيد التشغيل", "Nun ludata")
                        NowPlayingPanel.Details -> tr("詳細", "Details", "التفاصيل", "Detaloj")
                        NowPlayingPanel.Lyrics -> tr("歌詞", "Lyrics", "الكلمات", "Kantoteksto")
                        NowPlayingPanel.Comments -> tr("コメント", "Comments", "التعليقات", "Komentoj")
                        NowPlayingPanel.Queue -> tr("再生キュー", "Queue", "قائمة التشغيل", "Vico")
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (sleepTimer != null) SleepTimerButton(sleepTimer, onMessage)
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (panel) {
                    NowPlayingPanel.Queue -> QueuePanel(state, controller, onMessage)
                    NowPlayingPanel.Details -> {
                        val d = details?.collectAsState()?.value
                        DetailsPanel(song, d?.takeIf { it.videoId == song.videoId }, settings, equalizer, loadLyrics)
                    }
                    NowPlayingPanel.Lyrics ->
                        if (loadLyrics != null) LyricsPanel(song, state.positionMs, controller::seekTo, loadLyrics)
                        else Text(tr("この環境では歌詞を表示できません", "Lyrics aren't available here", "الكلمات غير متاحة هنا", "Kantotekstoj ne disponeblas ĉi tie"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    NowPlayingPanel.Comments ->
                        if (loadComments != null && loadMoreComments != null) CommentsPanel(song.videoId, loadComments, loadMoreComments)
                        else Text(tr("この環境ではコメントを表示できません", "Comments aren't available here", "التعليقات غير متاحة هنا", "Komentoj ne disponeblas ĉi tie"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    NowPlayingPanel.Artwork -> Artwork(
                        song.thumbnailUrl,
                        320.dp,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                        shape = RoundedCornerShape(16.dp),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Column(Modifier.fillMaxWidth()) {
                // 長い曲名・アーティスト名は見切れずに流れる
                MarqueeText(
                    song.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                // 押すとアーティストの曲一覧を開く
                val actions = LocalSongActions.current
                MarqueeText(
                    song.artists,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = song.artists.isNotBlank(), onClickLabel = openArtistLabel()) { actions.openArtist(song) }
                        .padding(vertical = 4.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(8.dp))
            ForceLtr { SeekBar(state, controller) }

            ForceLtr { Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (settings.seekButtons) {
                    IconButton(
                        onClick = { controller.seekTo((state.positionMs - settings.seekBackSeconds * 1000L).coerceAtLeast(0)) },
                        enabled = state.durationMs > 0,
                        modifier = Modifier.size(56.dp),
                    ) {
                        Box(Modifier.semantics { contentDescription = tr("${settings.seekBackSeconds}秒戻す", "Back ${settings.seekBackSeconds} seconds", "رجوع ${settings.seekBackSeconds} ث", "${settings.seekBackSeconds} sekundojn reen") }) { SeekIcon(forward = false, seconds = settings.seekBackSeconds) }
                    }
                }
                IconButton(onClick = controller::previous, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = tr("前の曲", "Previous", "السابق", "Antaŭa"), modifier = Modifier.size(36.dp))
                }
                PlayPauseButton(state, controller, small = false)
                IconButton(onClick = controller::next, enabled = state.hasNext, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = tr("次の曲", "Next", "التالي", "Sekva"), modifier = Modifier.size(36.dp))
                }
                if (settings.seekButtons) {
                    IconButton(
                        onClick = { controller.seekTo((state.positionMs + settings.seekForwardSeconds * 1000L).coerceAtMost(state.durationMs)) },
                        enabled = state.durationMs > 0,
                        modifier = Modifier.size(56.dp),
                    ) {
                        Box(Modifier.semantics { contentDescription = tr("${settings.seekForwardSeconds}秒進める", "Forward ${settings.seekForwardSeconds} seconds", "تقديم ${settings.seekForwardSeconds} ث", "${settings.seekForwardSeconds} sekundojn antaŭen") }) { SeekIcon(forward = true, seconds = settings.seekForwardSeconds) }
                    }
                }
            } }

            // 下部オプション
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                BottomOption(tr("詳細", "Details", "التفاصيل", "Detaloj"), Icons.Outlined.Info, panel == NowPlayingPanel.Details) { toggle(NowPlayingPanel.Details) }
                BottomOption(tr("コメント", "Comments", "التعليقات", "Komentoj"), Icons.AutoMirrored.Outlined.Comment, panel == NowPlayingPanel.Comments) { toggle(NowPlayingPanel.Comments) }
                BottomOption(tr("再生デバイス", "Output device", "جهاز الإخراج", "Eliga aparato"), Icons.Default.Speaker, false) {
                    onOutputDevice?.invoke() ?: onMessage(tr("この環境では再生デバイスを選べません", "Can't choose an output device here", "لا يمكن اختيار جهاز الإخراج هنا", "Ne eblas elekti eligan aparaton ĉi tie"))
                }
                BottomOption(tr("歌詞", "Lyrics", "الكلمات", "Kantoteksto"), Icons.Default.Lyrics, panel == NowPlayingPanel.Lyrics) { toggle(NowPlayingPanel.Lyrics) }
                BottomOption(tr("再生キュー", "Queue", "قائمة التشغيل", "Vico"), Icons.AutoMirrored.Filled.QueueMusic, panel == NowPlayingPanel.Queue) { toggle(NowPlayingPanel.Queue) }
            }
        }
    }
}

/** 「詳細」：曲の情報と、音質・正規化・出力など再生中の音声の情報。 */
@Composable
private fun DetailsPanel(
    song: Song,
    details: PlaybackDetails?,
    settings: Settings,
    equalizer: EqualizerInfo?,
    loadLyrics: (suspend (Song) -> Lyrics?)?,
) {
    val stream = details?.stream
    // 歌詞は一度読み込むと覚えているので、「歌詞」を開いたことがあれば通信しない
    var lyricsState by remember(song.videoId) { mutableStateOf<Result<Lyrics?>?>(null) }
    if (loadLyrics != null) {
        LaunchedEffect(song.videoId) { lyricsState = runCatchingCancellable { loadLyrics(song) } }
    }
    SelectionContainer {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            DetailsHeader(tr("曲", "Song", "الأغنية", "Kanto"))
            InfoLine(tr("タイトル", "Title", "العنوان", "Titolo"), song.title)
            InfoLine(tr("アーティスト", "Artist", "الفنان", "Artisto"), song.artists.ifBlank { tr("不明", "Unknown", "غير معروف", "Nekonata") })
            song.album?.let { InfoLine(tr("アルバム", "Album", "الألبوم", "Albumo"), it) }
            song.durationText?.let { InfoLine(tr("長さ", "Length", "المدة", "Daŭro"), it) }
            val smb = SmbSongs.parse(song.videoId)
            if (smb != null) InfoLine(tr("場所（共有フォルダ）", "Location (shared folder)", "الموقع (مجلد مشترك)", "Loko (komuna dosierujo)"), smb.second.replace('/', '\\')) else InfoLine(tr("動画ID", "Video ID", "معرّف الفيديو", "ID de la filmeto"), song.videoId)

            DetailsHeader(tr("音質", "Audio quality", "جودة الصوت", "Sonkvalito"))
            if (details != null) InfoLine(tr("再生元", "Playing from", "التشغيل من", "Ludata el"), if (smb != null) tr("共有フォルダ（SMB）", "Shared folder (SMB)", "مجلد مشترك (SMB)", "Komuna dosierujo (SMB)") else if (details.offline) tr("ダウンロードした曲", "Downloaded song", "أغنية منزّلة", "Elŝutita kanto") else tr("ストリーミング", "Streaming", "بث", "Fluigo"))
            if (smb != null) {
                details?.sampleRateHz?.let { InfoLine(tr("サンプルレート", "Sample rate", "معدل العينة", "Specimena rapido"), formatSampleRate(it)) }
                details?.channelCount?.let { InfoLine(tr("音源のチャンネル", "Source channels", "قنوات المصدر", "Fontaj kanaloj"), channelLabel(it)) }
            } else if (stream == null) {
                InfoLine(tr("音源", "Audio", "الصوت", "Sono"), tr("読み込み中…", "Loading…", "جارٍ التحميل…", "Ŝargante…"))
            } else {
                stream.sourceLabel?.let { InfoLine(tr("取得元", "Source", "المصدر", "Fonto"), it) }
                stream.sourceVideoId?.let { InfoLine(tr("使った動画", "Video used", "الفيديو المستخدم", "Uzita filmeto"), tr("$it（同じ曲の別の版）", "$it (another version of the same song)", "$it (نسخة أخرى من الأغنية نفسها)", "$it (alia versio de la sama kanto)")) }
                InfoLine(tr("音質の設定", "Quality setting", "إعداد الجودة", "Kvalita agordo"), StreamQuality.entries.firstOrNull { it.name == stream.quality }?.label ?: tr("不明", "Unknown", "غير معروف", "Nekonata"))
                InfoLine(tr("形式", "Format", "التنسيق", "Formato"), formatName(stream.mimeType, stream.codecs))
                stream.bitrate?.let { InfoLine(tr("ビットレート", "Bitrate", "معدل البت", "Bitrapido"), "${(it + 500) / 1000} kbps") }
                (details.sampleRateHz ?: stream.sampleRate)?.let { InfoLine(tr("サンプルレート", "Sample rate", "معدل العينة", "Specimena rapido"), formatSampleRate(it)) }
                details.channelCount?.let { InfoLine(tr("音源のチャンネル", "Source channels", "قنوات المصدر", "Fontaj kanaloj"), channelLabel(it)) }
                InfoLine(tr("itag / クライアント", "itag / client", "itag / العميل", "itag / kliento"), listOfNotNull(stream.itag?.toString(), stream.clientName).joinToString(" / ").ifBlank { tr("不明", "Unknown", "غير معروف", "Nekonata") })
            }

            DetailsHeader(tr("音量の正規化", "Volume normalization", "توحيد مستوى الصوت", "Normigo de laŭteco"))
            InfoLine(
                tr("曲の音量（基準との差）", "Song loudness (vs. reference)", "علوّ الأغنية (مقارنةً بالمرجع)", "Laŭteco de la kanto (kompare kun la referenco)"),
                when {
                    smb != null -> tr("情報なし（共有フォルダの曲）", "No data (shared folder song)", "لا توجد بيانات (أغنية من مجلد مشترك)", "Neniuj datumoj (kanto el komuna dosierujo)")
                    stream == null -> tr("読み込み中…", "Loading…", "جارٍ التحميل…", "Ŝargante…")
                    stream.loudnessDb == null -> tr("情報なし", "No data", "لا توجد بيانات", "Neniuj datumoj")
                    else -> signedDb(stream.loudnessDb)
                },
            )
            InfoLine(
                tr("調整した量", "Adjustment", "مقدار الضبط", "Alĝustigo"),
                when {
                    !settings.normalizeVolume -> tr("オフ（調整していません）", "Off (not adjusted)", "متوقف (بلا ضبط)", "Malŝaltita (ne alĝustigita)")
                    smb != null -> tr("調整していません（音量の情報なし）", "Not adjusted (no loudness data)", "بلا ضبط (لا توجد بيانات علوّ)", "Ne alĝustigita (neniuj laŭtecaj datumoj)")
                    stream == null -> tr("読み込み中…", "Loading…", "جارٍ التحميل…", "Ŝargante…")
                    details.gainDb == null -> tr("調整していません（音量の情報なし）", "Not adjusted (no loudness data)", "بلا ضبط (لا توجد بيانات علوّ)", "Ne alĝustigita (neniuj laŭtecaj datumoj)")
                    details.gainLimited -> tr("${signedDb(details.gainDb)}（上限で打ち切り）", "${signedDb(details.gainDb)} (capped at the limit)", "${signedDb(details.gainDb)} (عند الحد الأقصى)", "${signedDb(details.gainDb)} (limigita)")
                    else -> signedDb(details.gainDb)
                },
            )
            InfoLine(
                tr("音量の一定化（1曲の中）", "Steady volume (within a song)", "ثبات الصوت (داخل الأغنية)", "Stabila laŭteco (ene de kanto)"),
                when {
                    !settings.stableVolume -> tr("オフ", "Off", "متوقف", "Malŝaltita")
                    details?.stableGainDb == null -> tr("オン", "On", "مفعّل", "Ŝaltita")
                    else -> tr("オン（今 ${signedDb(details.stableGainDb)}）", "On (now ${signedDb(details.stableGainDb)})", "مفعّل (الآن ${signedDb(details.stableGainDb)})", "Ŝaltita (nun ${signedDb(details.stableGainDb)})")
                },
            )

            if (loadLyrics != null) {
                DetailsHeader(tr("歌詞", "Lyrics", "الكلمات", "Kantoteksto"))
                val result = lyricsState
                val lyrics = result?.getOrNull()
                when {
                    result == null -> InfoLine(tr("取得元", "Source", "المصدر", "Fonto"), tr("読み込み中…", "Loading…", "جارٍ التحميل…", "Ŝargante…"))
                    result.isFailure -> InfoLine(tr("取得元", "Source", "المصدر", "Fonto"), tr("読み込めませんでした", "Couldn't load", "تعذّر التحميل", "Ne eblis ŝargi"))
                    lyrics == null || lyrics.isBlank ->
                        InfoLine(tr("取得元", "Source", "المصدر", "Fonto"), tr("見つかりませんでした（設定の「歌詞の取得元」で有効なものを探しました）", "Not found (searched the sources enabled in \"Lyrics sources\")", "لم يُعثر عليها (بُحث في المصادر المفعّلة في «مصادر الكلمات»)", "Ne trovita (serĉis en la fontoj ŝaltitaj en „Fontoj de kantotekstoj“)"))
                    else -> {
                        lyrics.details.forEach { (label, value) -> InfoLine(label, value) }
                        InfoLine(tr("種類", "Type", "النوع", "Tipo"), if (lyrics.synced) tr("同期歌詞（再生位置に合わせて表示）", "Synced lyrics (follow playback)", "كلمات متزامنة (تتبع التشغيل)", "Sinkronigita kantoteksto (sekvas la ludadon)") else tr("歌詞のみ（再生位置には合わせられません）", "Plain lyrics (can't follow playback)", "كلمات فقط (لا تتبع التشغيل)", "Simpla kantoteksto (ne povas sekvi la ludadon)"))
                        InfoLine(tr("行数", "Lines", "الأسطر", "Linioj"), tr("${lyrics.lines.count { it.text.isNotBlank() }} 行", "${lyrics.lines.count { it.text.isNotBlank() }} lines", "الأسطر: ${lyrics.lines.count { it.text.isNotBlank() }}", "${lyrics.lines.count { it.text.isNotBlank() }} linioj"))
                    }
                }
            }

            DetailsHeader(tr("出力", "Output", "الإخراج", "Eligo"))
            InfoLine(tr("ステレオ／モノラル", "Stereo / mono", "ستيريو / أحادي", "Stereo / mono"), if (settings.mono) tr("モノラル", "Mono", "أحادي", "Mono") else tr("ステレオ", "Stereo", "ستيريو", "Stereo"))
            InfoLine(tr("バランス", "Balance", "التوازن", "Balanco"), balanceLabel(settings.balance))
            InfoLine(
                tr("イコライザー", "Equalizer", "المعادل", "Egaligilo"),
                when {
                    equalizer == null -> tr("この端末では使えません", "Not available on this device", "غير متاح على هذا الجهاز", "Ne disponebla en ĉi tiu aparato")
                    !settings.equalizerEnabled -> tr("オフ", "Off", "متوقف", "Malŝaltita")
                    else -> equalizer.presetNames.getOrNull(settings.equalizerPreset)?.let { tr("オン（$it）", "On ($it)", "مفعّل ($it)", "Ŝaltita ($it)") } ?: tr("オン（カスタム）", "On (custom)", "مفعّل (مخصّص)", "Ŝaltita (propra)")
                },
            )
        }
    }
}

@Composable
private fun DetailsHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
    )
}

private fun formatName(mimeType: String?, codecs: String?): String {
    val container = mimeType?.substringAfter('/')?.substringBefore(';')?.uppercase()
    val codec = (codecs ?: mimeType?.substringAfter("codecs=\"", "")?.substringBefore('"'))
        ?.takeIf { it.isNotBlank() }
        ?.let { c ->
            when {
                c.startsWith("opus") -> "Opus"
                c.startsWith("mp4a") -> "AAC"
                c.startsWith("vorbis") -> "Vorbis"
                else -> c
            }
        }
    return listOfNotNull(codec, container?.let { tr("（$it）", " ($it)", " ($it)", " ($it)") }).joinToString("").ifBlank { tr("不明", "Unknown", "غير معروف", "Nekonata") }
}

private fun formatSampleRate(hz: Int): String =
    if (hz % 1000 == 0) "${hz / 1000} kHz" else "${(hz / 100) / 10.0} kHz"

private fun channelLabel(count: Int): String = when (count) {
    1 -> tr("モノラル（1ch）", "Mono (1ch)", "أحادي (1ch)", "Mono (1ch)")
    2 -> tr("ステレオ（2ch）", "Stereo (2ch)", "ستيريو (2ch)", "Stereo (2ch)")
    else -> "${count}ch"
}

@Composable
private fun BottomOption(label: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 「再生中」画面の右上のスリープタイマー。動いているときは残り時間（または「曲の終わり」）を横に出す。
 * 押すとメニューが開き、止めるまでの時間・延長・取り消しを選べる。
 */
@Composable
private fun SleepTimerButton(timer: SleepTimer, onMessage: (String) -> Unit) {
    val mode by timer.mode.collectAsState()
    var open by remember { mutableStateOf(false) }
    // 残り時間の表示は1秒ごとに更新する
    var remaining by remember { mutableStateOf(timer.remaining(mode)) }
    LaunchedEffect(mode) {
        while (true) {
            remaining = timer.remaining(mode)
            if (remaining == null) break
            delay(1000)
        }
    }
    val label = when (mode) {
        null -> null
        SleepTimerMode.EndOfSong -> tr("曲の終わり", "End of song", "نهاية الأغنية", "Fino de kanto")
        is SleepTimerMode.After -> remaining?.let(::formatRemaining)
    }
    val description = tr("スリープタイマー", "Sleep timer", "مؤقت النوم", "Dormotempigilo")
    Box {
        if (label == null) {
            IconButton(onClick = { open = true }) {
                Icon(Icons.Outlined.Bedtime, contentDescription = description)
            }
        } else {
            TextButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "$description: $label" }) {
                Icon(Icons.Filled.Bedtime, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                description,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            if (mode != null) {
                if (mode is SleepTimerMode.After) {
                    DropdownMenuItem(
                        text = { Text(tr("5分延長", "Add 5 minutes", "إضافة 5 دقائق", "Aldoni 5 minutojn")) },
                        leadingIcon = { Icon(Icons.Default.MoreTime, contentDescription = null) },
                        onClick = { open = false; timer.extend(5.minutes) },
                    )
                }
                DropdownMenuItem(
                    text = { Text(tr("タイマーを止める", "Turn off timer", "إيقاف المؤقت", "Malŝalti tempigilon")) },
                    leadingIcon = { Icon(Icons.Default.TimerOff, contentDescription = null) },
                    onClick = {
                        open = false
                        timer.cancel()
                        onMessage(tr("スリープタイマーを止めました", "Sleep timer turned off", "أُوقف مؤقت النوم", "Dormotempigilo malŝaltita"))
                    },
                )
                HorizontalDivider()
            }
            SleepTimer.PRESETS.forEach { d ->
                val minutes = d.inWholeMinutes
                DropdownMenuItem(
                    text = { Text(tr("${minutes}分", "$minutes min", "$minutes د", "$minutes min")) },
                    onClick = {
                        open = false
                        timer.start(d)
                        onMessage(tr("${minutes}分後に止めます", "Stopping in $minutes min", "سيتوقف بعد $minutes د", "Haltos post $minutes min"))
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(tr("この曲の終わりまで", "End of this song", "حتى نهاية هذه الأغنية", "Ĝis la fino de ĉi tiu kanto")) },
                trailingIcon = { RadioButton(selected = mode == SleepTimerMode.EndOfSong, onClick = null) },
                onClick = {
                    open = false
                    timer.startEndOfSong()
                    onMessage(tr("この曲が終わったら止めます", "Stopping after this song", "سيتوقف بعد هذه الأغنية", "Haltos post ĉi tiu kanto"))
                },
            )
        }
    }
}

/** 1曲リピートの切り替え。オンのときは1曲リピートのアイコンになる。 */
@Composable
private fun RepeatButton(state: PlayerState, controller: PlayerController) {
    IconButton(onClick = { controller.setRepeatOne(!state.repeatOne) }) {
        Icon(
            Icons.Default.RepeatOne,
            contentDescription = if (state.repeatOne) tr("1曲リピート（オン）", "Repeat one (on)", "تكرار أغنية واحدة (مفعّل)", "Ripeti unu (ŝaltita)") else tr("1曲リピート（オフ）", "Repeat one (off)", "تكرار أغنية واحدة (متوقف)", "Ripeti unu (malŝaltita)"),
            tint = if (state.repeatOne) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SeekBar(state: PlayerState, controller: PlayerController) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.coerceAtLeast(1)
    val value = dragging ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    ValueSlider(
        value = value,
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            dragging?.let { controller.seekTo((it * duration).toLong()) }
            dragging = null
        },
        enabled = state.durationMs > 0,
        colors = LocalSeekBarColor.current.takeOrElse { MaterialTheme.colorScheme.primary }.let { c ->
            SliderDefaults.colors(thumbColor = c, activeTrackColor = c, inactiveTrackColor = c.copy(alpha = 0.24f))
        },
    )
    Row(Modifier.fillMaxWidth()) {
        val shown = dragging?.let { (it * duration).toLong() } ?: state.positionMs
        Text(formatTime(shown), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Text(formatTime(state.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 並べ替え用に、同じ曲が複数あっても区別できるキーを付ける。 */
private data class QueueEntry(val key: String, val song: Song)

private fun keyed(queue: List<Song>): List<QueueEntry> =
    occurrenceKeys(queue.map { it.videoId }).zip(queue, ::QueueEntry)

/** 再生キュー。ドラッグで並べ替え、×か左右へのフリックで削除。上部にシャッフル・全削除・繰り返し設定。 */
@Composable
private fun QueuePanel(state: PlayerState, controller: PlayerController, onMessage: (String) -> Unit) {
    val actual = remember(state.queue) { keyed(state.queue) }
    var entries by remember { mutableStateOf(actual) }
    var dragFrom by remember { mutableStateOf<Int?>(null) }
    // ドラッグ中以外は、プレイヤーの実際のキューに合わせる
    LaunchedEffect(actual) { if (dragFrom == null) entries = actual }

    val listState = rememberLazyListState()
    LaunchedEffect(Unit) { if (state.currentIndex > 0) listState.scrollToItem(state.currentIndex) }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        entries = entries.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }
    // 再生中の曲は、実際のキューの位置で決める（ドラッグ中に並びが変わっても、別の曲を再生中に見せない）
    val currentKey = actual.getOrNull(state.currentIndex)?.key
    var confirmClear by remember { mutableStateOf(false) }
    val duplicateCount = remember(state.queue, state.currentIndex) {
        duplicateIndices(state.queue.map { it.videoId }, state.currentIndex).size
    }
    if (confirmClear) {
        ConfirmDialog(
            title = tr("キューをすべて削除しますか？", "Clear the whole queue?", "مسح قائمة التشغيل بالكامل؟", "Ĉu malplenigi la tutan vicon?"),
            text = tr("再生中の曲以外の${state.queue.size - 1}曲をキューから削除します。", "This removes ${state.queue.size - 1} songs from the queue, keeping the one that's playing.", "سيؤدي هذا إلى إزالة الأغاني من قائمة التشغيل (${state.queue.size - 1}) مع إبقاء الأغنية قيد التشغيل.", "Tio forigos ${state.queue.size - 1} kantojn el la vico, krom la nun ludata."),
            confirmLabel = tr("削除", "Delete", "حذف", "Forigi"),
            onConfirm = {
                controller.clearQueue()
                onMessage(tr("キューを削除しました", "Queue cleared", "مُسحت قائمة التشغيل", "Vico malplenigita"))
            },
            onDismiss = { confirmClear = false },
        )
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("${state.queue.size}曲", "${state.queue.size} songs", "الأغاني: ${state.queue.size}", "${state.queue.size} kantoj"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // 英語の「328 songs」が2行に折り返さないようにする
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.weight(1f))
            EndActionMenu(state.endAction, controller::setEndAction)
            RepeatButton(state, controller)
            IconButton(onClick = { controller.shuffleQueue(); onMessage(tr("キューをシャッフルしました", "Queue shuffled", "رُتّبت قائمة التشغيل عشوائيًا", "Vico miksita")) }) {
                Icon(Icons.Default.Shuffle, contentDescription = tr("すべてシャッフル", "Shuffle all", "ترتيب الكل عشوائيًا", "Miksi ĉiujn"))
            }
            IconButton(
                onClick = {
                    controller.removeDuplicates()
                    onMessage(tr("重複している${duplicateCount}曲を削除しました", "Removed ${duplicateCount} duplicate songs", "أُزيلت الأغاني المكررة (${duplicateCount})", "Forigis ${duplicateCount} duoblajn kantojn"))
                },
                enabled = duplicateCount > 0,
            ) {
                Icon(Icons.Default.FilterNone, contentDescription = tr("重複を削除", "Remove duplicates", "إزالة المكررات", "Forigi duoblaĵojn"))
            }
            IconButton(onClick = { confirmClear = true }, enabled = state.queue.size > 1) {
                Icon(Icons.Default.DeleteSweep, contentDescription = tr("キューをすべて削除", "Clear queue", "مسح قائمة التشغيل", "Malplenigi la vicon"))
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            // 勢いよくスクロールしても、再生中の曲がいちばん上に来たところで一度止まる
            flingBehavior = rememberStopAtItemFling(listState, state.currentIndex),
        ) {
            itemsIndexed(entries, key = { _, e -> e.key }) { index, entry ->
                ReorderableItem(reorderState, key = entry.key) { isDragging ->
                    // 再生中の曲以外は、左右どちらかにフリックするとキューから消える
                    SwipeToRemoveRow(
                        enabled = entry.key != currentKey && dragFrom == null,
                        onRemove = {
                            val at = entries.indexOfFirst { it.key == entry.key }
                            if (at >= 0) controller.removeQueueItem(at)
                        },
                        resetKey = state.queue,
                    ) {
                    Surface(
                        color = if (isDragging) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().clickable { controller.skipToIndex(index) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DragHandle(
                                onDragStarted = { dragFrom = index },
                                onDragStopped = {
                                    val from = dragFrom
                                    val to = entries.indexOfFirst { it.key == entry.key }
                                    dragFrom = null
                                    if (from != null && to >= 0 && from != to) controller.moveQueueItem(from, to)
                                },
                                modifier = Modifier.padding(8.dp),
                            )
                            Artwork(entry.song.thumbnailUrl, 44.dp, shape = RoundedCornerShape(6.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.song.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (entry.key == currentKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    entry.song.artists,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            SongMenuButton(entry.song)
                            if (entry.key != currentKey) {
                                IconButton(onClick = { controller.removeQueueItem(index) }) {
                                    Icon(Icons.Default.Close, contentDescription = tr("キューから削除", "Remove from queue", "إزالة من قائمة التشغيل", "Forigi el la vico"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } else {
                                Spacer(Modifier.width(48.dp))
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}

/** キューの最後の曲が終わったときの動作を選ぶ。キューの上にいつも表示しておき、押すとメニューが開く。 */
@Composable
private fun EndActionMenu(current: EndAction, onSelect: (EndAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(endActionIcon(current), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(endActionShortLabel(current), style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                tr("キューの最後まで再生したら", "When the queue ends", "عند انتهاء قائمة التشغيل", "Kiam la vico finiĝas"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            EndAction.entries.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label) },
                    leadingIcon = { Icon(endActionIcon(action), contentDescription = null) },
                    trailingIcon = { RadioButton(selected = action == current, onClick = null) },
                    onClick = { open = false; onSelect(action) },
                )
            }
        }
    }
}

private fun endActionIcon(action: EndAction): ImageVector = when (action) {
    EndAction.Stop -> Icons.Default.Stop
    EndAction.RepeatQueue -> Icons.Default.Repeat
    EndAction.Autoplay -> Icons.Default.AutoAwesome
}

private fun endActionShortLabel(action: EndAction): String = when (action) {
    EndAction.Stop -> tr("停止", "Stop", "إيقاف", "Haltigi")
    EndAction.RepeatQueue -> tr("繰り返す", "Repeat", "تكرار", "Ripeti")
    EndAction.Autoplay -> tr("似た曲を再生", "Play similar", "تشغيل المشابه", "Ludi similajn")
}

/** 巻き戻し・早送りのアイコン。円い矢印の中に秒数を書く。 */
@Composable
private fun SeekIcon(forward: Boolean, seconds: Int) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp)) {
        Icon(
            Icons.Default.Replay,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().graphicsLayer { if (forward) scaleX = -1f },
        )
        Text(
            seconds.toString(),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(8.dp).clickable(onClick = onDismiss),
    ) {
        Text(
            message,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
