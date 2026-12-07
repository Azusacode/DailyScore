// app/src/main/java/com/dailyscore/app/reminders/ReminderScheduler.kt
// 移植 iOS Services/ReminderService.swift：按企划书 §5.3 预约当天的提醒。
// iOS 有三层（AlarmKit 系统闹钟 / 时效性通知 / 普通通知）；Android 对应：
//   · 强提醒 → AlarmManager.setAlarmClock + 全屏 FullScreenAlarmActivity（锁屏也能看到、能响）
//   · 普通提醒 → AlarmManager.setExactAndAllowWhileIdle + AlarmReceiver 发通知
// 只预约「当天」的提醒（对齐 iOS 的 64 条上限思路，Android 用 MAX_REMINDERS=60 兜底）。
package com.dailyscore.app.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dailyscore.app.MainActivity
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.data.endAt
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.place
import com.dailyscore.app.data.startAt
import com.dailyscore.app.data.status
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.PlaceKind
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object ReminderScheduler {
    // ---- 频道 ----
    const val CHANNEL_STRONG = "strong"
    /** 拿到勿扰权限后改用这个频道：系统只在频道创建时接受 setBypassDnd，已有频道之后改不了。 */
    const val CHANNEL_STRONG_DND = "strong_dnd"

    fun strongChannelId(context: Context): String =
        if (canBypassDnd(context.applicationContext)) CHANNEL_STRONG_DND else CHANNEL_STRONG
    const val CHANNEL_NORMAL = "normal"

    // ---- Broadcast action（AlarmReceiver / BootReceiver 共用）----
    const val ACTION_REMINDER = "com.dailyscore.app.reminders.ACTION_REMINDER"
    const val ACTION_NIGHT_WARNING = "com.dailyscore.app.reminders.ACTION_NIGHT_WARNING"
    const val ACTION_DAILY_REPORT = "com.dailyscore.app.reminders.ACTION_DAILY_REPORT"
    const val ACTION_STRONG_FALLBACK = "com.dailyscore.app.reminders.ACTION_STRONG_FALLBACK"
    const val ACTION_RESCHEDULE = "com.dailyscore.app.reminders.ACTION_RESCHEDULE"
    const val ACTION_MORNING_ALARM = "com.dailyscore.app.reminders.ACTION_MORNING_ALARM"
    const val ACTION_SHOW_ALARM = "com.dailyscore.app.reminders.ACTION_SHOW_ALARM"

    // ---- Intent extra ----
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_BODY = "extra_body"
    const val EXTRA_DATE_KEY = "extra_date_key"
    const val EXTRA_KEY = "extra_key"
    const val EXTRA_ITEM_ID = "extra_item_id"
    const val EXTRA_TYPE = "extra_type"
    const val EXTRA_TIME_LABEL = "extra_time_label"
    const val EXTRA_KIND = "extra_kind"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

    /** 全屏闹钟的类别：早间确认 / 项目开始。 */
    const val KIND_MORNING = "morning"
    const val KIND_ITEM = "item"

    // ---- 排程时间常量（与 iOS ReminderService 一致；preStart 按 A4 规格取 15 分钟）----
    const val PRE_START_MINUTES = 15
    const val FOCUS_NAG_MINUTES = 5
    const val GRACE_MINUTES = 30
    const val DEADLINE_EARLY_MINUTES = 10
    const val NIGHT_HOUR = 21
    const val NIGHT_MINUTE = 30
    const val REPORT_HOUR = 23
    const val MORNING_HOUR = 8
    const val MORNING_MINUTE = 0
    const val MAX_REMINDERS = 60

    /** 签到催促的时刻（相对开始时间）：5、10 分钟还在准时窗口内，16 分钟刚过 15 分钟准时线。 */
    val CHECK_IN_OFFSETS = intArrayOf(5, 10, 16)

    private const val PREFS_NAME = "ds_reminders"
    private const val PREF_DATE_PREFIX = "date:"

    private const val MORNING_REQUEST_CODE = 0x0D5A0001
    private const val MORNING_FALLBACK_CODE = 0x0D5A0002
    private val PI_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    private val NO_CREATE_FLAGS = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE

    private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    /** 开始时刻必须走系统闹钟的项目类型（对应 iOS strongAlert）。 */
    private val STRONG_START_KINDS = setOf(
        ItemKind.ClassSession,
        ItemKind.Exam,
        ItemKind.StudySlot,
        ItemKind.Gym,
    )

    /** 某个项目可能用到的 stage 后缀；cancelForItem 需要按这些后缀逐个取消。 */
    private val ITEM_STAGES = listOf("pre", "start", "nag1", "nag2", "nag3", "deadline")

    /** 普通通知用到的 action（cancelKey 会把它们全部尝试取消一遍）。 */
    private val BROADCAST_ACTIONS = listOf(
        ACTION_REMINDER,
        ACTION_NIGHT_WARNING,
        ACTION_DAILY_REPORT,
        ACTION_STRONG_FALLBACK,
    )

    // ------------------------------------------------------------------
    // 纯函数排程策略（与 iOS ReminderService.plan 对应，便于单元测试）
    // ------------------------------------------------------------------

    enum class ReminderType {
        PRE_START,       // 开始前预告（普通通知）
        START,           // 开始时刻（class/exam/studySlot/gym 走强提醒，其余普通通知）
        CHECK_IN_NAG,    // 签到催促（普通通知）
        FOCUS_NAG,       // 学习任务计时催促（普通通知）
        DEADLINE,        // 快到宽限截止（普通通知）
        NIGHT_WARNING,   // 21:30 夜间提醒（普通通知）
        DAILY_REPORT,    // 23:00 日报（普通通知，触发时再算分）
    }

    data class PlannedReminder(
        val key: String,
        val type: ReminderType,
        val fireAt: LocalDateTime,
        val title: String,
        val body: String,
        val strong: Boolean,
        val itemId: String? = null,
    )

    /**
     * 计算一天的提醒列表。与 iOS `ReminderService.plan` 的策略一致：
     * 出勤类项目 pre/start/三次签到催促，学习任务 start/计时催促/deadline，
     * 周固定事项 start/deadline，最后补 21:30 夜间提醒与 23:00 日报。
     * 早间 08:00 强提醒由 [ensureMorningAlarm] 单独负责（每天只有一条，重复调用会覆盖）。
     */
    fun plan(
        day: DayRecordEntity,
        items: List<PlannedItemEntity>,
        now: LocalDateTime = LocalDateTime.now(),
    ): List<PlannedReminder> {
        val date: LocalDate = DSTime.parseDate(day.date)
        val planned = mutableListOf<PlannedReminder>()

        fun add(
            key: String,
            type: ReminderType,
            at: LocalDateTime?,
            copy: DsCopyText,
            strong: Boolean = false,
            itemId: String? = null,
        ) {
            if (at == null || !at.isAfter(now)) return // 已经过去的时间不预约（iOS 同样是 date > now）
            planned += PlannedReminder(key, type, at, copy.title, copy.body, strong, itemId)
        }

        val active = items.filter {
            it.included && it.status != ItemStatus.Done && it.kind != ItemKind.Notice &&
                !it.itemId.startsWith("guide:")
        }

        for (item in active) {
            val start = item.startAt()
            val end = item.endAt()
            val placeLabel = placeName(item.place)
            when (item.kind) {
                ItemKind.ClassSession, ItemKind.Exam, ItemKind.StudySlot, ItemKind.Gym -> {
                    add(
                        "${item.itemId}.pre",
                        ReminderType.PRE_START,
                        start?.minusMinutes(PRE_START_MINUTES.toLong()),
                        DsCopy.preStart(item.title, PRE_START_MINUTES),
                        itemId = item.itemId,
                    )
                    add(
                        "${item.itemId}.start",
                        ReminderType.START,
                        start,
                        DsCopy.start(item.title, placeLabel),
                        strong = item.strongAlert || item.kind in STRONG_START_KINDS,
                        itemId = item.itemId,
                    )
                    // 只有还没签到的项目才排催促；已开始计时/已完成的项目不啰嗦
                    if (item.status == ItemStatus.Pending) {
                        CHECK_IN_OFFSETS.forEachIndexed { index, offset ->
                            add(
                                "${item.itemId}.nag${index + 1}",
                                ReminderType.CHECK_IN_NAG,
                                start?.plusMinutes(offset.toLong()),
                                DsCopy.checkInNag(item.title, index + 1),
                                itemId = item.itemId,
                            )
                        }
                    }
                }

                ItemKind.StudyTask -> {
                    add(
                        "${item.itemId}.start",
                        ReminderType.START,
                        start,
                        DsCopy.start(item.title, placeLabel),
                        itemId = item.itemId,
                    )
                    if (start != null && item.status == ItemStatus.Pending && item.focusStartedAt == null) {
                        add(
                            "${item.itemId}.nag1",
                            ReminderType.FOCUS_NAG,
                            start.plusMinutes(FOCUS_NAG_MINUTES.toLong()),
                            DsCopy.focusNag(item.title, 1),
                            itemId = item.itemId,
                        )
                    }
                    add(
                        "${item.itemId}.deadline",
                        ReminderType.DEADLINE,
                        end?.plusMinutes((GRACE_MINUTES - DEADLINE_EARLY_MINUTES).toLong()),
                        DsCopy.deadline(item.title, DEADLINE_EARLY_MINUTES),
                        itemId = item.itemId,
                    )
                }

                ItemKind.Weekly -> {
                    if (start != null) {
                        add(
                            "${item.itemId}.start",
                            ReminderType.START,
                            start,
                            DsCopy.start(item.title, placeLabel),
                            itemId = item.itemId,
                        )
                        add(
                            "${item.itemId}.deadline",
                            ReminderType.DEADLINE,
                            end?.plusMinutes((GRACE_MINUTES - DEADLINE_EARLY_MINUTES).toLong()),
                            DsCopy.deadline(item.title, DEADLINE_EARLY_MINUTES),
                            itemId = item.itemId,
                        )
                    }
                }

                ItemKind.WordsTask, ItemKind.Notice -> Unit // 随时任务不预约
            }
        }

        // 时间顺序取前 N 条，给固定的两条（夜间提醒 / 日报）留位置
        val result = planned.sortedBy { it.fireAt }
            .take((MAX_REMINDERS - 2).coerceAtLeast(0))
            .toMutableList()

        val pendingTitles = active.map { it.title }
        if (pendingTitles.isNotEmpty()) {
            val at = LocalDateTime.of(date, LocalTime.of(NIGHT_HOUR, NIGHT_MINUTE))
            if (at.isAfter(now)) {
                val copy = DsCopy.nightWarning(pendingTitles)
                result += PlannedReminder("night", ReminderType.NIGHT_WARNING, at, copy.title, copy.body, false)
            }
        }

        val reportAt = LocalDateTime.of(date, LocalTime.of(REPORT_HOUR, 0))
        if (reportAt.isAfter(now)) {
            result += PlannedReminder(
                "report",
                ReminderType.DAILY_REPORT,
                reportAt,
                "今日日报",
                "打开 DailyScore 查看今天的得分。",
                false,
            )
        }

        return result.sortedBy { it.fireAt }
    }

    // ------------------------------------------------------------------
    // 预约 / 取消
    // ------------------------------------------------------------------

    /**
     * 清掉某天旧的提醒再全部重排。早间锁定计划、导入新数据、打卡、改时间后都调用。
     * @param day   当天记录（date 用于日期 key 与 21:30 / 23:00 等固定时刻）
     * @param items 当天项目（调用方一般传 DayRepository.orderedItems(day)）
     */
    fun reschedule(
        context: Context,
        day: DayRecordEntity,
        items: List<PlannedItemEntity>,
        now: LocalDateTime = LocalDateTime.now(),
    ) {
        val app = context.applicationContext
        ensureChannels(app)
        cancelAll(app, day.date) // 先取消旧的，避免重复

        val canNotify = notificationsAllowed(app)
        val canExact = canScheduleExactAlarms(app)
        val scheduledKeys = mutableSetOf<String>()
        val quiet = QuietMode.load(app, now)

        for (reminder in plan(day, items, now)) {
            when {
                // 日报要在 23:00 现场算分，所以交给 Receiver 处理
                reminder.type == ReminderType.DAILY_REPORT -> if (canNotify) {
                    scheduleDailyReport(app, day.date, reminder)
                    scheduledKeys += reminder.key
                }

                // 夜间提醒也在触发时重新读 Room，列表更准
                reminder.type == ReminderType.NIGHT_WARNING -> if (canNotify) {
                    scheduleNightWarning(app, day.date, reminder)
                    scheduledKeys += reminder.key
                }

                // 免打扰时段里的强提醒：不拉全屏闹钟（会亮屏响铃），到点只发静默通知
                reminder.strong && QuietMode.isQuiet(reminder.fireAt, quiet) -> if (canNotify) {
                    scheduleNormal(app, day.date, reminder)
                    scheduledKeys += reminder.key
                }

                // 强提醒：setAlarmClock 直接拉起全屏闹钟界面（不需要通知权限）
                reminder.strong -> {
                    if (canExact) {
                        scheduleStrongAlarm(app, day.date, reminder)
                        scheduledKeys += reminder.key
                    } else if (canNotify) {
                        // 没有精确闹钟权限时退回「普通精确度 + 高优先级通知 + 全屏 Intent」
                        scheduleStrongFallback(app, day.date, reminder)
                        scheduledKeys += reminder.key
                    }
                }

                else -> if (canNotify) {
                    scheduleNormal(app, day.date, reminder)
                    scheduledKeys += reminder.key
                }
            }
        }

        saveScheduledKeys(app, day.date, scheduledKeys)
        ensureMorningAlarm(app) // 每天 08:00 的强提醒
    }

    /** 取消某一天预约出去的所有提醒（日期 key 形如 "2026-12-03"）。 */
    fun cancelAll(context: Context, dateKey: String) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val keys = prefs.getStringSet(PREF_DATE_PREFIX + dateKey, emptySet()).orEmpty().toSet()
        for (key in keys) cancelKey(app, dateKey, key)
        prefs.edit().remove(PREF_DATE_PREFIX + dateKey).apply()
    }

    /** 某个项目完成 / 开始计时后，取消它剩下的提醒（wording 同 iOS cancel(itemId:stage:)）。 */
    fun cancelForItem(context: Context, dateKey: String, itemId: String) {
        val app = context.applicationContext
        for (stage in ITEM_STAGES) cancelKey(app, dateKey, "$itemId.$stage")

        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prefKey = PREF_DATE_PREFIX + dateKey
        val current = prefs.getStringSet(prefKey, emptySet()).orEmpty().toMutableSet()
        val removed = ITEM_STAGES.map { "$itemId.$it" }.toSet()
        if (current.removeAll(removed)) prefs.edit().putStringSet(prefKey, current).apply()
    }

    // ------------------------------------------------------------------
    // 每天 08:00 的早间强提醒
    // ------------------------------------------------------------------

    /**
     * 预约下一次 08:00 的早间确认（强提醒，setAlarmClock 拉全屏界面）。
     * 重复调用只会保留一条：同一个 PendingIntent 会覆盖旧闹钟。
     * 全屏界面 / 23:00 日报 Receiver / 开机 Receiver 都会再调它，形成每天自动续约。
     */
    fun ensureMorningAlarm(context: Context) {
        val app = context.applicationContext
        ensureChannels(app)
        val now = LocalDateTime.now()
        val next = nextMorning(now)
        val copy = DsCopy.morningConfirm()
        val timeLabel = TIME_FORMAT.format(next)
        val atMillis = millis(next)
        val manager = app.getSystemService(AlarmManager::class.java) ?: return

        try {
            if (QuietMode.isQuiet(next, QuietMode.load(app, now))) {
                // 明早 08:00 落在免打扰里：不挂系统闹钟，到点只发一条静默通知（23:00 日报时会再续约下一天）
                cancelActivity(app, manager, MORNING_REQUEST_CODE)
                scheduleMorningFallback(app, manager, atMillis, copy, timeLabel, next)
            } else if (canScheduleExactAlarms(app)) {
                // 先清掉之前可能存在的降级通知，再挂系统闹钟
                cancelBroadcast(app, manager, MORNING_FALLBACK_CODE, ACTION_STRONG_FALLBACK)
                val operation = PendingIntent.getActivity(
                    app,
                    MORNING_REQUEST_CODE,
                    fullScreenAlarmIntent(app, copy.title, copy.body, timeLabel, KIND_MORNING),
                    PI_FLAGS,
                )
                val showIntent = PendingIntent.getActivity(
                    app,
                    MORNING_REQUEST_CODE + 1,
                    mainActivityIntent(app),
                    PI_FLAGS,
                )
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, showIntent), operation)
            } else {
                // 没有精确闹钟权限：降级成「高优先级通知 + 全屏 Intent」
                cancelActivity(app, manager, MORNING_REQUEST_CODE)
                scheduleMorningFallback(app, manager, atMillis, copy, timeLabel, next)
            }
        } catch (security: SecurityException) {
            // 极少数 ROM 会直接抛 SecurityException，退回普通通知
            scheduleMorningFallback(app, manager, atMillis, copy, timeLabel, next)
        }
    }

    private fun scheduleMorningFallback(
        context: Context,
        manager: AlarmManager,
        atMillis: Long,
        copy: DsCopyText,
        timeLabel: String,
        next: LocalDateTime,
    ) {
        val fallback = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_STRONG_FALLBACK
            putExtra(EXTRA_TITLE, copy.title)
            putExtra(EXTRA_BODY, copy.body)
            putExtra(EXTRA_TIME_LABEL, timeLabel)
            putExtra(EXTRA_KIND, KIND_MORNING)
            putExtra(EXTRA_KEY, "morning")
            putExtra(EXTRA_DATE_KEY, next.toLocalDate().toString())
            putExtra(EXTRA_NOTIFICATION_ID, MORNING_FALLBACK_CODE)
        }
        val operation = PendingIntent.getBroadcast(context, MORNING_FALLBACK_CODE, fallback, PI_FLAGS)
        setInexact(manager, atMillis, operation)
    }

    /** 下一次 08:00（今天的还没到就是今天，否则明天）。 */
    fun nextMorning(now: LocalDateTime = LocalDateTime.now()): LocalDateTime {
        val today = LocalDateTime.of(now.toLocalDate(), LocalTime.of(MORNING_HOUR, MORNING_MINUTE))
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    // ------------------------------------------------------------------
    // 权限检查（ReminderSettingsSection 也会用到）
    // ------------------------------------------------------------------

    /** 通知权限：Android 13+ 是运行时权限，之前看通知开关是否被关掉。 */
    fun notificationsAllowed(context: Context): Boolean {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                app,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return NotificationManagerCompat.from(app).areNotificationsEnabled()
    }

    /** 精确闹钟权限（Android 12+ 的特殊权限）。 */
    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = context.applicationContext.getSystemService(AlarmManager::class.java) ?: return false
        return manager.canScheduleExactAlarms()
    }

    /** 勿扰权限：授权后强提醒频道才能 setBypassDnd(true)。 */
    fun canBypassDnd(context: Context): Boolean {
        val manager = context.applicationContext.getSystemService(NotificationManager::class.java)
            ?: return false
        return manager.isNotificationPolicyAccessGranted
    }

    /** 全屏通知权限：Android 14 起非闹钟/通话类应用需要用户手动允许。 */
    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val manager = context.applicationContext.getSystemService(NotificationManager::class.java)
            ?: return false
        return manager.canUseFullScreenIntent()
    }

    // ------------------------------------------------------------------
    // 通知频道
    // ------------------------------------------------------------------

    fun ensureChannels(context: Context) {
        val app = context.applicationContext
        val manager = app.getSystemService(NotificationManager::class.java) ?: return

        val strongId = strongChannelId(app)
        val strong = NotificationChannel(strongId, "强提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "上课、考试、自习、健身的开始，以及每天早上的计划确认"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 400, 800)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            defaultAlarmSoundUri()?.let { uri ->
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                setSound(uri, attributes)
            }
            // 只有拿到勿扰访问权限才设置绕过勿扰；没有权限时系统会忽略
            if (canBypassDnd(app)) setBypassDnd(true)
        }

        val normal = NotificationChannel(CHANNEL_NORMAL, "普通提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "开始前预告、签到催促、截止提醒和晚间的日报"
            enableVibration(true)
        }

        // 免打扰期间发的提醒走这个频道：不响、不震、不弹出，只留在通知栏
        val quiet = NotificationChannel(QuietMode.CHANNEL_QUIET, "免打扰期间", NotificationManager.IMPORTANCE_LOW).apply {
            description = "在 DailyScore 里开了免打扰时，提醒静默送达"
            enableVibration(false)
            setSound(null, null)
        }

        runCatching {
            manager.createNotificationChannel(strong)
            manager.createNotificationChannel(normal)
            manager.createNotificationChannel(quiet)
            // 切到勿扰频道后删掉旧频道，设置里只留一个「强提醒」
            if (strongId == CHANNEL_STRONG_DND) manager.deleteNotificationChannel(CHANNEL_STRONG)
        }
    }

    // ------------------------------------------------------------------
    // 底层：预约
    // ------------------------------------------------------------------

    private fun scheduleNormal(context: Context, dateKey: String, reminder: PlannedReminder) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val code = requestCode(dateKey, reminder.key)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_REMINDER
            putExtra(EXTRA_TITLE, reminder.title)
            putExtra(EXTRA_BODY, reminder.body)
            putExtra(EXTRA_DATE_KEY, dateKey)
            putExtra(EXTRA_KEY, reminder.key)
            putExtra(EXTRA_ITEM_ID, reminder.itemId)
            putExtra(EXTRA_TYPE, reminder.type.name)
            putExtra(EXTRA_NOTIFICATION_ID, code)
        }
        val operation = PendingIntent.getBroadcast(context, code, intent, PI_FLAGS)
        setExact(context, manager, millis(reminder.fireAt), operation)
    }

    private fun scheduleNightWarning(context: Context, dateKey: String, reminder: PlannedReminder) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val code = requestCode(dateKey, reminder.key)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_NIGHT_WARNING
            putExtra(EXTRA_TITLE, reminder.title)
            putExtra(EXTRA_BODY, reminder.body)
            putExtra(EXTRA_DATE_KEY, dateKey)
            putExtra(EXTRA_KEY, reminder.key)
            putExtra(EXTRA_TYPE, reminder.type.name)
            putExtra(EXTRA_NOTIFICATION_ID, code)
        }
        val operation = PendingIntent.getBroadcast(context, code, intent, PI_FLAGS)
        setExact(context, manager, millis(reminder.fireAt), operation)
    }

    private fun scheduleDailyReport(context: Context, dateKey: String, reminder: PlannedReminder) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val code = requestCode(dateKey, reminder.key)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_DAILY_REPORT
            putExtra(EXTRA_TITLE, reminder.title)
            putExtra(EXTRA_BODY, reminder.body)
            putExtra(EXTRA_DATE_KEY, dateKey)
            putExtra(EXTRA_KEY, reminder.key)
            putExtra(EXTRA_TYPE, reminder.type.name)
            putExtra(EXTRA_NOTIFICATION_ID, code)
        }
        val operation = PendingIntent.getBroadcast(context, code, intent, PI_FLAGS)
        setExact(context, manager, millis(reminder.fireAt), operation)
    }

    /** 强提醒：系统闹钟（状态栏出现闹钟图标，锁屏直接拉起 FullScreenAlarmActivity）。 */
    private fun scheduleStrongAlarm(context: Context, dateKey: String, reminder: PlannedReminder) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val code = requestCode(dateKey, reminder.key)
        val content = fullScreenAlarmIntent(
            context,
            reminder.title,
            reminder.body,
            TIME_FORMAT.format(reminder.fireAt),
            KIND_ITEM,
        )
        val operation = PendingIntent.getActivity(context, code, content, PI_FLAGS)
        val showIntent = PendingIntent.getActivity(context, code + 1, mainActivityIntent(context), PI_FLAGS)
        val fireAt = millis(reminder.fireAt)
        try {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(fireAt, showIntent), operation)
        } catch (security: SecurityException) {
            // 理论上前面已经检查过权限；个别 ROM 仍会抛，退回高优先级通知
            scheduleStrongFallback(context, dateKey, reminder)
        }
    }

    /** 没有精确闹钟 / 全屏通知权限时的降级：普通广播 + 高优先级通知 + 全屏 Intent。 */
    private fun scheduleStrongFallback(context: Context, dateKey: String, reminder: PlannedReminder) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val code = requestCode(dateKey, reminder.key)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_STRONG_FALLBACK
            putExtra(EXTRA_TITLE, reminder.title)
            putExtra(EXTRA_BODY, reminder.body)
            putExtra(EXTRA_DATE_KEY, dateKey)
            putExtra(EXTRA_KEY, reminder.key)
            putExtra(EXTRA_ITEM_ID, reminder.itemId)
            putExtra(EXTRA_TYPE, reminder.type.name)
            putExtra(EXTRA_TIME_LABEL, TIME_FORMAT.format(reminder.fireAt))
            putExtra(EXTRA_KIND, KIND_ITEM)
            putExtra(EXTRA_NOTIFICATION_ID, code)
        }
        val operation = PendingIntent.getBroadcast(context, code, intent, PI_FLAGS)
        setInexact(manager, millis(reminder.fireAt), operation)
    }

    // ------------------------------------------------------------------
    // 底层：取消
    // ------------------------------------------------------------------

    /** 取消某个 key 对应的所有可能 PendingIntent（广播 / 全屏 Activity / 状态栏 showIntent）。 */
    private fun cancelKey(context: Context, dateKey: String, key: String) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val code = requestCode(dateKey, key)

        for (action in BROADCAST_ACTIONS) {
            val operation = PendingIntent.getBroadcast(
                context,
                code,
                Intent(context, AlarmReceiver::class.java).setAction(action),
                NO_CREATE_FLAGS,
            )
            operation?.let {
                manager.cancel(it)
                it.cancel()
            }
        }

        cancelActivityWithCode(context, manager, code)
        cancelActivityWithCode(context, manager, code + 2) // 降级通知里的全屏 Intent
        // 状态栏闹钟图标的 showIntent
        val showIntent = PendingIntent.getActivity(
            context,
            code + 1,
            Intent(context, MainActivity::class.java).setAction(ACTION_SHOW_ALARM),
            NO_CREATE_FLAGS,
        )
        showIntent?.let {
            manager.cancel(it)
            it.cancel()
        }
    }

    private fun cancelActivityWithCode(context: Context, manager: AlarmManager, code: Int) {
        val operation = PendingIntent.getActivity(
            context,
            code,
            Intent(context, FullScreenAlarmActivity::class.java).setAction(ACTION_MORNING_ALARM),
            NO_CREATE_FLAGS,
        )
        operation?.let {
            manager.cancel(it)
            it.cancel()
        }
    }

    private fun cancelActivity(context: Context, manager: AlarmManager, code: Int) {
        cancelActivityWithCode(context, manager, code)
    }

    private fun cancelBroadcast(context: Context, manager: AlarmManager, code: Int, action: String) {
        val operation = PendingIntent.getBroadcast(
            context,
            code,
            Intent(context, AlarmReceiver::class.java).setAction(action),
            NO_CREATE_FLAGS,
        )
        operation?.let {
            manager.cancel(it)
            it.cancel()
        }
    }

    // ------------------------------------------------------------------
    // 底层：时间 / 调度 / 偏好
    // ------------------------------------------------------------------

    private fun setExact(context: Context, manager: AlarmManager, atMillis: Long, operation: PendingIntent) {
        try {
            if (canScheduleExactAlarms(context)) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
            }
        } catch (security: SecurityException) {
            runCatching { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation) }
        }
    }

    private fun setInexact(manager: AlarmManager, atMillis: Long, operation: PendingIntent) {
        runCatching { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation) }
    }

    private fun millis(at: LocalDateTime): Long =
        at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** 请求码由「日期 + 提醒 key」哈希得到（iOS 用字符串 identifier，Android 用 int）。 */
    fun requestCode(dateKey: String, key: String): Int = (dateKey + "#" + key).hashCode()

    private fun mainActivityIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_SHOW_ALARM
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    private fun fullScreenAlarmIntent(
        context: Context,
        title: String,
        body: String,
        timeLabel: String,
        kind: String,
    ): Intent = Intent(context, FullScreenAlarmActivity::class.java).apply {
        action = ACTION_MORNING_ALARM
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_BODY, body)
        putExtra(EXTRA_TIME_LABEL, timeLabel)
        putExtra(EXTRA_KIND, kind)
    }

    private fun defaultAlarmSoundUri() =
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    private fun saveScheduledKeys(context: Context, dateKey: String, keys: Set<String>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (keys.isEmpty()) {
            prefs.edit().remove(PREF_DATE_PREFIX + dateKey).apply()
        } else {
            prefs.edit().putStringSet(PREF_DATE_PREFIX + dateKey, keys).apply()
        }
    }

    private fun placeName(place: PlaceKind): String = when (place) {
        PlaceKind.School -> "学校"
        PlaceKind.Home -> "家"
        PlaceKind.Any -> "任意地点"
        PlaceKind.Office -> "办公室"
        PlaceKind.Library -> "图书馆"
        PlaceKind.Cafe -> "咖啡馆"
        PlaceKind.Gym -> "健身房"
        PlaceKind.Outdoor -> "户外"
    }
}
