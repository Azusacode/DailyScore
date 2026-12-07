// app/src/main/java/com/dailyscore/app/reminders/AlarmReceiver.kt
// 普通提醒的 BroadcastReceiver：AlarmManager 到点后在这里发通知。
// 另外负责三件「需要读 Room 才能算准」的事：
//   1. 21:30 夜间提醒 —— 触发时重新读当天未完成的项目，避免列表过期；
//   2. 23:00 日报 —— 触发时现场算分与连胜；
//   3. 降级强提醒（没有精确闹钟权限时）—— 发「高优先级通知 + 全屏 Intent」。
// 也接受 ACTION_RESCHEDULE，用于开机 / 时间变化后按 Room 重排今天的提醒。
package com.dailyscore.app.reminders

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.dailyscore.app.MainActivity
import com.dailyscore.app.data.AppDatabase
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.status
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            ReminderScheduler.ACTION_REMINDER -> onNormalReminder(app, intent)
            ReminderScheduler.ACTION_NIGHT_WARNING -> onNightWarning(app, intent)
            ReminderScheduler.ACTION_DAILY_REPORT -> onDailyReport(app, intent)
            ReminderScheduler.ACTION_STRONG_FALLBACK -> onStrongFallback(app, intent)
            ReminderScheduler.ACTION_RESCHEDULE -> rescheduleFromDatabase(app)
            else -> Unit
        }
    }

    // ------------------------------------------------------------------
    // 普通提醒
    // ------------------------------------------------------------------

    private fun onNormalReminder(context: Context, intent: Intent) {
        val type = intent.getStringExtra(ReminderScheduler.EXTRA_TYPE)
        val needsLiveCheck = type == ReminderScheduler.ReminderType.CHECK_IN_NAG.name ||
            type == ReminderScheduler.ReminderType.FOCUS_NAG.name
        if (!needsLiveCheck) {
            postReminder(context, intent, strong = false)
            return
        }

        // 签到 / 计时催促：到点时再看一眼项目状态，已完成或已开始计时的就不再打扰
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                val item = loadItem(
                    context,
                    intent.getStringExtra(ReminderScheduler.EXTRA_DATE_KEY),
                    intent.getStringExtra(ReminderScheduler.EXTRA_ITEM_ID),
                )
                val stillPending = item != null && item.status == ItemStatus.Pending
                val shouldPost = if (type == ReminderScheduler.ReminderType.FOCUS_NAG.name) {
                    stillPending && item?.focusStartedAt == null
                } else {
                    stillPending
                }
                if (shouldPost) postReminder(context, intent, strong = false)
            } catch (t: Throwable) {
                Log.w(TAG, "催促提醒的现场检查失败，按原计划发通知", t)
                postReminder(context, intent, strong = false)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun onStrongFallback(context: Context, intent: Intent) {
        postReminder(context, intent, strong = true)
    }

    // ------------------------------------------------------------------
    // 21:30 夜间提醒（触发时重新列出未完成项）
    // ------------------------------------------------------------------

    private fun onNightWarning(context: Context, intent: Intent) {
        val dateKey = intent.getStringExtra(ReminderScheduler.EXTRA_DATE_KEY)
        val fallbackTitle = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "今天还差一点"
        val fallbackBody = intent.getStringExtra(ReminderScheduler.EXTRA_BODY).orEmpty()
        val notificationId = intent.getIntExtra(
            ReminderScheduler.EXTRA_NOTIFICATION_ID,
            ReminderScheduler.requestCode(dateKey.orEmpty(), "night"),
        )
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            var title = fallbackTitle
            var body = fallbackBody
            var shouldPost = true
            try {
                if (dateKey != null) {
                    val repository = repository(context)
                    val day = repository.fetchDay(LocalDate.parse(dateKey))
                    if (day != null) {
                        val pendingItems = repository.orderedItems(day).filter {
                            it.included && it.status != ItemStatus.Done && it.kind != ItemKind.Notice
                        }
                        if (pendingItems.isEmpty()) {
                            shouldPost = false // 都做完了就不打扰
                        } else {
                            val copy = DsCopy.nightWarning(pendingItems.map { it.title })
                            title = copy.title
                            body = copy.body
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "夜间提醒读取 Room 失败，使用预约时的文案", t)
            } finally {
                if (shouldPost && ReminderScheduler.notificationsAllowed(context)) {
                    postNotification(context, notificationId, title, body, ReminderScheduler.CHANNEL_NORMAL)
                }
                pendingResult.finish()
            }
        }
    }

    // ------------------------------------------------------------------
    // 23:00 日报（触发时算分 + 连胜，然后续约第二天 08:00）
    // ------------------------------------------------------------------

    private fun onDailyReport(context: Context, intent: Intent) {
        val dateKey = intent.getStringExtra(ReminderScheduler.EXTRA_DATE_KEY)
            ?: DSTime.dateKey(LocalDate.now())
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            var title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "今日日报"
            var body = intent.getStringExtra(ReminderScheduler.EXTRA_BODY) ?: "打开 DailyScore 查看今天的得分。"
            try {
                val repository = repository(context)
                val day = repository.fetchDay(LocalDate.parse(dateKey))
                if (day != null) {
                    val score = repository.score(day).score
                    val streak = currentStreak(repository, day, score.total)
                    val copy = DsCopy.dailyReport(score.total, score.grade, streak)
                    title = copy.title
                    body = copy.body
                }
            } catch (t: Throwable) {
                Log.w(TAG, "日报算分失败，使用默认文案", t)
            } finally {
                if (ReminderScheduler.notificationsAllowed(context)) {
                    postNotification(context, REPORT_NOTIFICATION_ID, title, body, ReminderScheduler.CHANNEL_NORMAL)
                }
                // 每天续约一次早间闹钟，即使 App 一直没被打开也不会断
                ReminderScheduler.ensureMorningAlarm(context)
                pendingResult.finish()
            }
        }
    }

    /** 连续 ≥80 分的天数（与 iOS StatsView 的连胜口径一致）；昨天之前用已结算的 finalScore。 */
    private suspend fun currentStreak(
        repository: DayRepository,
        day: DayRecordEntity,
        todayTotal: Int,
    ): Int {
        if (todayTotal < STREAK_MIN_SCORE) return 0
        val byDate = repository.allDays().associateBy { it.date }
        var cursor = DSTime.parseDate(day.date).minusDays(1)
        var streak = 1
        while (true) {
            val record = byDate[DSTime.dateKey(cursor)] ?: break
            val total = record.finalScore ?: break
            if (total < STREAK_MIN_SCORE) break
            streak += 1
            cursor = cursor.minusDays(1)
        }
        return streak
    }

    // ------------------------------------------------------------------
    // 按 Room 重排（开机 Receiver / 时间变化后调用）
    // ------------------------------------------------------------------

    private fun rescheduleFromDatabase(context: Context) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                val repository = repository(context)
                val today = LocalDate.now()
                val day = repository.fetchDay(today) ?: repository.ensureDay(today)
                ReminderScheduler.reschedule(context, day, repository.orderedItems(day))
            } catch (t: Throwable) {
                Log.w(TAG, "重排今天的提醒失败", t)
                ReminderScheduler.ensureMorningAlarm(context)
            } finally {
                pendingResult.finish()
            }
        }
    }

    // ------------------------------------------------------------------
    // 通知与数据读取
    // ------------------------------------------------------------------

    private fun repository(context: Context): DayRepository =
        DayRepository(context.applicationContext, AppDatabase.get(context.applicationContext))

    private suspend fun loadItem(context: Context, dateKey: String?, itemId: String?): PlannedItemEntity? {
        if (dateKey == null || itemId == null) return null
        val repository = repository(context)
        val day = repository.fetchDay(LocalDate.parse(dateKey)) ?: return null
        return repository.orderedItems(day).firstOrNull { it.itemId == itemId }
    }

    private fun postReminder(context: Context, intent: Intent, strong: Boolean) {
        val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: return
        val body = intent.getStringExtra(ReminderScheduler.EXTRA_BODY).orEmpty()
        val notificationId = intent.getIntExtra(
            ReminderScheduler.EXTRA_NOTIFICATION_ID,
            ReminderScheduler.requestCode(
                intent.getStringExtra(ReminderScheduler.EXTRA_DATE_KEY).orEmpty(),
                intent.getStringExtra(ReminderScheduler.EXTRA_KEY).orEmpty(),
            ),
        )
        val channel = if (strong) ReminderScheduler.strongChannelId(context) else ReminderScheduler.CHANNEL_NORMAL
        postNotification(context, notificationId, title, body, channel, fullScreen = strong, intent = intent)
    }

    private fun postNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        channel: String,
        fullScreen: Boolean = false,
        intent: Intent? = null,
    ) {
        if (!ReminderScheduler.notificationsAllowed(context)) return
        ReminderScheduler.ensureChannels(context)
        // 免打扰中：改走静默频道，不全屏、不响不震
        val quiet = QuietMode.isQuietNow(context)
        val channel = if (quiet) QuietMode.CHANNEL_QUIET else channel
        val fullScreen = fullScreen && !quiet

        runCatching {
            val builder = NotificationCompat.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(
                    when (channel) {
                        QuietMode.CHANNEL_QUIET -> NotificationCompat.PRIORITY_LOW
                        ReminderScheduler.CHANNEL_NORMAL -> NotificationCompat.PRIORITY_DEFAULT
                        else -> NotificationCompat.PRIORITY_HIGH
                    },
                )
                .setSilent(quiet)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(mainActivityPendingIntent(context))

            if (fullScreen) {
                // 降级强提醒：高优先级 + 全屏 Intent。Android 14+ 需要用户允许全屏通知
                if (ReminderScheduler.canUseFullScreenIntent(context)) {
                    val timeLabel = intent?.getStringExtra(ReminderScheduler.EXTRA_TIME_LABEL)
                        ?: LocalTime.now().format(TIME_FORMAT)
                    val kind = intent?.getStringExtra(ReminderScheduler.EXTRA_KIND) ?: ReminderScheduler.KIND_ITEM
                    builder.setFullScreenIntent(
                        fullScreenPendingIntent(context, notificationId, title, body, timeLabel, kind),
                        true,
                    )
                }
            }

            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }.onFailure { Log.w(TAG, "发通知失败", it) }
    }

    private fun mainActivityPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            CONTENT_INTENT_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun fullScreenPendingIntent(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        timeLabel: String,
        kind: String,
    ): PendingIntent {
        val intent = Intent(context, FullScreenAlarmActivity::class.java).apply {
            action = ReminderScheduler.ACTION_MORNING_ALARM
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReminderScheduler.EXTRA_TITLE, title)
            putExtra(ReminderScheduler.EXTRA_BODY, body)
            putExtra(ReminderScheduler.EXTRA_TIME_LABEL, timeLabel)
            putExtra(ReminderScheduler.EXTRA_KIND, kind)
        }
        return PendingIntent.getActivity(
            context,
            notificationId + FULLSCREEN_INTENT_OFFSET,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val TAG = "AlarmReceiver"
        private const val REPORT_NOTIFICATION_ID = 0x0D5A0100
        private const val CONTENT_INTENT_REQUEST_CODE = 0x0D5A0101
        private const val FULLSCREEN_INTENT_OFFSET = 2 // 与 ReminderScheduler.cancelKey 的 code+2 对应
        private const val STREAK_MIN_SCORE = 80
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
