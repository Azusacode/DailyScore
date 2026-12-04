// app/src/main/java/com/dailyscore/app/widget/NowNextWidget.kt
// 2x2 桌面小组件：现在在做什么（进度条 + 还剩 N 分）+ 下一项，右上角今日得分与等级。
// 对应 iOS 版 DailyScoreWidget/NowNextWidget.swift；数据来自 Room（经 DayRepository），
// 由 WidgetUpdater 写入 Glance state，小组件只读 Glance state，避免每次渲染都访问数据库。
package com.dailyscore.app.widget

import android.content.Context
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.dailyscore.app.MainActivity
import com.dailyscore.app.data.AppDatabase
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.ObjectStreamClass
import java.io.OutputStream
import java.time.LocalDate
import java.time.LocalDateTime

// MARK: - 小组件定义

/**
 * 2x2「现在 / 下一项」小组件（Glance 1.1.1）。
 * 状态存在 [WidgetStateDefinition]（DataStore，按 appWidgetId 分文件），渲染时从 Glance state 读。
 */
class NowNextWidget : GlanceAppWidget() {

    override val stateDefinition: GlanceStateDefinition<*> = WidgetStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // 首次添加小组件（还没有状态文件）时，直接从 Room 补一次数据，
        // 这样不打开 App 也能看到今天计划（对应 iOS 的 snapshot 读取）。
        runCatching { ensureStoredState(context, id) }
        provideContent {
            GlanceTheme(colors = WidgetColors) {
                NowNextBody(currentState<WidgetState>())
            }
        }
    }

    private suspend fun ensureStoredState(context: Context, id: GlanceId) {
        val stored = getAppWidgetState(context, WidgetStateDefinition, id)
        if (stored.updatedAtMillis != 0L) return
        val data = WidgetDataProvider.load(context)
        updateAppWidgetState(context, WidgetStateDefinition, id) { data.state }
        runCatching { WidgetScheduler.reschedule(context, data.date, data.items) }
    }
}

/** 桌面小组件的 AppWidgetProvider（需在 AndroidManifest.xml 注册，见回复中的 manifest 片段）。 */
class NowNextWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowNextWidget()
}

// MARK: - 状态读写（Glance StateDefinition）

/**
 * 小组件状态：每个 appWidgetId 一份 DataStore 文件，序列化 [WidgetState]。
 * 没有手写 JSON，直接 Java 序列化（数据只说本机读写，且只在 App 进程内）。
 */
object WidgetStateDefinition : GlanceStateDefinition<WidgetState> {

    private const val DIRECTORY = "widget_state"

    override fun getLocation(context: Context, fileKey: String): File =
        File(File(context.applicationContext.filesDir, DIRECTORY), fileKey)

    override suspend fun getDataStore(context: Context, fileKey: String): DataStore<WidgetState> =
        DataStoreFactory.create(
            serializer = WidgetStateSerializer,
            corruptionHandler = ReplaceFileCorruptionHandler { WidgetState() },
            produceFile = { getLocation(context, fileKey) },
        )
}

private object WidgetStateSerializer : Serializer<WidgetState> {

    override val defaultValue: WidgetState = WidgetState()

    override suspend fun readFrom(input: InputStream): WidgetState {
        return try {
            val value = WidgetObjectInputStream(input).readObject()
            value as? WidgetState ?: defaultValue
        } catch (t: Throwable) {
            // 文件损坏/类结构变化时交给 ReplaceFileCorruptionHandler 重置，不让小组件崩掉。
            throw CorruptionException("小组件状态无法读取", t)
        }
    }

    override suspend fun writeTo(t: WidgetState, output: OutputStream) {
        val stream = ObjectOutputStream(output)
        stream.writeObject(t)
        stream.flush()
    }
}

