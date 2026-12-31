package com.ktune.android.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import com.ktune.shared.i18n.tr
import com.ktune.shared.model.ResolvedStream
import com.ktune.shared.youtube.StreamRefusedException
import com.ktune.shared.youtube.YouTubeMusic
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * `ktune://song/<videoId>` を開くと、InnerTubeXで実際の再生URLを解決して読み込むDataSource。
 *
 * YouTubeの音声URLは一度に大きな範囲を要求すると速度制限されることがあるので、
 * 1MB程度の範囲リクエストに分けて順番に読み込む。
 */
@UnstableApi
class YouTubeDataSource(
    private val youTube: YouTubeMusic,
    private val httpFactory: HttpDataSource.Factory,
    private val resolve: suspend (videoId: String) -> ResolvedStream,
) : BaseDataSource(/* isNetwork = */ true) {

    /**
     * @param resolve 再生URLの取得方法。ダウンロードでは、ダウンロード用の音質で取得する
     */
    class Factory(
        private val youTube: YouTubeMusic,
        private val resolve: suspend (videoId: String) -> ResolvedStream = { youTube.resolveStream(it) },
    ) : DataSource.Factory {
        private val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)

        override fun createDataSource(): YouTubeDataSource = YouTubeDataSource(youTube, httpFactory, resolve)
    }

    private var uri: Uri? = null
    private var videoId: String? = null
    private var stream: ResolvedStream? = null
    private var upstream: HttpDataSource? = null
    private var opened = false

    /** 次に読むバイトの、ファイル先頭からの位置。 */
    private var position = 0L

    /** 読み込みを終える位置（この位置は含まない）。不明なら -1。 */
    private var end = -1L

    /** 今開いている範囲リクエストで、残り何バイト読めるか。上限なしなら -1。 */
    private var chunkRemaining = 0L

    /** 範囲の途中で切られたときに取り直した回数。 */
    private var reopenCount = 0

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val videoId = dataSpec.uri.lastPathSegment ?: throw IOException(tr("曲IDがありません: ${dataSpec.uri}", "Missing song ID: ${dataSpec.uri}", "معرّف الأغنية مفقود: ${dataSpec.uri}", "Mankas ID de kanto: ${dataSpec.uri}"))
        songFromUri(dataSpec.uri)?.let(youTube::rememberSong)
        transferInitializing(dataSpec)

        this.videoId = videoId
        position = dataSpec.position
        try {
            openWithStream(videoId, dataSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            // URLの期限切れなど。1回だけ取り直す
            if (!e.isExpired()) throw e
            runBlocking { youTube.invalidateStream(videoId) }
            openWithStream(videoId, dataSpec)
        }

        opened = true
        transferStarted(dataSpec)
        return if (end >= 0) end - position else C.LENGTH_UNSET.toLong()
    }

    private fun openWithStream(videoId: String, dataSpec: DataSpec) {
        val resolved = try {
            runBlocking { resolve(videoId) }
        } catch (e: Exception) {
            throw resolveFailure(e)
        }
        stream = resolved
        end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.position + dataSpec.length else resolved.contentLength ?: -1L
        openChunk()
    }

    /** 断られたときの説明はそれだけで読めるので、前置きを付けない。 */
    private fun resolveFailure(e: Exception) = IOException(
        if (e is StreamRefusedException) {
            e.message
        } else {
            tr("再生URLを取得できませんでした: ${e.message}", "Couldn't get the playback URL: ${e.message}", "تعذّر الحصول على رابط التشغيل: ${e.message}", "Ne eblis akiri la ludan URL: ${e.message}")
        },
        e,
    )

    private fun HttpDataSource.InvalidResponseCodeException.isExpired() = responseCode == 403 || responseCode == 410

    /**
     * 続きの範囲を開く。曲の途中でも URL の期限が切れることがある（一時停止して時間がたってから再開したときなど）ので、
     * そのときは URL を取り直して、同じ位置から1回だけ開き直す。
     */
    private fun openNextChunk() {
        try {
            openChunk()
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            val id = videoId
            if (!e.isExpired() || id == null) throw e
            runBlocking { youTube.invalidateStream(id) }
            stream = try {
                runBlocking { resolve(id) }
            } catch (cause: Exception) {
                throw resolveFailure(cause)
            }
            openChunk()
        }
    }

    private fun openChunk() {
        upstream?.close()
        val s = stream ?: throw IOException(tr("ストリームが未解決です", "Stream not resolved", "لم يُحدَّد البث", "Fluo ne solvita"))
        val length = if (end >= 0) minOf(s.chunkSize, end - position) else C.LENGTH_UNSET.toLong()
        val source = httpFactory.createDataSource().apply {
            s.headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        val spec = DataSpec.Builder()
            .setUri(s.url)
            .setPosition(position)
            .setLength(length)
            .build()
        source.open(spec)
        upstream = source
        chunkRemaining = if (length == C.LENGTH_UNSET.toLong()) -1L else length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (end >= 0 && position >= end) return C.RESULT_END_OF_INPUT
        if (chunkRemaining == 0L) openNextChunk()

        val toRead = if (chunkRemaining > 0) minOf(length.toLong(), chunkRemaining).toInt() else length
        val read = (upstream ?: throw IOException(tr("開く前に読もうとしました", "Tried to read before opening", "محاولة قراءة قبل الفتح", "Provis legi antaŭ malfermo"))).read(buffer, offset, toRead)
        if (read == C.RESULT_END_OF_INPUT) {
            // サーバーが範囲の途中で切った場合は、続きから取り直す
            if (end >= 0 && position < end && reopenCount++ < 3) {
                chunkRemaining = 0
                return read(buffer, offset, length)
            }
            return C.RESULT_END_OF_INPUT
        }
        reopenCount = 0
        position += read
        if (chunkRemaining > 0) chunkRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            upstream?.close()
        } finally {
            upstream = null
            stream = null
            videoId = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
