package com.ktune.shared.model

import kotlinx.serialization.Serializable

/** 再生できる1曲。 */
@Serializable
data class Song(
    val videoId: String,
    val title: String,
    val artists: String,
    val album: String? = null,
    val durationText: String? = null,
    val thumbnailUrl: String? = null,
)

/** ホームやライブラリに並ぶ項目。 */
sealed interface MusicItem {
    val title: String
    val subtitle: String
    val thumbnailUrl: String?

    data class SongItem(val song: Song) : MusicItem {
        override val title get() = song.title
        override val subtitle get() = song.artists
        override val thumbnailUrl get() = song.thumbnailUrl
    }

    /** プレイリスト・アルバム・アーティストなど、開くと曲一覧になるもの。 */
    data class CollectionItem(
        val browseId: String,
        override val title: String,
        override val subtitle: String,
        override val thumbnailUrl: String?,
        val kind: CollectionKind,
    ) : MusicItem
}

enum class CollectionKind { Playlist, Album, Artist, Other }

data class HomeSection(
    val title: String,
    val items: List<MusicItem>,
)

data class CollectionPage(
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val songs: List<Song>,
    val continuation: String?,
    /** 自分の YouTube Music のプレイリストで、曲の追加・削除・並べ替えや削除ができる。 */
    val editable: Boolean = false,
    /**
     * プレイリストの中での曲の ID（playlistSetVideoId）。[songs] と同じ並びで、無い曲は null。削除・並べ替えに使う。
     * 同じ曲が2回以上入っていても、1つずつ別の ID を持つ。
     */
    val setVideoIds: List<String?> = emptyList(),
    /** アーティスト（または個人のチャンネル）のページなら、その中身。[songs] は人気曲の上位だけ。 */
    val artist: ArtistDetails? = null,
)

/** アーティストのページの、曲以外の中身。 */
data class ArtistDetails(
    /** 「人気曲」の見出し。曲の棚がない個人のチャンネルでは null（[CollectionPage.songs] はページに並ぶ動画）。 */
    val songsTitle: String?,
    /** 全曲が入ったプレイリストの browseId（VL…）。 */
    val allSongsId: String?,
    /** 「アルバム」「おすすめのアーティスト」などの棚。YouTube Music の見出しと順番のまま。 */
    val shelves: List<ArtistShelf>,
)

data class ArtistShelf(val title: String, val items: List<MusicItem>, val more: ShelfMore? = null)

/** 棚の「すべて表示」の中身がある場所。 */
data class ShelfMore(val browseId: String, val params: String?) {
    /** 曲・動画のプレイリストとして開ける。違えば、カードの一覧（アルバムなど）。 */
    val isPlaylist: Boolean get() = browseId.startsWith("VL")
}

/** URL から取り込んだプレイリスト・ミックスリスト。 */
data class ImportedPlaylist(val title: String, val songs: List<Song>)

/** 曲のアーティスト（または動画の投稿者）と、そのページの browseId（UC…）。 */
data class ArtistLink(val browseId: String, val name: String)

/** プレイリストの続き（2ページ目以降）。 */
data class CollectionChunk(
    val songs: List<Song>,
    val continuation: String?,
    /** [CollectionPage.setVideoIds] と同じ。[songs] と同じ並び。 */
    val setVideoIds: List<String?> = emptyList(),
)

@Serializable
data class AccountInfo(
    val name: String,
    val email: String?,
    val photoUrl: String?,
)

/** ログイン情報。WebViewから取り出したCookieなど。 */
@Serializable
data class AuthSession(
    val cookie: String,
    val visitorData: String?,
    val dataSyncId: String?,
    val authUser: String?,
)

/** InnerTubeXが解決した再生用のストリーム情報。 */
@Serializable
data class ResolvedStream(
    val videoId: String,
    val url: String,
    val headers: Map<String, String>,
    val contentLength: Long?,
    val mimeType: String?,
    val chunkSize: Long,
    val expiresAtEpochMs: Long?,
    /** 基準の音量との差（dB）。プラスなら基準より大きい。 */
    val loudnessDb: Double? = null,
    val quality: String = "",
    val itag: Int? = null,
    val codecs: String? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    /** 取得に使ったクライアント（WEB_REMIX など）。 */
    val clientName: String? = null,
    /** 取得元（設定の「曲の取得元」の ID）。 */
    val sourceId: String? = null,
    /** 取得元の名前（「YouTube Music（音源）」など）。 */
    val sourceLabel: String? = null,
    /** 曲そのものとは別の動画（音源版・MV版）の音声を使ったとき、その動画の ID。 */
    val sourceVideoId: String? = null,
)

/** YouTube のコメント1件。 */
data class Comment(
    val id: String,
    val author: String,
    val authorPhotoUrl: String?,
    val text: String,
    val publishedTime: String,
    val likeCount: String?,
    val replyCount: String?,
    val isPinned: Boolean,
    val isCreator: Boolean,
)

data class CommentPage(
    val comments: List<Comment>,
    /** 続きを読み込むためのトークン。最後まで読んだら null。 */
    val continuation: String?,
    /** 「コメント 1,234 件」などの表示。 */
    val countText: String? = null,
)
