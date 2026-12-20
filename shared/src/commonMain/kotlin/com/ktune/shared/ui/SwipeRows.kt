package com.ktune.shared.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 右にこれだけ引いて離すと「次に再生」。引いたまま止めておくとボタンが出る。 */
private val QueueSwipeThreshold = 80.dp
/** ボタンを出したときに、曲の行をずらしておく幅（ボタン2つ分）。 */
private val QueueButtonsWidth = 200.dp
/** 引いたまま、これだけ止めておくとボタンを出す。 */
private const val QueueHoldMillis = 450L
/** 指を離した勢いがこれより速ければ、短く引いただけでも操作したことにする（dp/秒）。 */
private const val FlingDpPerSecond = 1000f

/**
 * 曲一覧の行。右にフリックすると「次に再生」、左にフリックすると「キューに追加」。右に引いたまま止めておくと
 * 「次に再生」と「キューに追加」のボタンが出て、離してもそのまま残る（行を押すか左に戻すと閉じる）。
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
                    var overSlop = 0f
                    // 右向きは「次に再生」、左向きは「キューに追加」
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume(); overSlop = over
                    } ?: return@awaitEachGesture
                    settling?.cancel()
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var holdJob: Job? = null
                    fun update(dx: Float) {
                        // ボタンを出したら、指を離すまで行は動かさない（2つのボタンが見える位置に置いておく）
                        if (revealed && !wasOpen) return
                        x = (x + dx * dir).coerceIn(if (wasOpen) 0f else -buttonsWidth, buttonsWidth + threshold)
                        if (wasOpen) return
                        if (x >= threshold) {
                            if (holdJob == null) holdJob = scope.launch {
                                delay(QueueHoldMillis)
                                revealed = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                settle(buttonsWidth)
                            }
                        } else {
                            holdJob?.cancel(); holdJob = null
                        }
                    }
                    update(overSlop)
                    val finished = horizontalDrag(drag.id) { change ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        update(change.positionChange().x)
                        change.consume()
                    }
                    holdJob?.cancel()
                    val velocity = tracker.calculateVelocity().x * dir
                    when {
                        revealed && !wasOpen -> settle(buttonsWidth)
                        wasOpen -> if (finished && x > buttonsWidth / 2 && velocity > -fling) settle(buttonsWidth) else close()
                        finished && (x >= threshold || (velocity > fling && x > threshold / 3)) -> {
                            actions.playNext(listOf(song))
                            settle(0f)
                        }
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
                if (revealed) {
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
                        val ready = x >= threshold
                        Icon(
                            Icons.AutoMirrored.Filled.PlaylistPlay,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(if (ready) 28.dp else 24.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            tr("次に再生", "Play next", "تشغيل التالي", "Ludi poste"),
                            style = if (ready) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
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
            .then(
                if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var overSlop = 0f
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                            change.consume(); overSlop = over
                        } ?: return@awaitEachGesture
                        settling?.cancel()
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        x += overSlop
                        val finished = horizontalDrag(drag.id) { change ->
                            tracker.addPosition(change.uptimeMillis, change.position)
                            x += change.positionChange().x
                            change.consume()
                        }
                        val velocity = tracker.calculateVelocity().x
                        val sameWay = velocity * x > 0f
                        if (finished && width > 0 && (abs(x) > width * 0.4f || (sameWay && abs(velocity) > fling && abs(x) > width * 0.1f))) {
                            val target = if (x > 0f) width.toFloat() else -width.toFloat()
                            settle(target) { onRemove() }
                        } else {
                            settle(0f)
                        }
                    }
                },
            ),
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