/** 固定用 App 的 classLoader 反序列化，避免 Android 上 `latest user-defined loader` 取不到 App 类。 */
private class WidgetObjectInputStream(input: InputStream) : ObjectInputStream(input) {
    override fun resolveClass(desc: ObjectStreamClass): Class<*> {
        return try {
            Class.forName(desc.name, false, WidgetState::class.java.classLoader)
        } catch (_: ClassNotFoundException) {
            super.resolveClass(desc)
        }
    }
}

// MARK: - 数据提供者（Room → WidgetState）

/** 一次从数据库读到的数据：快照 + 排闹钟要用的原始项目列表。 */
internal data class WidgetData(
    val date: LocalDate,
    val state: WidgetState,
    val items: List<PlannedItemEntity>,
)

/**
 * 小组件的唯一数据来源：用 DayRepository 读当天的 DayRecordEntity / PlannedItemEntity 并算分。
 * 与 iOS DayObservers.publishWidget 的逻辑一一对应。
 */
internal object WidgetDataProvider {

    suspend fun load(context: Context, now: LocalDateTime = LocalDateTime.now()): WidgetData {
        val app = context.applicationContext
        val date = now.toLocalDate()
        val repository = DayRepository(app, AppDatabase.get(app))

        val day = repository.fetchDay(date)
            ?: return WidgetData(
                date = date,
                state = WidgetState(updatedAtMillis = System.currentTimeMillis()),
                items = emptyList(),
            )

        val items = repository.orderedItems(day)
        val scored = repository.score(day).score
        val visible = items.filter {
            it.included && ItemKind.of(it.kindRaw) != ItemKind.Notice && !it.itemId.startsWith("guide:")
        }
        val state = WidgetState(
            dayKey = day.date,
            total = scored.total,
            grade = scored.grade,
            locked = day.planLockedAt != null,
            items = visible.map { item ->
                WidgetItem(
                    id = item.itemId,
                    title = item.title,
                    kind = item.kindRaw,
                    track = item.track,
                    startMillis = item.start,
                    endMillis = item.end,
                    done = item.statusRaw == ItemStatus.Done.raw,
                    skipped = item.statusRaw == ItemStatus.Skipped.raw,
                )
            },
            updatedAtMillis = System.currentTimeMillis(),
        )
        return WidgetData(date, state, items)
    }
}

// MARK: - 刷新入口

/**
 * 小组件刷新：
 * - [update]：从 Room 读一次 → 写入所有小组件实例的 Glance state → updateAll 重绘 → 重排闹钟；
 * - [requestUpdate]：不阻塞调用方，返回 Job（BroadcastReceiver 用 goAsync 等它结束）。
 *
 * DayRepository.onChange 里调用 `WidgetUpdater.requestUpdate(context)` 即可（计划生成/锁定/打卡/计时/增删改后）。
 */
object WidgetUpdater {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 用数据库里的最新数据刷新所有「现在 / 下一项」小组件。 */
    suspend fun update(context: Context) {
        val app = context.applicationContext
        val data = runCatching { WidgetDataProvider.load(app) }.getOrNull() ?: return

        val manager = GlanceAppWidgetManager(app)
        val glanceIds = runCatching {
            manager.getGlanceIds(NowNextWidget::class.java)
        }.getOrNull().orEmpty()
        if (glanceIds.isEmpty()) return

        for (glanceId in glanceIds) {
            runCatching {
                updateAppWidgetState(app, WidgetStateDefinition, glanceId) { data.state }
            }
        }
        runCatching { NowNextWidget().updateAll(app) }
        runCatching { WidgetScheduler.reschedule(app, data.date, data.items) }
    }

    /** 异步刷新（进程内协程）；返回的 Job 完成时小组件已经更新完。 */
    fun requestUpdate(context: Context): Job = scope.launch {
        runCatching { update(context.applicationContext) }
    }
}

// MARK: - 配色

