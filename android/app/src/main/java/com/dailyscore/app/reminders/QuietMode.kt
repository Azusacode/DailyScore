// app/src/main/java/com/dailyscore/app/reminders/QuietMode.kt
// 应用内免打扰（对应 iOS Services/DSQuietMode.swift）：面试、考试时手动打开，这段时间 DailyScore 不响、不震动。
// - 到点的提醒改发「免打扰」静默频道（不响、不震、不弹出），只留在通知栏
// - 强提醒（全屏闹钟）这段时间不拉起全屏界面、不响铃；早上 08:00 被挡住时也只发静默通知
// - 到时间自动结束（一次最多 24 小时）；也可以长按某一项「这段时间免打扰」提前安排
// 安卓的提醒都是到点时由 AlarmReceiver / FullScreenAlarmActivity 现场发出，所以发的那一刻再看一次免打扰；
// 开关时也重排今天的提醒，让强提醒不去拉起全屏界面（亮屏）。
package com.dailyscore.app.reminders

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.dailyscore.app.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId

data class QuietWindow(
    val id: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val title: String,
) {
    fun contains(time: LocalDateTime): Boolean = !time.isBefore(start) && time.isBefore(end)
    val isItem: Boolean get() = id.startsWith(QuietMode.ITEM_PREFIX)
}

data class QuietPreset(val title: String, val end: LocalDateTime)

object QuietMode {
    const val MANUAL_ID = "manual"
    const val ITEM_PREFIX = "item:"
    const val CHANNEL_QUIET = "quiet"
    /** 手动开启一次最多 24 小时，防止忘了关、之后的提醒全没声音。 */
    val MAX_LENGTH: Duration = Duration.ofHours(24)

    private const val PREFS = "ds_quiet"
    private const val KEY = "windows"

    private val _version = MutableStateFlow(0)
    /** 每次改动 +1，界面用它刷新。 */
    val version: StateFlow<Int> = _version

    // ------------------------------------------------------------------
    // 纯函数（JVM 测试）
    // ------------------------------------------------------------------

    fun isQuiet(at: LocalDateTime, windows: List<QuietWindow>): Boolean = windows.any { it.contains(at) }

    /** 从 now 起连续免打扰到什么时候（几段首尾相接时算到最后一段结束）；现在不在免打扰里返回 null。 */
    fun quietUntil(now: LocalDateTime, windows: List<QuietWindow>): LocalDateTime? {
        if (!isQuiet(now, windows)) return null
        var end = now
        while (true) {
            val next = windows.filter { it.contains(end) }.maxOfOrNull { it.end } ?: break
            if (!next.isAfter(end)) break
            end = next
        }
        return end
    }

    /** 去掉已经结束的，按开始时间排。 */
    fun pruned(windows: List<QuietWindow>, now: LocalDateTime): List<QuietWindow> =
        windows.filter { it.end.isAfter(now) && it.end.isAfter(it.start) }
            .sortedWith(compareBy<QuietWindow> { it.start }.thenBy { it.id })

    /** 现在开始免打扰到 end（替换掉之前手动开的那段）。 */
    fun startingNow(windows: List<QuietWindow>, until: LocalDateTime, now: LocalDateTime): List<QuietWindow> {
        val cap = now.plus(MAX_LENGTH)
        val end = if (until.isAfter(cap)) cap else until
        val list = windows.filter { it.id != MANUAL_ID }.toMutableList()
        if (end.isAfter(now)) list += QuietWindow(MANUAL_ID, now, end, "手动开启")
        return pruned(list, now)
    }

    /** 结束现在的免打扰：正在生效的时段都去掉（包括按项目安排的）；以后的时段保留。 */
    fun stopping(windows: List<QuietWindow>, now: LocalDateTime): List<QuietWindow> =
        pruned(windows.filter { !it.contains(now) }, now)

    /** 某一项的时段（开始到结束）；没有时间、已经结束的返回 null。 */
    fun itemWindow(
        itemId: String,
        title: String,
        start: LocalDateTime?,
        end: LocalDateTime?,
        now: LocalDateTime,
    ): QuietWindow? {
        if (start == null || end == null || !end.isAfter(start) || !end.isAfter(now)) return null
        return QuietWindow(ITEM_PREFIX + itemId, start, end, title)
    }

