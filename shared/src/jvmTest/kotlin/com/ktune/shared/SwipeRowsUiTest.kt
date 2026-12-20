package com.ktune.shared

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import com.ktune.shared.i18n.AppLanguage
import com.ktune.shared.i18n.I18n
import com.ktune.shared.model.Song
import com.ktune.shared.player.EndAction
import com.ktune.shared.player.PlayerController
import com.ktune.shared.player.PlayerState
import com.ktune.shared.ui.LocalSongActions
import com.ktune.shared.ui.NowPlayingScreen
import com.ktune.shared.ui.SongActions
import com.ktune.shared.ui.SongRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 曲一覧の右フリック（次に再生・押さえたままでボタン）・左フリック（キューに追加）と、再生キューのフリックでの削除。 */
@OptIn(ExperimentalTestApi::class)
class SwipeRowsUiTest {
    @BeforeTest
    fun english() {
        I18n.language = AppLanguage.English
    }

    private val one = Song("v1", "Song One", "Artist A")
    private val two = Song("v2", "Song Two", "Artist B")
    private val three = Song("v3", "Song Three", "Artist C")
    private val log = mutableListOf<String>()
    private val actions = object : SongActions {
        override fun playNext(songs: List<Song>) { log += "next " + songs.joinToString { it.videoId } }
        override fun addToQueue(songs: List<Song>) { log += "add " + songs.joinToString { it.videoId } }
        override fun showInfo(song: Song) = Unit
    }

    @Test
    fun flickRightPlaysNext() = runComposeUiTest {
        var clicked = 0
        setContent {
            CompositionLocalProvider(LocalSongActions provides actions) { SongRow(one, onClick = { clicked++ }) }
        }
        onNodeWithText("Song One").performTouchInput { swipe(Offset(0f, centerY), Offset(400f, centerY), 120) }
        waitForIdle()
        assertEquals(listOf("next v1"), log.toList())
        assertEquals(0, clicked)
        // 短く動かしただけなら何もしない
        onNodeWithText("Song One").performTouchInput { swipe(Offset(0f, centerY), Offset(30f, centerY), 400) }
        waitForIdle()
        assertEquals(listOf("next v1"), log.toList())
    }

    @Test
    fun flickLeftAddsToQueue() = runComposeUiTest {
        var clicked = 0
        setContent {
            CompositionLocalProvider(LocalSongActions provides actions) { SongRow(one, onClick = { clicked++ }) }
        }
        onNodeWithText("Song One").performTouchInput { swipe(Offset(600f, centerY), Offset(150f, centerY), 120) }
        waitForIdle()
        assertEquals(listOf("add v1"), log.toList())
        assertEquals(0, clicked)
        // 短く動かしただけなら何もしない
        onNodeWithText("Song One").performTouchInput { swipe(Offset(600f, centerY), Offset(570f, centerY), 400) }
        waitForIdle()
        assertEquals(listOf("add v1"), log.toList())
    }

    @Test
    fun holdingShowsBothButtons() = runComposeUiTest {
        var clicked = 0
        setContent {
            CompositionLocalProvider(LocalSongActions provides actions) { SongRow(one, onClick = { clicked++ }) }
        }
        onNodeWithText("Song One").performTouchInput {
            down(Offset(0f, centerY))
            repeat(10) { moveBy(Offset(25f, 0f)) }
        }
        mainClock.advanceTimeBy(700)
        onNodeWithText("Song One").performTouchInput { up() }
        waitForIdle()
        // 押さえたまま止めたので、離しても「次に再生」はしない
        assertEquals(emptyList(), log.toList())
        onNodeWithText("Add to queue").performClick()
        waitForIdle()
        assertEquals(listOf("add v1"), log.toList())
        assertEquals(0, clicked)
    }

    @Test
    fun flickingAQueueRowRemovesIt() = runComposeUiTest {
        val removed = mutableListOf<Int>()
        val player = FakePlayer(PlayerState(current = one, queue = listOf(one, two, three), currentIndex = 0), removed)
        setContent {
            CompositionLocalProvider(LocalSongActions provides actions) {
                NowPlayingScreen(player.state.value, player, onCollapse = {}, onOutputDevice = null, onMessage = {})
            }
        }
        onNodeWithContentDescription("Queue").performClick()
        // 左にも右にも払える
        onNodeWithText("Song Three").performTouchInput { swipe(Offset(300f, centerY), Offset(-250f, centerY), 100) }
        waitForIdle()
        assertEquals(listOf(2), removed.toList())
        onNodeWithText("Song Two").performTouchInput { swipe(Offset(200f, centerY), Offset(750f, centerY), 100) }
        waitForIdle()
        assertEquals(listOf(2, 1), removed.toList())
        // 再生中の曲は消えない
        onNode(hasText("Song One") and hasContentDescription("Reorder")).performTouchInput { swipe(Offset(200f, centerY), Offset(750f, centerY), 100) }
        waitForIdle()
        assertEquals(listOf(2, 1), removed.toList())
    }

    private class FakePlayer(initial: PlayerState, private val removed: MutableList<Int>) : PlayerController {
        override val state = MutableStateFlow(initial)
        override fun playQueue(songs: List<Song>, startIndex: Int, shuffle: Boolean) = Unit
        override fun playNext(songs: List<Song>) = Unit
        override fun addToQueue(songs: List<Song>) = Unit
        override fun togglePlayPause() = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun skipToIndex(index: Int) = Unit
        override fun moveQueueItem(from: Int, to: Int) = Unit
        override fun removeQueueItem(index: Int) { removed += index }
        override fun clearQueue() = Unit
        override fun shuffleQueue() = Unit
        override fun removeDuplicates() = Unit
        override fun setRepeatOne(enabled: Boolean) = Unit
        override fun setEndAction(action: EndAction) = Unit
        override fun clearError() = Unit
    }
}
