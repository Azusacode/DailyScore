// app/src/main/java/com/dailyscore/app/health/HealthCard.kt
// 今日页的「作息 / 健康」卡片，对应 iOS Views/HealthCardView.swift：
// 睡眠（来源标签、时长、深睡/REM、作息分）、一行日常指标、体能训练列表，以及健身一键完成按钮。
// 全部用 MaterialTheme 颜色，深色模式自动适配；设备没有 Health Connect 时由界面层隐藏整张卡片。
package com.dailyscore.app.health

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.model.DSSleepGoal
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.roundToInt

/** 作息分低于 5 分时用的橙色（深色/浅色主题下都清晰）。 */
private val SleepScoreLowColor = Color(0xFFEF6C00)

/** 健身一键完成按钮的绿色（深色/浅色主题下都清晰）。 */
private val GymGreen = Color(0xFF2E7D32)

/**
 * 健康卡界面状态。界面在「刷新 / 手动保存 / 训练完成」后重新构建它：
 * ```
 * val health = HealthConnectRepository.refresh(day, repo, context)
 * val state = HealthUiState.from(day, health, repo.score(day).sleep,
 *                                HealthConnectRepository.gymCandidates(repo.orderedItems(day), health))
 * ```
 */
data class HealthUiState(
    val loading: Boolean = false,
    val health: DSHealthDay? = null,
    val sleepScore: Double = 0.0,
    /** 健身自动核验候选（每个未完成健身项目最多一条）。 */
    val candidates: List<Pair<PlannedItemEntity, DSWorkout>> = emptyList(),
    /** "health" / "manual" / null（对应 DayRecordEntity.sleepSource）。 */
    val sleepSource: String? = null,
    val sleepStart: LocalDateTime? = null,
    val sleepEnd: LocalDateTime? = null,
    val asleepMinutes: Int? = null,
) {
    val hasSleep: Boolean
        get() = (sleepStart != null && sleepEnd != null) || asleepMinutes != null

    val hasManualSleep: Boolean get() = sleepSource == "manual"

    /** 正在读取健康数据（按钮转圈用）。 */
    fun asLoading(): HealthUiState = copy(loading = true)

    companion object {
        /** 由 Room 里的当天记录 + 健康数据构建；手动填写优先（与刷新写入规则一致）。 */
        fun from(
            day: DayRecordEntity,
            health: DSHealthDay?,
            sleepScore: Double,
            candidates: List<Pair<PlannedItemEntity, DSWorkout>> = emptyList(),
        ): HealthUiState {
            val manual = day.sleepSource == "manual"
            val dayStart = DSTime.toDateTime(day.sleepStart)
            val dayEnd = DSTime.toDateTime(day.sleepEnd)
            val start = if (manual) dayStart else health?.sleepStart ?: dayStart
            val end = if (manual) dayEnd else health?.sleepEnd ?: dayEnd
            val minutes = if (manual) day.asleepMinutes else health?.asleepMinutes ?: day.asleepMinutes
            return HealthUiState(
                health = health,
                sleepScore = sleepScore,
                candidates = candidates,
                sleepSource = day.sleepSource,
                sleepStart = start,
                sleepEnd = end,
                asleepMinutes = minutes,
            )
        }

        /** 没有健康数据、也没有睡眠记录时的空状态（仍可手动填写）。 */
        fun empty(day: DayRecordEntity? = null, sleepScore: Double = 0.0): HealthUiState =
            if (day == null) {
                HealthUiState(sleepScore = sleepScore)
            } else {
                from(day = day, health = null, sleepScore = sleepScore)
            }
    }
}

/**
 * 作息 / 健康卡片。
 *
 * 设备没有 Health Connect 时不要组合本卡片：
 * ```
 * if (HealthConnectRepository.isAvailable(context)) {
 *     HealthCard(state = state, onManualClick = ..., onRefresh = ..., onCompleteGym = ...)
 * }
 * ```
 *
 * @param state 卡片状态（加载中、健康数据、作息分、健身候选）。
 * @param onManualClick 点「修改 / 手动填写」时弹出 [ManualSleepDialog]。
 * @param onRefresh 下拉刷新或点「刷新」时重新读取健康数据（先走权限流程）。
 * @param onCompleteGym 点绿色按钮时完成对应健身项目：建议调用
 *   `HealthConnectRepository.completeGym(repo, item, workout)`，然后重新刷新。
 */
