// app/src/main/java/com/dailyscore/app/ui/SwipeRow.kt
// 和「邮件」一样的滑动操作：左滑删除，右滑编辑。
// 手感规则（对应 iOS Views/SwipeActions.swift）：
// - 没过卡片宽度一半：露出按钮后有阻力（每多拉 1 点只走 0.45 点），松手弹回「露出按钮」或收起
// - 过了一半：卡片被「吸」到底（弹簧动画），按钮撑满，图标贴着手指那一侧，有震动提示；松手执行
// - 按松手速度预测落点，同方向预测过半就执行（甩一下也能删）
// - 横向明显多于纵向才接管手势，不影响 LazyColumn 上下滚动
package com.dailyscore.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class SwipeOutcome { Commit, Reveal, Close }

/** 滑动的纯计算（对应 iOS DSSwipeMath，方便 JVM 测试）。 */
object DSSwipeMath {
    /** 跟手位移：过半之前加阻力，过半之后直接贴到边上（被吸过去）。 */
    fun displayed(translation: Float, width: Float, reveal: Float): Float {
        val half = width / 2f
        val sign = if (translation < 0f) -1f else 1f
        val d = abs(translation)
        if (d >= half) return sign * width
        if (d <= reveal) return translation
        return sign * (reveal + (d - reveal) * 0.45f)
    }

    /** 松手后去哪：执行 / 露出按钮 / 收起。 */
    fun outcome(
        translation: Float,
        predicted: Float,
        width: Float,
        reveal: Float,
        minFling: Float = 24f,
    ): SwipeOutcome {
        val half = width / 2f
        val sameDirection = (translation < 0f && predicted < 0f) || (translation > 0f && predicted > 0f)
        if (abs(translation) >= half || (abs(predicted) >= half && sameDirection && abs(translation) > minFling)) {
            return SwipeOutcome.Commit
        }
        if (abs(translation) >= reveal * 0.6f) return SwipeOutcome.Reveal
        return SwipeOutcome.Close
    }
}

@Composable
fun SwipeRow(
    deleteTitle: String = "删除",
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    if (onEdit == null && onDelete == null) {
        content()
        return
    }

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()

    val revealPx = with(density) { 84.dp.toPx() }
    val minFlingPx = with(density) { 24.dp.toPx() }
    val gapPx = with(density) { 6.dp.toPx() }
    val touchSlop = viewConfig.touchSlop

    var widthPx by remember { mutableFloatStateOf(with(density) { 360.dp.toPx() }) }
    val offset = remember { Animatable(0f) }
    var restOffset by remember { mutableFloatStateOf(0f) }

    val currentOnEdit by rememberUpdatedState(onEdit)
    val currentOnDelete by rememberUpdatedState(onDelete)

    fun clampDirection(raw: Float): Float {
        var x = raw
        if (currentOnEdit == null) x = minOf(x, 0f)
        if (currentOnDelete == null) x = maxOf(x, 0f)
        return x
    }

    fun closeAnimated() {
        restOffset = 0f
        scope.launch {
            offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .onSizeChanged { widthPx = maxOf(it.width.toFloat(), 200f) },
    ) {
        val currentOffset = offset.value
        val snappedFull = abs(currentOffset) >= widthPx - 1f

        if (currentOffset > 0.5f && currentOnEdit != null) {
            val btnWidthDp = with(density) { maxOf(currentOffset - gapPx, 0f).toDp() }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(btnWidthDp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF2F7CF6))
                    .clickable {
                        closeAnimated()
                        currentOnEdit?.invoke()
                    }
                    .padding(horizontal = if (snappedFull) 24.dp else 4.dp),
                contentAlignment = if (snappedFull) Alignment.CenterEnd else Alignment.Center,
            ) {
                if (currentOffset > revealPx * 0.5f) {
                    Text(
                        text = "✎ 编辑",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }

        if (currentOffset < -0.5f && currentOnDelete != null) {
            val absOffset = -currentOffset
            val btnWidthDp = with(density) { maxOf(absOffset - gapPx, 0f).toDp() }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(btnWidthDp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFE5484D))
                    .clickable {
                        closeAnimated()
                        currentOnDelete?.invoke()
                    }
                    .padding(horizontal = if (snappedFull) 24.dp else 4.dp),
                contentAlignment = if (snappedFull) Alignment.CenterStart else Alignment.Center,
            ) {
                if (absOffset > revealPx * 0.5f) {
                    Text(
                        text = "🗑 $deleteTitle",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .pointerInput(currentOnEdit != null, currentOnDelete != null, widthPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val tracker = VelocityTracker()
                        // 卡片跟着手指移动，局部坐标也跟着动：加上卡片当前偏移，换成不随卡片移动的坐标
                        val startX = down.position.x + offset.value
                        val startY = down.position.y
                        tracker.addPosition(down.uptimeMillis, Offset(startX, startY))
                        var totalDx = 0f
                        var totalDy = 0f
                        var horizontal: Boolean? = null
                        var wasSnapped = abs(offset.value) >= widthPx - 1f

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                // 手指抬起或取消
                                if (horizontal == true) {
                                    val raw = clampDirection(restOffset + totalDx)
                                    val vx = tracker.calculateVelocity().x
                                    val predicted = clampDirection(raw + vx * 0.2f)
                                    when (DSSwipeMath.outcome(raw, predicted, widthPx, revealPx, minFlingPx)) {
                                        SwipeOutcome.Commit -> {
                                            if (raw < 0f && currentOnDelete != null) {
                                                scope.launch {
                                                    offset.animateTo(-widthPx, tween(durationMillis = 180))
                                                    currentOnDelete?.invoke()
                                                    restOffset = 0f
                                                    offset.snapTo(0f)
                                                }
                                            } else if (raw > 0f && currentOnEdit != null) {
                                                closeAnimated()
                                                currentOnEdit?.invoke()
                                            } else {
                                                closeAnimated()
                                            }
                                        }

                                        SwipeOutcome.Reveal -> {
                                            val target = if (raw < 0f) -revealPx else revealPx
                                            restOffset = target
                                            scope.launch {
                                                offset.animateTo(
                                                    target,
                                                    spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                                )
                                            }
                                        }

                                        SwipeOutcome.Close -> closeAnimated()
                                    }
                                }
                                break
                            }

                            val stableX = change.position.x + offset.value
                            totalDx = stableX - startX
                            totalDy = change.position.y - startY

                            if (horizontal == null) {
                                if (hypot(totalDx, totalDy) > touchSlop) {
                                    horizontal = abs(totalDx) > abs(totalDy) * 1.2f
                                    if (horizontal == false) break
                                }
                            }

                            if (horizontal == true) {
                                change.consume()
                                tracker.addPosition(change.uptimeMillis, Offset(stableX, change.position.y))
                                val raw = clampDirection(restOffset + totalDx)
                                val target = if (raw == 0f) 0f else DSSwipeMath.displayed(raw, widthPx, revealPx)
                                val isSnapped = abs(target) >= widthPx - 1f
                                if (isSnapped != wasSnapped) {
                                    wasSnapped = isSnapped
                                    if (isSnapped) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    scope.launch {
                                        offset.animateTo(
                                            target,
                                            spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
                                        )
                                    }
                                } else {
                                    scope.launch { offset.snapTo(target) }
                                }
                            }
                        }
                    }
                }
        ) {
            content()
        }
    }
}