    /** 有就去掉，没有就加上。 */
    fun toggling(windows: List<QuietWindow>, window: QuietWindow, now: LocalDateTime): List<QuietWindow> =
        if (windows.any { it.id == window.id }) {
            pruned(windows.filter { it.id != window.id }, now)
        } else {
            pruned(windows + window, now)
        }

    /** 快捷选项：1 / 2 / 3 小时、到今天结束（离午夜不到 3 小时就不重复给）。 */
    fun presets(now: LocalDateTime): List<QuietPreset> {
        val list = (1..3).map { QuietPreset("$it 小时", now.plusHours(it.toLong())) }.toMutableList()
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay()
        if (Duration.between(now, midnight) > Duration.ofHours(3)) list += QuietPreset("到今天结束", midnight)
        return list
    }

    /** 自己选的「几点结束」：比现在早（或相等）就是明天的这个时间。 */
    fun endAt(hour: Int, minute: Int, now: LocalDateTime): LocalDateTime {
        val today = now.toLocalDate().atTime(hour, minute)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    /** 每段一行：id \t 开始秒 \t 结束秒 \t 标题（不用 org.json，JVM 测试也能跑）。 */
    fun encode(windows: List<QuietWindow>, zone: ZoneId = ZoneId.systemDefault()): String =
        windows.joinToString("\n") { w ->
            listOf(
                w.id.clean(),
                w.start.atZone(zone).toEpochSecond().toString(),
                w.end.atZone(zone).toEpochSecond().toString(),
                w.title.clean(),
            ).joinToString("\t")
        }

    fun decode(raw: String?, zone: ZoneId = ZoneId.systemDefault()): List<QuietWindow> =
        raw.orEmpty().lines().mapNotNull { line ->
            val parts = line.split("\t", limit = 4)
            if (parts.size < 4) return@mapNotNull null
            val start = parts[1].toLongOrNull() ?: return@mapNotNull null
            val end = parts[2].toLongOrNull() ?: return@mapNotNull null
            QuietWindow(
                id = parts[0],
                start = LocalDateTime.ofEpochSecond(start, 0, zone.rules.getOffset(java.time.Instant.ofEpochSecond(start))),
                end = LocalDateTime.ofEpochSecond(end, 0, zone.rules.getOffset(java.time.Instant.ofEpochSecond(end))),
                title = parts[3],
            )
        }

    private fun String.clean() = replace('\t', ' ').replace('\n', ' ')

    // ------------------------------------------------------------------
    // 存取
    // ------------------------------------------------------------------

    fun load(context: Context, now: LocalDateTime = LocalDateTime.now()): List<QuietWindow> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return pruned(decode(prefs.getString(KEY, null)), now)
    }

    fun save(context: Context, windows: List<QuietWindow>) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, encode(windows)).apply()
        _version.value += 1
    }

    fun isQuietNow(context: Context): Boolean {
        val now = LocalDateTime.now()
        return isQuiet(now, load(context, now))
    }

    // ------------------------------------------------------------------
    // 生效
    // ------------------------------------------------------------------

    /** 免打扰中到点的强提醒：发一条静默通知代替全屏闹钟。 */
    fun postSilent(context: Context, title: String, body: String) {
        val app = context.applicationContext
        if (!ReminderScheduler.notificationsAllowed(app)) return
        ReminderScheduler.ensureChannels(app)
        val open = PendingIntent.getActivity(
            app,
            0x0D5A0100,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            val notification = NotificationCompat.Builder(app, CHANNEL_QUIET)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            NotificationManagerCompat.from(app).notify((title + body).hashCode(), notification)
        }
    }

    /** 改时段 → 保存 → 重排今天的提醒和早上的闹钟（在 AlarmReceiver 里读 Room 重排）。 */
    fun update(context: Context, change: (List<QuietWindow>) -> List<QuietWindow>) {
        val now = LocalDateTime.now()
        save(context, change(load(context, now)))
        val app = context.applicationContext
        app.sendBroadcast(
            Intent(app, AlarmReceiver::class.java).setAction(ReminderScheduler.ACTION_RESCHEDULE),
        )
    }
}
