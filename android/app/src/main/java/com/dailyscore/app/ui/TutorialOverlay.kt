// app/src/main/java/com/dailyscore/app/ui/TutorialOverlay.kt
// 使用导引遮罩：半透明背景 + 镂空高亮 + 气泡，位置来自 onGloballyPositioned 的窗口坐标。
package com.dailyscore.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dailyscore.app.data.TutorialController
import com.dailyscore.app.data.TutorialStep
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.collectAsState
import kotlin.math.max
import kotlin.math.min

@Composable
fun TutorialOverlay(
    controller: TutorialController,
    rootOrigin: Rect,
    addRect: Rect?,
    guideRect: Rect?,
    weekRect: Rect? = null,
    aiRect: Rect? = null,
    ieltsRect: Rect? = null,
    hasIelts: Boolean = false,
    onStart: () -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit,
    onSkip: () -> Unit,
) {
    val step by controller.step.collectAsState()
    val highlight = when (step) {
        TutorialStep.TapAdd -> addRect
        TutorialStep.Card, TutorialStep.Delete -> guideRect
        TutorialStep.Calendar -> weekRect
        TutorialStep.AiPlan -> aiRect
        TutorialStep.Ielts -> ieltsRect
        else -> null
    }
    val hole = highlight?.let {
        Rect(
            left = it.left - rootOrigin.left - 10f,
            top = it.top - rootOrigin.top - 10f,
            right = it.right - rootOrigin.left + 10f,
            bottom = it.bottom - rootOrigin.top + 10f,
        )
    }
    val dim = Color.Black.copy(alpha = 0.55f)
    val density = LocalDensity.current
    // 遮罩要吃掉触摸：只有镂空（高亮）的地方能点到下面的按钮 / 卡片
    val blockTouches = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent().changes.forEach { it.consume() }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 统一用像素计算（hole 来自 boundsInWindow，是像素），只在设置尺寸时换成 dp
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        fun dp(px: Float) = with(density) { max(px, 0f).toDp() }
        fun off(x: Float, y: Float) = IntOffset(x.toInt(), y.toInt())

        if (hole == null) {
            Box(Modifier.fillMaxSize().background(dim).then(blockTouches))
        } else {
            val top = hole.top.coerceIn(0f, hPx)
            val bottom = hole.bottom.coerceIn(0f, hPx)
            val left = hole.left.coerceIn(0f, wPx)
            val right = hole.right.coerceIn(0f, wPx)
            // 上、下两条铺满宽度，左右两块只占镂空那一行的高度
            Box(Modifier.width(dp(wPx)).height(dp(top)).background(dim).then(blockTouches))
            Box(Modifier.offset { off(0f, bottom) }.width(dp(wPx)).height(dp(hPx - bottom)).background(dim).then(blockTouches))
            Box(Modifier.offset { off(0f, top) }.width(dp(left)).height(dp(bottom - top)).background(dim).then(blockTouches))
            Box(Modifier.offset { off(right, top) }.width(dp(wPx - right)).height(dp(bottom - top)).background(dim).then(blockTouches))
            Box(
                Modifier
                    .offset { off(left, top) }
                    .width(dp(right - left))
                    .height(dp(bottom - top))
                    .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)),
            )
        }

        // 气泡位置：高亮在屏幕下半部分就放在它上方，否则放下方，避免出屏或被底部导航挡住
        val gapPx = with(density) { 16.dp.toPx() }
        val bubbleHeightPx = with(density) { 150.dp.toPx() }
        fun bubbleTop(): Float {
            val h = hole ?: return hPx / 3f
            val y = if (h.center.y > hPx / 2f) h.top - gapPx - bubbleHeightPx else h.bottom + gapPx
            return y.coerceIn(gapPx * 4f, max(hPx - bubbleHeightPx - gapPx, gapPx * 4f))
        }
        val maxWidthDp = with(density) { wPx.toDp() }.value

        when (step) {
            TutorialStep.Welcome -> CenterCard(
                title = "用 1 分钟学会添加和删除项目。",
                body = "先一起加一个「背单词」。",
                actionTitle = "开始",
                onAction = onStart,
            )
            TutorialStep.TapAdd -> Bubble(
                text = "点右上角的「＋ 添加」添加项目",
                actionTitle = null,
                onAction = null,
                top = bubbleTop(),
                maxWidth = maxWidthDp,
            )
            TutorialStep.Card -> Bubble(
                text = "这是你的项目卡片。做完后点「完成」打卡（这次先不用点）；点卡片可以修改内容，向右滑可以编辑。",
                actionTitle = "下一步",
                onAction = onNext,
                top = bubbleTop(),
                maxWidth = maxWidthDp,
            )
            TutorialStep.Delete -> Bubble(
                text = "把这张卡片向左滑：滑过一半会被吸过去，松手就删除；没过一半会弹回来。",
                actionTitle = null,
                onAction = null,
                top = bubbleTop(),
                maxWidth = maxWidthDp,
            )
            TutorialStep.Rules -> CenterCard(
                title = "记住：早上确认计划（锁定）之前，项目可以随便删；",
                body = "锁定后正式项目不能删，只能「放弃」，这一项计 0 分。",
                actionTitle = "下一步",
                onAction = onNext,
            )
            TutorialStep.Calendar -> Bubble(
                text = "点这里可以切到周视图或月视图：查看未来安排，不同颜色代表考试、假日、课程和打工。",
                actionTitle = "下一步",
                onAction = onNext,
                top = bubbleTop(),
                maxWidth = maxWidthDp,
            )
            TutorialStep.AiPlan -> Bubble(
                text = "点「✨」可以用一句话安排、删除或调整计划；需要先在「设置 → AI」填写 Key。",
                actionTitle = if (hasIelts) "下一步" else "完成",
                onAction = onNext,
                top = bubbleTop(),
                maxWidth = maxWidthDp,
            )
            TutorialStep.Ielts -> Bubble(
                text = "这里显示英语单词进度，可以在「设置 → 英语单词」里调整今天是第几天。",
                actionTitle = "完成",
                onAction = onFinish,
                top = bubbleTop(),
                maxWidth = maxWidthDp,
            )
            TutorialStep.EditForm -> Unit
        }

        // 跳过按钮放左上角（盖在「今日」标题上），避开右上角的「＋ 添加」
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 8.dp),
        ) {
            TextButton(onClick = onSkip) { Text("跳过导引") }
        }
    }
}

@Composable
private fun Bubble(text: String, actionTitle: String?, onAction: (() -> Unit)?, top: Float, maxWidth: Float) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .width(min(maxWidth - 32f, 330f).dp)
            .offset { IntOffset(0, top.toInt()) }
            .semantics { },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (actionTitle != null && onAction != null) {
                Button(onClick = onAction, modifier = Modifier.fillMaxWidth()) { Text(actionTitle) }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.CenterCard(
    title: String,
    body: String,
    actionTitle: String,
    onAction: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 10.dp,
        modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onAction, modifier = Modifier.fillMaxWidth()) { Text(actionTitle) }
        }
    }
}