@Composable
fun HealthCard(
    state: HealthUiState,
    onManualClick: () -> Unit,
    onRefresh: () -> Unit,
    onCompleteGym: (PlannedItemEntity, DSWorkout) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CardHeader(state = state, onManualClick = onManualClick, onRefresh = onRefresh)
            if (state.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }
            SleepSection(state = state, onManualClick = onManualClick)
            if (state.health != null) {
                MetricsLine(health = state.health)
                WorkoutsSection(workouts = state.health.workouts)
            }
            state.candidates.firstOrNull()?.let { candidate ->
                GymCandidateButton(candidate = candidate, onCompleteGym = onCompleteGym)
            }
        }
    }
}

// MARK: 头部

@Composable
private fun CardHeader(
    state: HealthUiState,
    onManualClick: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "作息",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        state.sleepSource?.let { source ->
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (source == "manual") "手动" else "健康",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(50))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onRefresh, enabled = !state.loading) {
            Text(if (state.loading) "刷新中…" else "刷新")
        }
        if (state.hasSleep) {
            TextButton(onClick = onManualClick) {
                Text("修改")
            }
        }
    }
}

// MARK: 睡眠

@Composable
private fun SleepSection(state: HealthUiState, onManualClick: () -> Unit) {
    val start = state.sleepStart
    val end = state.sleepEnd
    if (start != null && end != null) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${HealthFormat.time(start)} – ${HealthFormat.time(end)}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                val low = state.sleepScore < 5.0
                Text(
                    text = "作息分 ${HealthFormat.points(state.sleepScore)} / 10",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (low) SleepScoreLowColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (low) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
            Text(
                text = sleepDurationText(state),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            sleepStageText(state)?.let { detail ->
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 当前作息目标（设置 → 作息目标）：目标 23:30 入睡 · 睡 8 小时。
            val goal = DSSleepGoal.current
            Text(
                text = "目标 ${goal.bedtimeText} 入睡 · 睡 ${goalDurationText(goal.durationMinutes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("没有睡眠数据", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = "戴手表睡，或手动填写",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onManualClick) {
                Text("手动填写")
            }
        }
    }
}

/** 目标睡眠时长：「8 小时」/「7 小时 30 分」。 */
private fun goalDurationText(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分"
}

private fun sleepDurationText(state: HealthUiState): String {
    val minutes = state.asleepMinutes ?: run {
        val start = state.sleepStart
        val end = state.sleepEnd
        if (start != null && end != null) {
            maxOf(0, Duration.between(start, end).toMinutes().toInt())
        } else {
            null
        }
    }
    return if (minutes == null) "时长未知" else "睡了 ${HealthFormat.duration(minutes)}"
}

/** 「深睡 82 分 · REM 96 分」，没有分段数据时为 null。 */
private fun sleepStageText(state: HealthUiState): String? {
    val health = state.health ?: return null
    val parts = ArrayList<String>(2)
    health.deepMinutes?.let { parts.add("深睡 $it 分") }
    health.remMinutes?.let { parts.add("REM $it 分") }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

// MARK: 日常指标（一行）

@Composable
private fun MetricsLine(health: DSHealthDay) {
    val metrics = ArrayList<String>(5)
    health.steps?.let { metrics.add("步数 $it") }
    health.activeKcal?.let { metrics.add("千卡 $it") }
    health.exerciseMinutes?.let { metrics.add("锻炼 $it 分") }
    health.restingHeartRate?.let { metrics.add("静息心率 $it") }
    health.hrvMs?.let { metrics.add("HRV $it ms") }
    if (metrics.isEmpty()) return
    Text(
        text = metrics.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// MARK: 体能训练

@Composable
private fun WorkoutsSection(workouts: List<DSWorkout>) {
    if (workouts.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider(modifier = Modifier.padding(bottom = 2.dp))
        Text(
            text = "体能训练",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        workouts.forEach { workout ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(workout.type, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${HealthFormat.time(workout.start)}–${HealthFormat.time(workout.end)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                workout.kcal?.let { kcal ->
                    Text(
                        text = "${kcal.roundToInt()} 千卡",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// MARK: 健身一键完成

@Composable
private fun GymCandidateButton(
    candidate: Pair<PlannedItemEntity, DSWorkout>,
    onCompleteGym: (PlannedItemEntity, DSWorkout) -> Unit,
) {
    val (item, workout) = candidate
    Button(
        onClick = { onCompleteGym(item, workout) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = GymGreen,
            contentColor = Color.White,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = "检测到 ${HealthFormat.time(workout.start)}–${HealthFormat.time(workout.end)} " +
                "${workout.type}，一键完成健身",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}
