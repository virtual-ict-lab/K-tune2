package com.ktune.shared

import com.ktune.shared.model.Song
import com.ktune.shared.model.SongMatch
import com.ktune.shared.model.SongMatch.DurationRule
import com.ktune.shared.model.SongText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SongMatchTest {
    private val mv = Song("mv", "YOASOBI「ハルカ」Official Music Video", "YOASOBI", durationText = "4:40")
    private fun song(id: String, title: String, duration: String?) = Song(id, title, "YOASOBI", durationText = duration)

    @Test
    fun versionTags() {
        assertEquals(setOf("instrumental", "acoustic"), SongMatch.versionTags("ハルカ (Acoustic Instrumental)"))
        assertTrue(SongMatch.versionTags("Olive Delivery").isEmpty())
        assertEquals(setOf("inst"), SongMatch.versionTags("夜に駆ける (Inst.)"))
        assertEquals(setOf("first take"), SongMatch.versionTags("群青 -THE FIRST TAKE-"))
        assertEquals(setOf("カラオケ"), SongMatch.versionTags("アイドル（カラオケ）"))
    }

    @Test
    fun extraVersionOnlyWhenOriginalHasNone() {
        assertTrue(SongMatch.hasExtraVersion("ハルカ", "ハルカ (Acoustic Instrumental)"))
        assertTrue(!SongMatch.hasExtraVersion("ハルカ (Acoustic Instrumental)", "ハルカ (Acoustic Instrumental)"))
        // 同じ意味の表記は同じ版とみなす
        assertTrue(!SongMatch.hasExtraVersion("夜に駆ける (Inst.)", "夜に駆ける (Instrumental)"))
    }

    @Test
    fun durationParsing() {
        assertEquals(244, SongText.parseDurationSec("4:04"))
        assertEquals(3723, SongText.parseDurationSec("1:02:03"))
        // 分からない長さは null（長さでは判定しない）
        assertNull(SongText.parseDurationSec(""))
    }

    @Test
    fun picksPlainSongOverOtherVersions() {
        val candidates = listOf(
            song("inst", "ハルカ (Acoustic Instrumental)", "4:02"),
            song("live", "ハルカ (Live)", "4:30"),
            song("plain", "ハルカ", "4:04"),
        )
        assertEquals("plain", SongMatch.pick(mv, candidates, DurationRule.OriginalIsVideo)?.videoId)
    }

    @Test
    fun picksNothingWhenOnlyOtherVersions() {
        val candidates = listOf(song("inst", "ハルカ (Acoustic Instrumental)", "4:02"), song("live", "ハルカ (Live)", "4:30"))
        assertNull(SongMatch.pick(mv, candidates, DurationRule.OriginalIsVideo))
    }

    @Test
    fun keepsInstrumentalWhenOriginalIsInstrumental() {
        val original = song("orig", "ハルカ (Acoustic Instrumental)", "4:02")
        val candidates = listOf(song("inst", "ハルカ (Acoustic Instrumental)", "4:02"))
        assertEquals("inst", SongMatch.pick(original, candidates, DurationRule.SameKind)?.videoId)
    }

    @Test
    fun picksNothingWhenFarTooShort() {
        val original = song("orig", "ハルカ", "4:04")
        val candidates = listOf(song("short", "ハルカ", "1:30"))
        assertNull(SongMatch.pick(original, candidates, DurationRule.SameKind))
        assertNull(SongMatch.pick(original, candidates, DurationRule.OriginalIsVideo))
    }

    @Test
    fun doesNotPickTranslatedVersionForJapaneseSong() {
        // 英語表示では日本語の曲名に訳が付く（「アイドル - Idol」）。英語版の「Idol」も含まれてしまうが、選ばない
        val original = song("orig", "アイドル - Idol", "3:47")
        val candidates = listOf(song("english", "Idol", "3:46"), song("japanese", "アイドル", "3:34"))
        assertEquals("japanese", SongMatch.pick(original, candidates, DurationRule.OriginalIsVideo)?.videoId)
        // 日本語版が見つからなければ、英語版で代わりにしない
        assertNull(SongMatch.pick(original, candidates.take(1), DurationRule.OriginalIsVideo))
        // MV の曲名に英語が混じっていても同じ
        val mvTitle = song("mv", "YOASOBI - Idol / アイドル (Official Music Video)", "3:47")
        assertEquals("japanese", SongMatch.pick(mvTitle, candidates, DurationRule.OriginalIsVideo)?.videoId)
    }

    @Test
    fun languageVersionIsAnotherVersion() {
        assertTrue(SongMatch.hasExtraVersion("Idol", "Idol (English)"))
        assertTrue(SongMatch.hasExtraVersion("怪物", "怪物 (英語版)"))
        assertTrue(!SongMatch.hasExtraVersion("Idol (English)", "Idol (English)"))
        val original = song("orig", "Monster", "3:30")
        val candidates = listOf(song("english", "Monster (English Version)", "3:30"), song("plain", "Monster", "3:31"))
        assertEquals("plain", SongMatch.pick(original, candidates, DurationRule.SameKind)?.videoId)
    }

    @Test
    fun keepsMatchingWhenBothHaveJapanese() {
        val original = song("orig", "【MV】アイドル／YOASOBI 推しの子 OP", "3:47")
        assertEquals("japanese", SongMatch.pick(original, listOf(song("japanese", "アイドル", "3:34")), DurationRule.OriginalIsVideo)?.videoId)
    }

    @Test
    fun doesNotPickFanMadeVideoWithArtistOnlyInTitle() {
        // issue #13: 年齢制限で元の MV が取れず、別の人が作った太鼓の譜面動画が流れた
        val original = Song("z_Jl4wOZwvs", "[MV] 回収不能", "アキラブ", durationText = "3:28")
        val taiko = Song("taiko", "【TaikoNijiiroDondaEx 創作譜面】回収不能 - アキラブ", "しーえす", durationText = "3:39")
        assertNull(SongMatch.pick(original, listOf(taiko), DurationRule.CandidateIsVideo))
        // 曲名とアーティスト名だけの動画なら、投稿者が違っても同じ曲とみなす
        val label = Song("label", "アキラブ - 回収不能", "Some Label", durationText = "3:30")
        assertEquals("label", SongMatch.pick(original, listOf(taiko, label), DurationRule.CandidateIsVideo)?.videoId)
    }

    @Test
    fun doesNotMatchWithoutArtist() {
        // issue #13: 投稿者名が記号だけの動画で、曲名が同じ別の人の曲が流れた
        val original = Song("F3LCPNIg25M", "Chocolate Planet (feat. 妃苺)", "\u034d", durationText = "3:13")
        val other = Song("other", "Chocolate Planet", "Kuku Dokei", durationText = "3:24")
        assertNull(SongMatch.pick(original, listOf(other), DurationRule.OriginalIsVideo))
        // 曲名が英語だけでも同じ（アーティスト名が分からなければ差し替えない）
        val english = original.copy(title = "Chocolate Planet")
        assertNull(SongMatch.pick(english, listOf(other), DurationRule.OriginalIsVideo))
        assertNull(SongMatch.pick(english.copy(artists = ""), listOf(other), DurationRule.OriginalIsVideo))
    }

    @Test
    fun prefersExactTitle() {
        val original = song("orig", "ハルカ", "4:04")
        val candidates = listOf(song("two", "ハルカ 2", "4:04"), song("plain", "ハルカ", "4:04"))
        assertEquals("plain", SongMatch.pick(original, candidates, DurationRule.SameKind)?.videoId)
    }

    @Test
    fun durationRules() {
        // MV が音源より少し長いのは普通
        assertEquals(1, SongMatch.durationScore(280, 264, DurationRule.OriginalIsVideo))
        // MV が音源より 20 秒以上短いのはおかしい
        assertNull(SongMatch.durationScore(200, 244, DurationRule.OriginalIsVideo))
        // 長さが分からなければ判定しない
        assertEquals(0, SongMatch.durationScore(null, 244, DurationRule.SameKind))
        assertEquals(3, SongMatch.durationScore(244, 246, DurationRule.CandidateIsVideo))
    }
}
