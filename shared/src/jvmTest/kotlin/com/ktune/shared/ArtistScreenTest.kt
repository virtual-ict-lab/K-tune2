package com.ktune.shared

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.ktune.shared.i18n.AppLanguage
import com.ktune.shared.i18n.I18n
import com.ktune.shared.model.ArtistDetails
import com.ktune.shared.model.ArtistShelf
import com.ktune.shared.model.CollectionKind
import com.ktune.shared.model.CollectionPage
import com.ktune.shared.model.MusicItem
import com.ktune.shared.model.ShelfMore
import com.ktune.shared.model.Song
import com.ktune.shared.ui.ArtistPageState
import com.ktune.shared.ui.ArtistScreen
import com.ktune.shared.ui.ShelfScreen
import com.ktune.shared.ui.ShelfState
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** アーティストの画面の棚と「すべて表示」。 */
@OptIn(ExperimentalTestApi::class)
class ArtistScreenTest {
    @BeforeTest
    fun english() {
        I18n.language = AppLanguage.English
    }

    private fun album(title: String): MusicItem = MusicItem.CollectionItem("MPRE$title", title, "", null, CollectionKind.Album)

    @Test
    fun songsAndShelvesCanBeOpened() = runComposeUiTest {
        val albums = ArtistShelf("Albums", listOf(album("First")), ShelfMore("MPADUC1", "P"))
        val page = CollectionPage(
            "Singer", "10M monthly audience", null, listOf(Song("a", "Top A", "Singer"), Song("b", "Top B", "Singer")), null,
            artist = ArtistDetails("Top songs", "VLall", listOf(albums)),
        )
        val state = ArtistPageState()
        val played = mutableListOf<Int>()
        val opened = mutableListOf<MusicItem>()
        val all = mutableListOf<ArtistShelf>()
        setContent {
            ArtistScreen(
                page, state, currentVideoId = null, onPlayAll = {}, onPlaySong = { played += it },
                onItemClick = { item, _ -> opened += item }, onShowAll = { all += it }, contentPadding = PaddingValues(),
            )
        }
        onNodeWithText("10M monthly audience").assertIsDisplayed()
        onNodeWithText("Top B").performClick()
        onAllNodesWithText("Show all")[0].performClick()
        onAllNodesWithText("Show all")[1].performClick()
        onNodeWithText("First").performClick()
        assertEquals(listOf(1), played.toList())
        assertEquals(listOf(album("First")), opened.toList())
        assertEquals(listOf<String?>("VLall", "MPADUC1"), all.map { it.more?.browseId })
    }

    @Test
    fun showAllKeepsItemsWhenLoadingFailsAndCanRetry() = runComposeUiTest {
        val shelf = ArtistShelf("Singles", listOf(album("First")), ShelfMore("MPADUC1", "P"))
        val state = ShelfState()
        var online = false
        setContent {
            ShelfScreen(
                shelf, state, load = { if (online) it.items + album("Second") else error("offline") },
                onItemClick = { _, _ -> }, contentPadding = PaddingValues(),
            )
        }
        onNodeWithText("First").assertIsDisplayed()
        online = true
        onNodeWithText("Couldn't load. Tap to retry").performClick()
        waitForIdle()
        onNodeWithText("First").assertIsDisplayed()
        onNodeWithText("Second").assertIsDisplayed()
    }
}
