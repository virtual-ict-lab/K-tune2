package com.ktune.shared.model

import kotlin.math.abs
import kotlin.math.max

/**
 * 検索結果から「同じ曲」を選ぶための判定。
 * インスト・ライブ・カバー・別の言語などの別バージョンを外し、残った候補から曲名・アーティスト・長さがいちばん近いものを選ぶ。
 */
object SongMatch {
    /** 英語のバージョン表記。単語単位で探す（"Olive" の "live" は拾わない）。 */
    private val asciiTags = listOf(
        "instrumental", "inst", "off vocal", "offvocal", "karaoke", "acoustic", "unplugged", "remix", "live", "cover",
        "sped up", "speed up", "slowed", "nightcore", "ver", "version", "tv size", "acapella", "a cappella", "8bit", "first take",
        // 言語の版（英語版など）も別の版として扱う
        "english", "japanese", "korean", "chinese", "spanish",
    )

    /** 日本語のバージョン表記。部分一致で探す。 */
    private val japaneseTags = listOf(
        "インスト", "オフボーカル", "カラオケ", "アコースティック", "弾き語り", "リミックス", "ライブ", "カバー",
        "英語", "日本語", "韓国語", "中国語",
    )

    /** 同じ意味の表記をそろえる（元が「(Inst.)」で候補が「(Instrumental)」なら同じ版とみなす）。 */
    private val sameMeaning = mapOf(
        "inst" to "instrumental", "インスト" to "instrumental",
        "offvocal" to "off vocal", "オフボーカル" to "off vocal",
        "カラオケ" to "karaoke", "アコースティック" to "acoustic", "リミックス" to "remix", "ライブ" to "live", "カバー" to "cover",
        "英語" to "english", "日本語" to "japanese", "韓国語" to "korean", "中国語" to "chinese",
        "version" to "ver", "speed up" to "sped up", "a cappella" to "acapella",
    )

    /** 英語の表記の正規表現。語の中の空白は、空白・ハイフン・下線のどれでもよい（"Sped-Up"、"TV_size"）。 */
    private val asciiPatterns = asciiTags.map { tag ->
        tag to Regex("(?<![a-z0-9])" + tag.split(' ').joinToString("[\\s\\-_]+") { Regex.escape(it) } + "(?![a-z0-9])")
    }

    /** 曲名に含まれるバージョン表記（正規化する前の曲名を渡す）。 */
    fun versionTags(title: String): Set<String> {
        val lower = title.lowercase()
        return buildSet {
            asciiPatterns.forEach { (tag, regex) -> if (regex.containsMatchIn(lower)) add(tag) }
            japaneseTags.forEach { if (it in lower) add(it) }
        }
    }

    /** 候補の曲名に、元の曲名にないバージョン表記が一つでもあるか。 */
    fun hasExtraVersion(originalTitle: String, candidateTitle: String): Boolean {
        fun canonical(title: String) = versionTags(title).map { sameMeaning[it] ?: it }.toSet()
        return (canonical(candidateTitle) - canonical(originalTitle)).isNotEmpty()
    }

    /** 長さの比べ方。 */
    enum class DurationRule {
        /** 元が MV で、候補が音源。 */
        OriginalIsVideo,
        /** 元が音源で、候補が MV。 */
        CandidateIsVideo,
        /** 音源同士・動画同士。 */
        SameKind,
    }