/** 与 iOS 版深蓝底 + 黄色强调色一致（Glance 1.1 的 background 只支持纯色，无法做渐变）。 */
private val WidgetColors: androidx.glance.color.ColorProviders =
    androidx.glance.material3.ColorProviders(
        scheme = darkColorScheme(
            primary = Color(0xFFFFD666),
            onPrimary = Color(0xFF141A3A),
            secondary = Color(0xFF66C7FF),
            tertiary = Color(0xFF66E6B3),
            background = Color(0xFF16205C),
            onBackground = Color(0xFFF2F4FF),
            surface = Color(0xFF1B2668),
            onSurface = Color(0xFFF2F4FF),
            error = Color(0xFFFF7366),
        ),
    )

private val TextPrimary: ColorProvider = ColorProvider(Color(0xFFF2F4FF))
private val TextSecondary: ColorProvider = ColorProvider(Color.White.copy(alpha = 0.72f))
private val TextTertiary: ColorProvider = ColorProvider(Color.White.copy(alpha = 0.55f))
private val AccentYellow: ColorProvider = ColorProvider(Color(0xFFFFD666))
private val DividerColor: ColorProvider = ColorProvider(Color.White.copy(alpha = 0.18f))
private val ProgressTrack: ColorProvider = ColorProvider(Color.White.copy(alpha = 0.20f))
private val DoneGreen: ColorProvider = ColorProvider(Color(0xFF66E6B3))
private val BadgeText: ColorProvider = ColorProvider(Color(0xFF16205C))

/** 项目轨道色（与 iOS color(_:) 一致）：jt 红、dk 黄、ip/iw 蓝、my 绿；其余按类型。 */
private fun itemColor(item: WidgetItem): Color = when (item.track) {
    "jt" -> Color(0xFFFF7366)
    "dk" -> Color(0xFFFFC233)
    "ip", "iw" -> Color(0xFF66C7FF)
    "my" -> Color(0xFF66E6B3)
    else -> when (item.kind) {
        "gym" -> Color(0xFFBF8CFF)
        "exam" -> Color(0xFFFF5959)
        else -> Color(0xFFFFD666)
    }
}

/** 等级色（与 iOS gradeColor 一致）。 */
private fun gradeColor(grade: String): Color = when (grade) {
    "S" -> Color(0xFFF5B800)
    "A" -> Color(0xFF4CD97B)
    "B" -> Color(0xFF66C7FF)
    "C" -> Color(0xFFFF9F45)
    else -> Color(0xFFFF7366)
}

// MARK: - 界面

@Composable
private fun NowNextBody(state: WidgetState) {
    val todayKey = LocalDate.now().toString()
    if (!state.hasPlan || state.dayKey != todayKey) {
        EmptyBody()
        return
    }

    val atMillis = System.currentTimeMillis()
    val nowNext = state.nowNext(atMillis)
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .clickable(actionStartActivity<MainActivity>())
            .background(GlanceTheme.colors.background)
            .cornerRadius(16.dp)
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
        horizontalAlignment = Alignment.Start,
    ) {
        HeaderRow(state)
        CurrentSection(nowNext, atMillis)
        Spacer(GlanceModifier.defaultWeight())
        Box(
            modifier = GlanceModifier.fillMaxWidth().height(1.dp).background(DividerColor),
            content = {},
        )
        Spacer(GlanceModifier.height(7.dp))
        NextSection(nowNext)
    }
}

/** 计划还没生成（或快照不是今天）：引导打开 App，对应 iOS 空状态。 */
@Composable
private fun EmptyBody() {
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .clickable(actionStartActivity<MainActivity>())
            .background(GlanceTheme.colors.background)
            .cornerRadius(16.dp)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "DailyScore",
            style = TextStyle(color = AccentYellow, fontSize = 14.sp, fontWeight = FontWeight.Bold),
        )
        Spacer(GlanceModifier.height(6.dp))
        Text(
            text = "打开 App 生成今天的计划",
            style = TextStyle(
                color = TextSecondary,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
            ),
            maxLines = 2,
        )
    }
}

