package com.ktune.shared

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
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

/** 曲一覧の右スライド（長く引くと次に再生・短く引くとボタン）・左フリック（キューに追加）と、再生キューのフリックでの削除。 */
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
        onNodeWithText("Song One").performTouchInput { swipe(Offset(0f, centerY), Offset(300f, centerY), 120) }
        waitForIdle()
        assertEquals(listOf("next v1"), log.toList())
        assertEquals(0, clicked)
        // 少しくらいなら斜めでもよい
        onNodeWithText("Song One").performTouchInput { swipe(Offset(0f, centerY - 15f), Offset(300f, centerY + 15f), 120) }
        waitForIdle()
        assertEquals(listOf("next v1", "next v1"), log.toList())
        // 短く動かしただけなら何もしない
        onNodeWithText("Song One").performTouchInput { swipe(Offset(0f, centerY), Offset(30f, centerY), 400) }
        waitForIdle()
        assertEquals(listOf("next v1", "next v1"), log.toList())
    }

    @Test
    fun diagonalSlideIsIgnored() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalSongActions provides actions) { SongRow(one, onClick = {}) }
        }
        // 真横から約27度ずれた向きでは、右にも左にも動かない
        onNodeWithText("Song One").performTouchInput { swipe(Offset(50f, centerY), Offset(250f, centerY - 100f), 150) }
        waitForIdle()
        onNodeWithText("Song One").performTouchInput { swipe(Offset(600f, centerY), Offset(300f, centerY + 150f), 150) }
        waitForIdle()
        assertEquals(emptyList(), log.toList())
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
    fun shortRightSlideShowsBothButtons() = runComposeUiTest {
        var clicked = 0
        setContent {
            CompositionLocalProvider(LocalSongActions provides actions) { SongRow(one, onClick = { clicked++ }) }
        }
        // 止めずに素早く払っても、短く引いただけならボタンを出す
        onNodeWithText("Song One").performTouchInput { swipe(Offset(0f, centerY), Offset(130f, centerY), 120) }
        waitForIdle()
        // 短く引いたので、離しても「次に再生」はしない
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

    /** フリックでの削除を付けた行でも、左のつまみを引いて並べ替えられる（少し横にずれても消えない）。 */
    @Test
    fun draggingTheHandleReordersTheQueue() = runComposeUiTest {
        val removed = mutableListOf<Int>()
        val moved = mutableListOf<Pair<Int, Int>>()
        val player = FakePlayer(PlayerState(current = one, queue = listOf(one, two, three), currentIndex = 0), removed, moved)
        setContent {
            CompositionLocalProvider(LocalSongActions provides actions) {
                NowPlayingScreen(player.state.value, player, onCollapse = {}, onOutputDevice = null, onMessage = {})
            }
        }
        onNodeWithContentDescription("Queue").performClick()
        waitForIdle()
        // 再生中ではない曲（2曲目）を、1つ下へ
        onAllNodesWithContentDescription("Reorder", useUnmergedTree = true)[1].performTouchInput { down(center) }
        repeat(14) {
            onRoot().performTouchInput { moveBy(Offset(1f, 5f)) }
            waitForIdle()
        }
        onRoot().performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(1 to 2), moved.toList())
        assertEquals(emptyList(), removed.toList())
    }

    private class FakePlayer(
        initial: PlayerState,
        private val removed: MutableList<Int>,
        private val moved: MutableList<Pair<Int, Int>> = mutableListOf(),
    ) : PlayerController {
        override val state = MutableStateFlow(initial)
        override fun playQueue(songs: List<Song>, startIndex: Int, shuffle: Boolean) = Unit
        override fun playNext(songs: List<Song>) = Unit
        override fun addToQueue(songs: List<Song>) = Unit
        override fun togglePlayPause() = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun skipToIndex(index: Int) = Unit
        override fun moveQueueItem(from: Int, to: Int) { moved += from to to }
        override fun removeQueueItem(index: Int) { removed += index }
        override fun clearQueue() = Unit
        override fun shuffleQueue() = Unit
        override fun removeDuplicates() = Unit
        override fun setRepeatOne(enabled: Boolean) = Unit
        override fun setEndAction(action: EndAction) = Unit
        override fun clearError() = Unit
    }
}