    /**
     * 長さの点数。比べてはいけないほど違えば null（除外）。どちらかの長さが分からなければ 0。
     * MV は前後の演出の分だけ音源より長いことが多く、短いことはまれなので、「MV − 音源」を基準にする。
     */
    fun durationScore(originalSec: Int?, candidateSec: Int?, rule: DurationRule): Int? {
        if (originalSec == null || candidateSec == null) return 0
        val diff = when (rule) {
            DurationRule.OriginalIsVideo -> originalSec - candidateSec
            DurationRule.CandidateIsVideo -> candidateSec - originalSec
            DurationRule.SameKind -> candidateSec - originalSec
        }
        val tooFar = when (rule) {
            DurationRule.SameKind -> abs(diff) > 20
            else -> {
                val audioSec = if (rule == DurationRule.OriginalIsVideo) candidateSec else originalSec
                diff < -20 || diff > max(audioSec * 0.4, 90.0)
            }
        }
        if (tooFar) return null
        return when {
            abs(diff) <= 5 -> 3
            abs(diff) <= 20 -> 1
            else -> 0
        }
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** ラテン文字以外の文字（かな・漢字・ハングルなど）だけを抜き出す。 */
    private fun nativeLetters(s: String) = s.filter { it.isLetter() && it.code > 0x024F }

    /**
     * 同じ言語の版か。元の曲名にかな・漢字などがあれば、候補にもその文字が入っていなければならない。
     * 英語表示では日本語の曲名に訳が付く（「アイドル - Idol」）ので、含むかどうかだけで比べると
     * 英語版の「Idol」まで同じ曲になってしまう。
     */
    fun sameLanguage(originalTitle: String, candidateTitle: String): Boolean {
        val original = nativeLetters(SongText.cleanTitle(originalTitle))
        if (original.isEmpty()) return true
        val candidate = nativeLetters(SongText.cleanTitle(candidateTitle))
        return candidate.isNotEmpty() && (original.contains(candidate) || candidate.contains(original))
    }

    /**
     * 曲名とアーティスト名がおおむね合うか（片方がもう片方を含めばよい）。点数を付ける前の絞り込みに使う。
     * アーティスト名が分からない曲は、曲名だけでは同じ曲と言えないので合わないことにする。
     */
    fun roughlySame(title: String, artist: String, candidate: Song): Boolean {
        val a = norm(SongText.cleanTitle(title))
        val b = norm(SongText.cleanTitle(candidate.title))
        if (a.isEmpty() || b.isEmpty()) return false
        val titleOk = a == b || (a.length >= 3 && b.contains(a)) || (b.length >= 3 && a.contains(b))
        val mainArtist = norm(SongText.mainArtist(artist))
        if (mainArtist.isEmpty()) return false
        val candidateArtists = norm(candidate.artists)
        val artistOk = candidateArtists.contains(mainArtist) || mainArtist.contains(candidateArtists.ifEmpty { "-" }) ||
            artistOnlyInTitle(a, mainArtist, b)
        return titleOk && artistOk
    }

    /**
     * 投稿者は違うが、曲名に「曲名 - アーティスト」の形でアーティストが入っている動画（レーベルのチャンネルの MV など）か。
     * 曲名とアーティスト名のほかに多くの文字が残るもの（「【太鼓 創作譜面】曲名 - アーティスト」のような
     * 別の人が作った動画）は外す。
     */
    private fun artistOnlyInTitle(title: String, artist: String, candidateTitle: String): Boolean {
        if (!candidateTitle.contains(artist)) return false
        return candidateTitle.replace(title, "").replace(artist, "").length <= 4
    }

    /**
     * 検索結果の上位 [limit] 件から、[original] と同じ曲をいちばん近いものから一つ選ぶ。なければ null（差し替えない）。
     * 点数：曲名が完全一致 +3、アーティストが完全一致 +2、長さの差が 5 秒以内 +3・20 秒以内 +1。同点なら上にあるもの。
     */
    fun pick(original: Song, candidates: List<Song>, rule: DurationRule, limit: Int = 8): Song? {
        val title = norm(SongText.cleanTitle(original.title))
        val artist = norm(SongText.mainArtist(original.artists))
        val originalSec = SongText.parseDurationSec(original.durationText)
        var best: Song? = null
        var bestScore = Int.MIN_VALUE
        for (c in candidates.take(limit)) {
            if (c.videoId == original.videoId) continue
            if (!roughlySame(original.title, original.artists, c)) continue
            if (hasExtraVersion(original.title, c.title)) continue
            if (!sameLanguage(original.title, c.title)) continue
            val lengthScore = durationScore(originalSec, SongText.parseDurationSec(c.durationText), rule) ?: continue
            val score = (if (norm(SongText.cleanTitle(c.title)) == title) 3 else 0) +
                (if (artist.isNotEmpty() && norm(SongText.mainArtist(c.artists)) == artist) 2 else 0) +
                lengthScore
            // 同点なら先（検索結果で上）のものを残す
            if (score > bestScore) {
                best = c
                bestScore = score
            }
        }
        return best
    }
}