/** 顶部一行：现在 / 未锁定感叹号徽标 / 今日得分 / 等级。 */
@Composable
private fun HeaderRow(state: WidgetState) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "现在",
            style = TextStyle(color = AccentYellow, fontSize = 10.sp, fontWeight = FontWeight.Bold),
        )
        Spacer(GlanceModifier.defaultWeight())
        if (!state.locked) {
            // 计划未锁定：黄色感叹号徽标（对应 iOS exclamationmark.circle.fill）
            Box(
                modifier = GlanceModifier.background(AccentYellow)
                    .cornerRadius(4.dp)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "!",
                    style = TextStyle(color = BadgeText, fontSize = 9.sp, fontWeight = FontWeight.Bold),
                )
            }
            Spacer(GlanceModifier.width(4.dp))
        }
        Text(
            text = "${state.total}分",
            style = TextStyle(color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium),
        )
        Spacer(GlanceModifier.width(4.dp))
        Text(
            text = state.grade,
            style = TextStyle(
                color = ColorProvider(gradeColor(state.grade)),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
    }
}

/** 中间部分：进行中的项目（标题 + 进度条 + 还剩 N 分）；空闲时显示下一项倒计时。 */
@Composable
private fun CurrentSection(nowNext: NowNext, atMillis: Long) {
    val now = nowNext.now
    if (now != null) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (now.done) {
                Text(
                    text = "✓",
                    style = TextStyle(color = DoneGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                )
                Spacer(GlanceModifier.width(4.dp))
            }
            Text(
                text = WidgetState.shortTitle(now.title),
                modifier = GlanceModifier.defaultWeight(),
                style = TextStyle(color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                maxLines = 2,
            )
        }
        LinearProgressIndicator(
            progress = WidgetState.progress(now.startMillis, now.endMillis, atMillis),
            modifier = GlanceModifier.fillMaxWidth().height(6.dp).padding(top = 4.dp),
            color = ColorProvider(itemColor(now)),
            backgroundColor = ProgressTrack,
        )
        Text(
            text = "还剩 ${WidgetState.remainingMinutes(now.endMillis, atMillis)} 分",
            modifier = GlanceModifier.padding(top = 3.dp),
            style = TextStyle(color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium),
        )
    } else if (nowNext.next != null) {
        Text(
            text = "空闲",
            modifier = GlanceModifier.padding(top = 2.dp),
            style = TextStyle(color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
        )
        Text(
            text = "距下一项 ${WidgetState.remainingMinutes(nowNext.next.startMillis, atMillis)} 分",
            modifier = GlanceModifier.padding(top = 2.dp),
            style = TextStyle(color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium),
        )
    } else {
        Text(
            text = if (nowNext.anytimeLeft > 0) {
                "还有 ${nowNext.anytimeLeft} 项随时任务"
            } else {
                "今天都结束了 🎉"
            },
            modifier = GlanceModifier.padding(top = 2.dp),
            style = TextStyle(color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold),
            maxLines = 2,
        )
    }
}

/** 底部：下一项（时间 + 标题）。 */
@Composable
private fun NextSection(nowNext: NowNext) {
    val next = nowNext.next
    if (next == null) {
        Text(
            text = "之后没有安排",
            style = TextStyle(color = TextTertiary, fontSize = 10.sp),
        )
        return
    }
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "下一项",
            style = TextStyle(color = TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold),
        )
        Spacer(GlanceModifier.width(4.dp))
        Text(
            text = WidgetState.formatTime(next.startMillis),
            style = TextStyle(
                color = ColorProvider(itemColor(next)),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
    }
    Text(
        text = WidgetState.shortTitle(next.title),
        modifier = GlanceModifier.padding(top = 1.dp),
        style = TextStyle(color = TextPrimary, fontSize = 11.sp),
        maxLines = 1,
    )
}
