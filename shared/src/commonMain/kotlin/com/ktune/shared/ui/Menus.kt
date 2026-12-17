package com.ktune.shared.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ktune.shared.download.DownloadEntry
import com.ktune.shared.download.DownloadStatus
import com.ktune.shared.i18n.tr
import com.ktune.shared.model.Song
import com.ktune.shared.util.runCatchingCancellable

/** 曲のメニューから呼ぶ操作。画面ごとに渡さずに済むよう CompositionLocal で配る。 */
interface SongActions {
    fun playNext(songs: List<Song>)
    fun addToQueue(songs: List<Song>)
    fun showInfo(song: Song)
    fun download(songs: List<Song>) = Unit
    fun addToPlaylist(songs: List<Song>) = Unit
    fun removeDownload(song: Song) = Unit
    /** 曲のアーティストの曲一覧を開く。 */
    fun openArtist(song: Song) = Unit
}

val LocalSongActions = staticCompositionLocalOf<SongActions> {
    object : SongActions {
        override fun playNext(songs: List<Song>) = Unit
        override fun addToQueue(songs: List<Song>) = Unit
        override fun showInfo(song: Song) = Unit
    }
}

/** 曲IDごとのダウンロードの状態。ダウンロードに対応していない環境では null。 */
val LocalDownloadStates = compositionLocalOf<Map<String, DownloadEntry>?> { null }

/** 曲の右側のケバブボタン。[menuState] を渡すと、長押しなどボタン以外からもメニューを開ける。 */
@Composable
fun SongMenuButton(
    song: Song,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    menuState: MutableState<Boolean> = remember { mutableStateOf(false) },
) {
    val actions = LocalSongActions.current
    var open by menuState
    IconButton(onClick = { open = true }) {
        Icon(Icons.Default.MoreVert, contentDescription = tr("メニュー", "Menu", "القائمة", "Menuo"))
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        MenuItem(tr("次に再生", "Play next", "تشغيل التالي", "Ludi poste"), Icons.AutoMirrored.Filled.PlaylistPlay) { open = false; actions.playNext(listOf(song)) }
        MenuItem(tr("再生キューに追加", "Add to queue", "إضافة إلى قائمة التشغيل", "Aldoni al la vico"), Icons.AutoMirrored.Filled.PlaylistAdd) { open = false; actions.addToQueue(listOf(song)) }
        MenuItem(tr("プレイリストに追加", "Add to playlist", "إضافة إلى قائمة", "Aldoni al ludlisto"), Icons.Default.LibraryAdd) { open = false; actions.addToPlaylist(listOf(song)) }
        MenuItem(openArtistLabel(), Icons.Default.Person) { open = false; actions.openArtist(song) }
        onRemoveFromPlaylist?.let { remove ->
            MenuItem(tr("このプレイリストから削除", "Remove from this playlist", "إزالة من هذه القائمة", "Forigi el ĉi tiu ludlisto"), Icons.Default.PlaylistRemove) { open = false; remove() }
        }
        LocalDownloadStates.current?.let { states ->
            val entry = states[song.videoId]
            when (entry?.status) {
                null, DownloadStatus.Failed ->
                    MenuItem(if (entry == null) tr("ダウンロード", "Download", "تنزيل", "Elŝuti") else tr("ダウンロードをやり直す", "Retry download", "إعادة محاولة التنزيل", "Reprovi elŝuton"), Icons.Default.Download) {
                        open = false; actions.download(listOf(song))
                    }
                DownloadStatus.Completed -> MenuItem(tr("ダウンロードを削除", "Remove download", "إزالة التنزيل", "Forigi elŝuton"), Icons.Default.DeleteOutline) { open = false; actions.removeDownload(song) }
                else -> MenuItem(tr("ダウンロードを中止", "Cancel download", "إلغاء التنزيل", "Nuligi elŝuton"), Icons.Default.Close) { open = false; actions.removeDownload(song) }
            }
        }
        MenuItem(tr("曲の情報", "Song info", "معلومات الأغنية", "Informoj pri la kanto"), Icons.Default.Info) { open = false; actions.showInfo(song) }
    }
}

internal fun openArtistLabel() = tr("アーティストの曲を見る", "View artist's songs", "عرض أغاني الفنان", "Vidi kantojn de la artisto")

