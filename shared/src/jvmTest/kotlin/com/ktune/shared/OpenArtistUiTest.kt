package com.ktune.shared

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.ktune.shared.i18n.AppLanguage
import com.ktune.shared.i18n.I18n
import com.ktune.shared.model.ArtistLink
import com.ktune.shared.model.Song
import com.ktune.shared.player.EndAction
import com.ktune.shared.player.PlayerController
import com.ktune.shared.player.PlayerState
import com.ktune.shared.ui.ArtistChoiceDialog
import com.ktune.shared.ui.LocalSongActions
import com.ktune.shared.ui.NowPlayingScreen
import com.ktune.shared.ui.SongActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 再生画面のアーティスト名と曲のメニューから、アーティストを開けること。 */
@OptIn(ExperimentalTestApi::class)
class OpenArtistUiTest {
    @BeforeTest
    fun english() {
        I18n.language = AppLanguage.English
    }

    private val current = Song("v1", "Song One", "=LOVE")
    private val other = Song("v2", "Song Two", "Ado")
    private val opened = mutableListOf<Song>()
    private val actions = object : SongActions {
        override fun playNext(songs: List<Song>) = Unit
        override fun addToQueue(songs: List<Song>) = Unit
        override fun showInfo(song: Song) = Unit
        override fun openArtist(song: Song) { opened += song }
    }

    private val player = object : PlayerController {
        override val state = MutableStateFlow(PlayerState(current = current, queue = listOf(current, other), currentIndex = 0))
        override fun playQueue(songs: List<Song>, startIndex: Int, shuffle: Boolean) = Unit
        override fun playNext(songs: List<Song>) = Unit
        override fun addToQueue(songs: List<Song>) = Unit
        override fun togglePlayPause() = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun skipToIndex(index: Int) = Unit
        override fun moveQueueItem(from: Int, to: Int) = Unit
        override fun removeQueueItem(index: Int) = Unit
        override fun clearQueue() = Unit
        override fun shuffleQueue() = Unit
        override fun removeDuplicates() = Unit
        override fun setRepeatOne(enabled: Boolean) = Unit
        override fun setEndAction(action: EndAction) = Unit
        override fun clearError() = Unit
    }

    @Test
    fun artistNameAndQueueMenuOpenTheArtist() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalSongActions provides actions) {
                NowPlayingScreen(player.state.value, player, onCollapse = {}, onOutputDevice = null, onMessage = {})
            }
        }
        onNodeWithText("=LOVE").performClick()
        assertEquals(listOf(current), opened.toList())

        onNodeWithContentDescription("Queue").performClick()
        onAllNodesWithContentDescription("Menu")[1].performClick()
        onNodeWithText("View artist's songs").performClick()
        assertEquals(listOf(current, other), opened.toList())
    }

    @Test
    fun choosesOneOfSeveralArtists() = runComposeUiTest {
        val artists = listOf(ArtistLink("UC1", "Ado"), ArtistLink("UC2", "Hatsune Miku"))
        val selected = mutableListOf<ArtistLink>()
        setContent { ArtistChoiceDialog(artists, onSelect = { selected += it }, onDismiss = {}) }
        onNodeWithText("Hatsune Miku").performClick()
        assertEquals(listOf(artists[1]), selected.toList())
    }
}
