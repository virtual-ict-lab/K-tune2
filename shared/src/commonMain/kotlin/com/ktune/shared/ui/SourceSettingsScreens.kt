package com.ktune.shared.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ktune.shared.i18n.tr
import com.ktune.shared.settings.Settings
import com.ktune.shared.settings.SongAddon
import com.ktune.shared.settings.SongAddonSpec
import com.ktune.shared.settings.SourceEntry
import com.ktune.shared.settings.SourceIds
import com.ktune.shared.settings.lyricsSourceOrder
import com.ktune.shared.settings.songSourceDescription
import com.ktune.shared.settings.songSourceLabel
import com.ktune.shared.settings.songSourceOrder
import kotlin.time.Clock

/** 歌詞の取得元の順番。 */
@Composable
fun LyricsSourcesScreen(
    settings: Settings,
    onChange: ((Settings) -> Settings) -> Unit,
    contentPadding: PaddingValues,
) {
    val order = settings.lyricsSourceOrder
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item {
            SourcesIntro(tr("上から順に歌詞を探します。オフにした取得元は使いません。歌詞を探すとき、取得元には再生中の曲の曲名・アーティスト名・長さを送ります。", "Lyrics are searched from top to bottom. Sources that are off aren't used. When searching, the song's title, artist and length are sent to the source.", "يُبحث عن الكلمات من الأعلى إلى الأسفل. لا تُستخدم المصادر المتوقفة. عند البحث يُرسَل عنوان الأغنية واسم الفنان والمدة إلى المصدر.", "Kantotekstoj estas serĉataj de supre malsupren. Malŝaltitaj fontoj ne estas uzataj. Dum serĉado, la titolo, artisto kaj daŭro de la kanto estas senditaj al la fonto."))
        }
        itemsIndexed(order, key = { _, e -> e.id }) { index, entry ->
            SourceRow(
                index = index,
                count = order.size,
                title = SourceIds.lyricsLabel(entry.id),
                description = SourceIds.lyricsDescription(entry.id),
                enabled = entry.enabled,
                onEnabled = { v -> onChange { it.copy(lyricsSources = it.lyricsSourceOrder.setEnabled(entry.id, v)) } },
                onMove = { delta -> onChange { it.copy(lyricsSources = it.lyricsSourceOrder.move(index, delta)) } },
            )
        }
        item { SettingsHeader(tr("選び方", "Selection", "طريقة الاختيار", "Elekto")) }
        item {
            SwitchRow(
                tr("同期歌詞を優先", "Prefer synced lyrics", "تفضيل الكلمات المتزامنة", "Preferi sinkronigitajn kantotekstojn"),
                summary = tr("オンにすると、上の取得元に同期していない歌詞しかないときは、下の取得元の同期歌詞（再生位置に合わせて流れる歌詞）を使います", "When on, if a higher source only has unsynced lyrics, synced lyrics (that follow playback) from a lower source are used instead", "عند التفعيل، إذا كان لدى مصدر أعلى كلمات غير متزامنة فقط، تُستخدم بدلًا منها كلمات متزامنة (تتبع التشغيل) من مصدر أدنى", "Kiam ŝaltita, se pli alta fonto havas nur nesinkronigitan kantotekston, oni uzas anstataŭe sinkronigitan kantotekston (kiu sekvas la ludadon) el pli malalta fonto"),
                icon = Icons.Default.Lyrics,
                checked = settings.preferSyncedLyrics,
                onCheckedChange = { v -> onChange { it.copy(preferSyncedLyrics = v) } },
            )
        }
    }
}

