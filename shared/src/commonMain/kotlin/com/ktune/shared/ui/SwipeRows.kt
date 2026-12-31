package com.ktune.shared.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.ktune.shared.i18n.tr
import com.ktune.shared.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 右にこれだけ引いて離すとボタンを出す（左なら「キューに追加」）。 */
private val QueueSwipeThreshold = 80.dp
/** 右にこれだけ長く引いて離すと、ボタンを出さずにそのまま「次に再生」。 */
private val QueuePlayNextThreshold = 160.dp
/** ボタンを出したときに、曲の行をずらしておく幅（ボタン2つ分）。 */
private val QueueButtonsWidth = 200.dp
/**
 * 横のスライドとみなす傾きの上限（縦の動き ÷ 横の動き）。0.4 で真横から約22度まで。
 * これより斜めに動かしたときは、行は動かさず、一覧の縦のスクロールに任せる。
 */
private const val MaxHorizontalSlope = 0.4f
/** 指を離した勢いがこれより速ければ、短く引いただけでも操作したことにする（dp/秒）。 */
private const val FlingDpPerSecond = 1000f

/**
 * 指がほぼ真横に動いたときだけ、横のスライドの始まりとして受け取る。動いた向きが斜めすぎるときや、
 * 先に一覧の縦のスクロールが動き出したときは null を返す。返すのは指の id と、それまでに横に動いた量。
 */
private suspend fun AwaitPointerEventScope.awaitStrictHorizontalSlop(down: PointerInputChange): Pair<PointerId, Float>? {
    val slop = viewConfiguration.touchSlop
    var total = Offset.Zero
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return null
        if (!change.pressed || change.isConsumed) return null
        total += change.positionChange()
        if (total.getDistance() >= slop) {
            if (abs(total.y) > abs(total.x) * MaxHorizontalSlope) return null
            change.consume()
            return change.id to total.x
        }
        // 同じ動きを親（一覧の縦のスクロール）が受け取ったら譲る
        val after = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: return null
        if (after.isConsumed) return null
    }
}

/**
 * 曲一覧の行。右に長く引いて離すと「次に再生」、左にフリックすると「キューに追加」。右に短く引いて離すと
 * 「次に再生」と「キューに追加」のボタンが出て、そのまま残る（行を押すか左に戻すと閉じる）。
 * 横のスライドは、ほぼ真横に動かしたときだけ受け取る。
 * アラビア語など右から左に書く言語では、向きが左右逆になる。
 */