/** プレイリスト画面右上のケバブメニュー。 */
@Composable
fun CollectionMenuButton(
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToQueueShuffled: () -> Unit,
    onDownloadAll: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onDeletePlaylist: (() -> Unit)? = null,
    onReorder: (() -> Unit)? = null,
    /** ライブラリの「共有」から外す。 */
    onRemoveShared: (() -> Unit)? = null,
    /** ミックスリストの今の曲を、アプリ内のプレイリスト（ローカル）に保存する。 */
    onSaveMix: (() -> Unit)? = null,
    /** 他の人のプレイリストを、ライブラリの「共有」に追加する。 */
    onAddShared: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(Icons.Default.MoreVert, contentDescription = tr("メニュー", "Menu", "القائمة", "Menuo"))
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        MenuItem(tr("次に再生", "Play next", "تشغيل التالي", "Ludi poste"), Icons.AutoMirrored.Filled.PlaylistPlay) { open = false; onPlayNext() }
        MenuItem(tr("再生キューに追加", "Add to queue", "إضافة إلى قائمة التشغيل", "Aldoni al la vico"), Icons.AutoMirrored.Filled.PlaylistAdd) { open = false; onAddToQueue() }
        MenuItem(tr("再生キューに追加（シャッフル）", "Add to queue (shuffled)", "إضافة إلى قائمة التشغيل (عشوائيًا)", "Aldoni al la vico (miksite)"), Icons.Default.Shuffle) { open = false; onAddToQueueShuffled() }
        onSaveMix?.let { save -> MenuItem(tr("ローカルに取り込む", "Save to Local", "حفظ في المحلي", "Konservi en Lokaj"), Icons.Default.SaveAlt) { open = false; save() } }
        onAddShared?.let { add -> MenuItem(tr("「共有」に追加", "Add to Shared", "إضافة إلى «المشتركة»", "Aldoni al Komunaj"), Icons.Default.AddLink) { open = false; add() } }
        onAddToPlaylist?.let { add -> MenuItem(tr("プレイリストに追加", "Add to playlist", "إضافة إلى قائمة", "Aldoni al ludlisto"), Icons.Default.LibraryAdd) { open = false; add() } }
        onDownloadAll?.let { download -> MenuItem(tr("すべてダウンロード", "Download all", "تنزيل الكل", "Elŝuti ĉiujn"), Icons.Default.Download) { open = false; download() } }
        onReorder?.let { reorder -> MenuItem(reorderLabel(), Icons.Default.SwapVert) { open = false; reorder() } }
        onDeletePlaylist?.let { delete -> MenuItem(tr("プレイリストを削除", "Delete playlist", "حذف القائمة", "Forigi la ludliston"), Icons.Default.Delete) { open = false; delete() } }
        onRemoveShared?.let { remove -> MenuItem(tr("「共有」から外す", "Remove from Shared", "إزالة من «المشتركة»", "Forigi el Komunaj"), Icons.Default.RemoveCircleOutline) { open = false; remove() } }
    }
}

/**
 * 曲の情報のダイアログ。[loadViewCount] を渡すと、開いたときに再生回数を取得して表示する
 * （共有フォルダの曲など、再生回数のない曲では null を渡す）。
 */
@Composable
fun SongInfoDialog(song: Song, onDismiss: () -> Unit, loadViewCount: (suspend (String) -> Long?)? = null) {
    // null：読み込み中、Result の中身が null：取得できなかった
    var viewCount by remember(song.videoId) { mutableStateOf<Result<Long?>?>(null) }
    if (loadViewCount != null) {
        LaunchedEffect(song.videoId) { viewCount = runCatchingCancellable { loadViewCount(song.videoId) } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("閉じる", "Close", "إغلاق", "Fermi")) } },
        title = { Text(tr("曲の情報", "Song info", "معلومات الأغنية", "Informoj pri la kanto")) },
        text = {
            SelectionContainer {
                Column {
                    InfoLine(tr("タイトル", "Title", "العنوان", "Titolo"), song.title)
                    InfoLine(tr("アーティスト", "Artist", "الفنان", "Artisto"), song.artists.ifBlank { tr("不明", "Unknown", "غير معروف", "Nekonata") })
                    song.album?.let { InfoLine(tr("アルバム", "Album", "الألبوم", "Albumo"), it) }
                    song.durationText?.let { InfoLine(tr("長さ", "Length", "المدة", "Daŭro"), it) }
                    if (loadViewCount != null) {
                        val count = viewCount
                        InfoLine(
                            tr("再生回数", "Views", "عدد المشاهدات", "Spektoj"),
                            when (val n = count?.getOrNull()) {
                                null -> if (count == null) tr("読み込み中…", "Loading…", "جارٍ التحميل…", "Ŝargante…")
                                else tr("取得できませんでした", "Couldn't get it", "تعذّر الحصول عليه", "Ne eblis akiri")
                                else -> tr("${groupDigits(n)} 回", "${groupDigits(n)} views", "${groupDigits(n)} مشاهدة", "${groupDigits(n)} spektoj")
                            },
                        )
                    }
                    InfoLine(tr("動画ID", "Video ID", "معرّف الفيديو", "ID de la filmeto"), song.videoId)
                    InfoLine("URL", "https://music.youtube.com/watch?v=${song.videoId}")
                }
            }
        },
    )
}

/** 3けたごとにカンマで区切る（1234567 → 1,234,567）。 */
internal fun groupDigits(n: Long): String =
    if (n < 0) "-" + groupDigits(-n) else n.toString().reversed().chunked(3).joinToString(",").reversed()

@Composable
internal fun InfoLine(label: String, value: String) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(8.dp))
}
