package com.ktune.shared.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ktune.shared.i18n.tr
import com.ktune.shared.model.ArtistShelf
import com.ktune.shared.model.CollectionPage
import com.ktune.shared.model.MusicItem
import com.ktune.shared.model.ShelfMore
import com.ktune.shared.util.runCatchingCancellable

/** アーティストの画面を離れているあいだ覚えておくもの。 */
class ArtistPageState {
    var page: CollectionPage? = null
    val list = LazyListState()
    private val rows = mutableMapOf<Int, LazyListState>()

    /** [index] 番目の棚の、横の位置。 */
    fun row(index: Int): LazyListState = rows.getOrPut(index) { LazyListState() }
}

/** 棚の「すべて表示」の画面を離れているあいだ覚えておくもの。 */
class ShelfState {
    /** 読み込み終わった全部の中身。まだなら null。 */
    var items by mutableStateOf<List<MusicItem>?>(null)
    val grid = LazyGridState()
}

/** アーティストの画面。人気曲の下に、アルバム・シングル・おすすめのアーティストなどの棚が並ぶ。 */
@Composable
fun ArtistScreen(
    page: CollectionPage,
    state: ArtistPageState,
    currentVideoId: String?,
    onPlayAll: (shuffle: Boolean) -> Unit,
    /** 人気曲の [index] 番目から再生する。 */
    onPlaySong: (index: Int) -> Unit,
    onItemClick: (item: MusicItem, shelf: List<MusicItem>) -> Unit,
    onShowAll: (ArtistShelf) -> Unit,
    contentPadding: PaddingValues,
) {
    val artist = page.artist ?: return
    LazyColumn(state = state.list, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item(key = "header") {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Artwork(page.thumbnailUrl, 200.dp, shape = RoundedCornerShape(12.dp))
                Spacer(Modifier.height(12.dp))
                Text(page.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (page.subtitle.isNotBlank()) {
                    Text(
                        page.subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(12.dp))
                PlayShuffleButtons(onPlay = { onPlayAll(false) }, onShuffle = { onPlayAll(true) }, enabled = page.songs.isNotEmpty())
            }
        }
        artist.songsTitle?.let { title ->
            item(key = "songs") {
                val all = artist.allSongsId?.let { ArtistShelf(title, emptyList(), ShelfMore(it, null)) }
                ShelfHeader(title, onShowAll = all?.let { { onShowAll(it) } })
            }
            itemsIndexed(page.songs) { index, song ->
                SongRow(song, onClick = { onPlaySong(index) }, isCurrent = song.videoId == currentVideoId)
            }
            item(key = "songsEnd") { Spacer(Modifier.height(12.dp)) }
        }
        itemsIndexed(artist.shelves) { index, shelf ->
            Column {
                ShelfHeader(shelf.title, onShowAll = if (shelf.more != null) ({ onShowAll(shelf) }) else null)
                LazyRow(
                    state = state.row(index),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(shelf.items) { item -> ItemCard(item, onClick = { onItemClick(item, shelf.items) }) }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        if (page.songs.isEmpty() && artist.shelves.isEmpty()) {
            item(key = "empty") {
                Text(
                    tr("再生できる曲がありません", "No playable songs", "لا توجد أغانٍ قابلة للتشغيل", "Neniuj ludeblaj kantoj"),
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ShelfHeader(title: String, onShowAll: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f))
        if (onShowAll != null) {
            TextButton(onClick = onShowAll) { Text(tr("すべて表示", "Show all", "عرض الكل", "Montri ĉiujn"), maxLines = 1) }
        }
    }
}

/** 棚の「すべて表示」。棚に出ていたものをすぐに並べ、続きを読み込んだら足す。 */
@Composable
fun ShelfScreen(
    shelf: ArtistShelf,
    state: ShelfState,
    load: suspend (ArtistShelf) -> List<MusicItem>,
    onItemClick: (item: MusicItem, shelf: List<MusicItem>) -> Unit,
    contentPadding: PaddingValues,
) {
    var attempt by remember(state) { mutableIntStateOf(0) }
    var failed by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state, attempt) {
        if (state.items != null) return@LaunchedEffect
        failed = false
        runCatchingCancellable { load(shelf) }.onSuccess { state.items = it }.onFailure { failed = true }
    }
    val shown = state.items ?: shelf.items
    Column(Modifier.fillMaxSize()) {
        if (state.items == null && !failed) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyVerticalGrid(
            columns = GridCells.Adaptive(140.dp),
            state = state.grid,
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        ) {
            items(shown) { item -> ItemCard(item, onClick = { onItemClick(item, shown) }) }
            if (failed) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    TextButton(onClick = { attempt++ }) {
                        Text(
                            tr("読み込めませんでした。タップして再読み込み", "Couldn't load. Tap to retry", "تعذّر التحميل. اضغط لإعادة المحاولة", "Ne eblis ŝargi. Tuŝu por reprovi"),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