@Composable
fun SwipeToQueueRow(song: Song, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val actions = LocalSongActions.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val dir = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val density = LocalDensity.current
    val threshold = with(density) { QueueSwipeThreshold.toPx() }
    val playNextAt = with(density) { QueuePlayNextThreshold.toPx() }
    val buttonsWidth = with(density) { QueueButtonsWidth.toPx() }
    val fling = with(density) { FlingDpPerSecond.dp.toPx() }

    var x by remember { mutableFloatStateOf(0f) }
    // ボタンを出している（または出すことが決まった）
    var revealed by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<Job?>(null) }
    fun settle(target: Float) {
        settling?.cancel()
        settling = scope.launch { animate(x, target) { v, _ -> x = v } }
    }
    fun close() { revealed = false; settle(0f) }

    Box(
        modifier
            .fillMaxWidth()
            .pointerInput(song.videoId) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val wasOpen = revealed
                    // 右向きは短く引くとボタン、長く引くと「次に再生」。左向きは「キューに追加」
                    val (dragId, startDx) = awaitStrictHorizontalSlop(down) ?: return@awaitEachGesture
                    settling?.cancel()
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    fun update(dx: Float) {
                        val wasFar = x >= playNextAt
                        x = (x + dx * dir).coerceIn(if (wasOpen) 0f else -buttonsWidth, buttonsWidth + threshold)
                        // 「次に再生」になる幅を越えたら、指に知らせる
                        if (!wasOpen && !wasFar && x >= playNextAt) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    update(startDx)
                    val finished = horizontalDrag(dragId) { change ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        update(change.positionChange().x)
                        change.consume()
                    }
                    val velocity = tracker.calculateVelocity().x * dir
                    when {
                        wasOpen -> if (finished && x > buttonsWidth / 2 && velocity > -fling) settle(buttonsWidth) else close()
                        finished && x >= playNextAt -> {
                            actions.playNext(listOf(song))
                            settle(0f)
                        }
                        finished && x >= threshold -> { revealed = true; settle(buttonsWidth) }
                        finished && (x <= -threshold || (velocity < -fling && x < -threshold / 3)) -> {
                            actions.addToQueue(listOf(song))
                            settle(0f)
                        }
                        else -> settle(0f)
                    }
                }
            },
    ) {
        if (x > 0.5f) {
            Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.primaryContainer)) {
                if (revealed || x < playNextAt) {
                    Row(Modifier.fillMaxHeight().width(QueueButtonsWidth)) {
                        RevealedButton(tr("次に再生", "Play next", "تشغيل التالي", "Ludi poste"), Icons.AutoMirrored.Filled.PlaylistPlay) {
                            close(); actions.playNext(listOf(song))
                        }
                        RevealedButton(tr("キューに追加", "Add to queue", "إضافة إلى القائمة", "Aldoni al la vico"), Icons.AutoMirrored.Filled.PlaylistAdd) {
                            close(); actions.addToQueue(listOf(song))
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxHeight().padding(start = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // ここまで引くと、離せば「次に再生」
                        Icon(
                            Icons.AutoMirrored.Filled.PlaylistPlay,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            tr("次に再生", "Play next", "تشغيل التالي", "Ludi poste"),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        } else if (x < -0.5f) {
            // 左に引いているあいだは、右端に「キューに追加」
            Row(
                Modifier.matchParentSize().background(MaterialTheme.colorScheme.tertiaryContainer).padding(end = 20.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ready = x <= -threshold
                Text(
                    tr("キューに追加", "Add to queue", "إضافة إلى القائمة", "Aldoni al la vico"),
                    style = if (ready) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.AutoMirrored.Filled.PlaylistAdd,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(if (ready) 28.dp else 24.dp),
                )
            }
        }
        Box(
            Modifier
                .offset { IntOffset(x.roundToInt(), 0) }
                .then(if (abs(x) > 0.5f) Modifier.background(MaterialTheme.colorScheme.surface) else Modifier),
        ) {
            content()
            // ボタンを出しているあいだは、行を押すと閉じる（曲は再生しない）
            if (revealed) {
                Box(
                    Modifier.matchParentSize().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = ::close,
                    ),
                )
            }
        }
    }
}

@Composable
private fun RevealedButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxHeight().width(QueueButtonsWidth / 2).clickable(onClick = onClick).padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 左右どちらかにフリックすると消える行（再生キュー用）。幅の4割を超えて引くか、勢いよく払うと [onRemove] を呼ぶ。
 * 曲一覧と同じく、ほぼ真横に動かしたときだけ受け取る。
 * [resetKey] が変わったら（キューが実際に減ったら）、ずらした位置を元に戻す。
 */
@Composable
fun SwipeToRemoveRow(
    enabled: Boolean,
    onRemove: () -> Unit,
    resetKey: Any?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val fling = with(LocalDensity.current) { FlingDpPerSecond.dp.toPx() }
    var x by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(0) }
    val canSwipe by rememberUpdatedState(enabled)
    val remove by rememberUpdatedState(onRemove)
    var settling by remember { mutableStateOf<Job?>(null) }
    fun settle(target: Float, then: () -> Unit = {}) {
        settling?.cancel()
        settling = scope.launch { animate(x, target) { v, _ -> x = v }; then() }
    }
    LaunchedEffect(resetKey) { settling?.cancel(); x = 0f }

    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width }
            // 指が触れている途中でこの検出を付け外しすると、行の中のつまみのドラッグ（並べ替え）まで途切れる。
            // そのため、いつも付けておき、使えるかどうかは触れたときに確かめる
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!canSwipe) return@awaitEachGesture
                    val (dragId, startDx) = awaitStrictHorizontalSlop(down) ?: return@awaitEachGesture
                    settling?.cancel()
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    x += startDx
                    val finished = horizontalDrag(dragId) { change ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        x += change.positionChange().x
                        change.consume()
                    }
                    val velocity = tracker.calculateVelocity().x
                    val sameWay = velocity * x > 0f
                    if (finished && width > 0 && (abs(x) > width * 0.4f || (sameWay && abs(velocity) > fling && abs(x) > width * 0.1f))) {
                        val target = if (x > 0f) width.toFloat() else -width.toFloat()
                        settle(target) { remove() }
                    } else {
                        settle(0f)
                    }
                }
            },
    ) {
        if (abs(x) > 0.5f) {
            Box(
                Modifier.matchParentSize().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 24.dp),
                // 指の向きどおりに動かすので、言語の書く向きに関係なく左右で決める
                contentAlignment = if (x > 0f) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight,
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .absoluteOffset { IntOffset(x.roundToInt(), 0) }
                .then(if (abs(x) > 0.5f) Modifier.background(MaterialTheme.colorScheme.surface) else Modifier),
        ) { content() }
    }
}