/** 曲の音声の取得元の順番と、アドオンの登録。 */
@Composable
fun SongSourcesScreen(
    settings: Settings,
    onChange: ((Settings) -> Settings) -> Unit,
    contentPadding: PaddingValues,
) {
    val order = settings.songSourceOrder
    var editing by remember { mutableStateOf<SongAddon?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SongAddon?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item {
            SourcesIntro(
                tr("上から順に試し、取得できたものを再生します。オフにした取得元は使いません。", "Sources are tried from top to bottom and the first that works is played. Sources that are off aren't used. ", "تُجرَّب المصادر من الأعلى إلى الأسفل ويُشغَّل أول ما ينجح. لا تُستخدم المصادر المتوقفة. ", "Fontoj estas provataj de supre malsupren, kaj la unua funkcianta estas ludata. Malŝaltitaj fontoj ne estas uzataj. ") +
                    tr("変更は次に読み込む曲から使われます（ダウンロード済みの曲は、ダウンロードしたときの音声のままです）。", "Changes apply from the next song loaded (downloaded songs keep the audio they were downloaded with).", "تسري التغييرات بدءًا من الأغنية التالية التي تُحمَّل (تحتفظ الأغاني المنزّلة بالصوت الذي نُزّلت به).", "Ŝanĝoj validas ekde la sekva ŝargita kanto (elŝutitaj kantoj konservas la sonon, kun kiu ili estis elŝutitaj)."),
            )
        }
        itemsIndexed(order, key = { _, e -> e.id }) { index, entry ->
            val addon = SourceIds.addonIdOf(entry.id)?.let { aid -> settings.songAddons.firstOrNull { it.id == aid } }
            SourceRow(
                index = index,
                count = order.size,
                title = settings.songSourceLabel(entry.id),
                description = addon?.url ?: songSourceDescription(entry.id),
                enabled = entry.enabled,
                onEnabled = { v -> onChange { it.copy(songSources = it.songSourceOrder.setEnabled(entry.id, v)) } },
                onMove = { delta -> onChange { it.copy(songSources = it.songSourceOrder.move(index, delta)) } },
                onEdit = addon?.let { a -> { editing = a } },
                onDelete = addon?.let { a -> { deleting = a } },
            )
        }
        item { SettingsHeader(tr("選び方", "Selection", "طريقة الاختيار", "Elekto")) }
        item {
            SwitchRow(
                tr("登録されている音源をそのまま流す", "Play the saved video as is", "تشغيل الفيديو المحفوظ كما هو", "Ludi la konservitan filmeton tia, kia ĝi estas"),
                summary = tr(
                    "オンにすると、プレイリストなどに入っている動画の音声をそのまま再生します。MV を音源版に（音源を MV に）差し替えたり、再生できないときに同じ曲の別の動画を探したりしません",
                    "When on, the audio of the video in the playlist is played as is. MVs aren't swapped for the audio version (or audio for the MV), and no other video of the same song is searched for when it can't be played",
                    "عند التفعيل، يُشغَّل صوت الفيديو الموجود في قائمة التشغيل كما هو. لا يُستبدل الفيديو الموسيقي بالنسخة الصوتية (أو العكس)، ولا يُبحث عن فيديو آخر للأغنية نفسها عند تعذّر التشغيل",
                    "Kiam ŝaltita, la sono de la filmeto en la ludlisto estas ludata tia, kia ĝi estas. Muzikfilmetoj ne estas anstataŭigitaj per la sonversio (aŭ inverse), kaj neniu alia filmeto de la sama kanto estas serĉata, kiam ĝi ne ludeblas",
                ),
                icon = Icons.Default.Lock,
                checked = settings.keepOriginalAudio,
                onCheckedChange = { v -> onChange { it.copy(keepOriginalAudio = v) } },
            )
        }
        item { SettingsHeader(tr("アドオン", "Add-ons", "الإضافات", "Aldonaĵoj")) }
        item {
            SettingsRow(tr("アドオンを追加", "Add add-on", "إضافة إضافة", "Aldoni aldonaĵon"), summary = tr("音声を返すサーバーの URL を登録します", "Register the URL of a server that returns audio", "سجّل رابط خادم يعيد الصوت", "Registru la URL de servilo, kiu redonas sonon"), icon = Icons.Default.Add, onClick = { adding = true })
        }
    }

    if (adding || editing != null) {
        AddonDialog(
            initial = editing,
            onDismiss = { adding = false; editing = null },
            onSave = { name, url ->
                val target = editing
                onChange { s ->
                    if (target != null) {
                        s.copy(songAddons = s.songAddons.map { if (it.id == target.id) it.copy(name = name, url = url) else it })
                    } else {
                        val id = "a" + Clock.System.now().toEpochMilliseconds()
                        // 新しいアドオンは、いちばん上に入れる
                        s.copy(
                            songAddons = s.songAddons + SongAddon(id, name, url),
                            songSources = listOf(SourceEntry(SourceIds.addon(id))) + s.songSourceOrder,
                        )
                    }
                }
                adding = false
                editing = null
            },
        )
    }
    deleting?.let { target ->
        ConfirmDialog(
            title = tr("アドオンを削除", "Delete add-on", "حذف الإضافة", "Forigi aldonaĵon"),
            text = tr("「${target.name}」を削除しますか？", "Delete \"${target.name}\"?", "حذف «${target.name}»؟", "Ĉu forigi „${target.name}“?"),
            confirmLabel = tr("削除", "Delete", "حذف", "Forigi"),
            onConfirm = {
                onChange { s ->
                    s.copy(
                        songAddons = s.songAddons.filterNot { it.id == target.id },
                        songSources = s.songSources.filterNot { it.id == SourceIds.addon(target.id) },
                    )
                }
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun SourcesIntro(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun SourceRow(
    index: Int,
    count: Int,
    title: String,
    description: String,
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${index + 1}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 24.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            if (onEdit != null || onDelete != null) {
                Row {
                    onEdit?.let { TextButton(onClick = it) { Icon(Icons.Default.Edit, null); Spacer(Modifier.width(4.dp)); Text(tr("編集", "Edit", "تعديل", "Redakti")) } }
                    onDelete?.let { TextButton(onClick = it) { Icon(Icons.Default.Delete, null); Spacer(Modifier.width(4.dp)); Text(tr("削除", "Delete", "حذف", "Forigi")) } }
                }
            }
        }
        Switch(checked = enabled, onCheckedChange = onEnabled)
        Column {
            IconButton(onClick = { onMove(-1) }, enabled = index > 0) { Icon(Icons.Default.KeyboardArrowUp, tr("上へ", "Move up", "نقل لأعلى", "Movi supren")) }
            IconButton(onClick = { onMove(1) }, enabled = index < count - 1) { Icon(Icons.Default.KeyboardArrowDown, tr("下へ", "Move down", "نقل لأسفل", "Movi malsupren")) }
        }
    }
}

@Composable
private fun AddonDialog(initial: SongAddon?, onDismiss: () -> Unit, onSave: (name: String, url: String) -> Unit) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember { mutableStateOf(initial?.url.orEmpty()) }
    val urlOk = url.trim().let { it.startsWith("https://") || it.startsWith("http://") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("アドオンを追加", "Add add-on", "إضافة إضافة", "Aldoni aldonaĵon") else tr("アドオンを編集", "Edit add-on", "تعديل الإضافة", "Redakti aldonaĵon")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("名前", "Name", "الاسم", "Nomo")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    url,
                    { url = it },
                    label = { Text("URL") },
                    placeholder = { Text("https://example.com/stream?id={videoId}") },
                    singleLine = true,
                    isError = url.isNotBlank() && !urlOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(SongAddonSpec.HELP, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    tr("登録したサーバーには、再生する曲の ID・曲名・アーティスト名などが送られます。信頼できるものだけを登録してください。", "The server receives the ID, title, artist and other details of songs you play. Only register servers you trust.", "يتلقى الخادم المعرّف والعنوان واسم الفنان وتفاصيل أخرى للأغاني التي تشغّلها. لا تسجّل إلا الخوادم التي تثق بها.", "La servilo ricevas la ID-on, titolon, artiston kaj aliajn detalojn de kantoj, kiujn vi ludas. Registru nur servilojn, al kiuj vi fidas."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim().ifBlank { tr("アドオン", "Add-on", "إضافة", "Aldonaĵo") }, url.trim()) },
                enabled = urlOk,
            ) { Text(tr("保存", "Save", "حفظ", "Konservi")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("キャンセル", "Cancel", "إلغاء", "Nuligi")) } },
    )
}

private fun List<SourceEntry>.setEnabled(id: String, enabled: Boolean) = map { if (it.id == id) it.copy(enabled = enabled) else it }

private fun List<SourceEntry>.move(index: Int, delta: Int): List<SourceEntry> {
    val target = index + delta
    if (index !in indices || target !in indices) return this
    return toMutableList().apply { add(target, removeAt(index)) }
}
