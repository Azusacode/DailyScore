// app/src/main/java/com/dailyscore/app/ui/SwipeRow.kt
// 和邮件一样的滑动操作：左滑删除，右滑编辑。滑过阈值松手就执行，卡片自动弹回（删除后这一行会从列表里消失）。
package com.dailyscore.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Suppress("DEPRECATION")
@Composable
fun SwipeRow(
    deleteTitle: String,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    if (onEdit == null && onDelete == null) {
        content()
        return
    }
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> onEdit?.invoke()
                SwipeToDismissBoxValue.EndToStart -> onDelete?.invoke()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            false   // 不保持划开状态，执行后弹回
        },
        positionalThreshold = { total -> total * 0.4f },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = onEdit != null,
        enableDismissFromEndToStart = onDelete != null,
        backgroundContent = {
            val direction = state.dismissDirection
            val toEdit = direction == SwipeToDismissBoxValue.StartToEnd
            val toDelete = direction == SwipeToDismissBoxValue.EndToStart
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        when {
                            toEdit -> Color(0xFF2F7CF6)
                            toDelete -> Color(0xFFE5484D)
                            else -> Color.Transparent
                        },
                    )
                    .padding(horizontal = 20.dp),
                contentAlignment = if (toDelete) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                if (toEdit || toDelete) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (toEdit) "✎ 编辑" else "🗑 $deleteTitle",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            modifier = Modifier.width(80.dp),
                        )
                    }
                }
            }
        },
    ) {
        content()
    }
}
