// app/src/main/java/com/dailyscore/app/widget/WidgetScheduler.kt
// 用 AlarmManager 在每个计划项的开始/结束时间、以及次日 00:05 触发小组件刷新。
// 对应 iOS 版 WidgetSnapshot.refreshDates(after:) 的时间线刷新时刻。
package com.dailyscore.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.PlannedItemEntity
import java.time.LocalDate

/**
 * 小组件闹钟。原则是「便宜」：
 * - 只排未来的时刻（过去的直接丢弃）；
 * - 同一时刻去重（上一项结束 = 下一项开始只排一个）；
 * - 固定 requestCode 槽位，重排时先 cancelAll 再覆盖，不会越积越多；
 * - 数量上限 [MAX_ALARMS]（正常一天 10～20 项，远小于上限）。
 */
object WidgetScheduler {

    /** 一天最多排的闹钟数（每项 2 个 + 次日 00:05，正常用不到上限）。 */
    private const val MAX_ALARMS = 24

    /** PendingIntent requestCode 起始槽位；重排时固定槽位覆盖。 */
    private const val REQUEST_CODE_BASE = 0x5757

    /**
     * 重排当天的闹钟：每个项目的 start/end（只保留未来时刻）+ 次日 00:05（用于翻日）。
     * 通常接在 DayRepository.onChange 之后；[WidgetUpdater.update] 里也会自动调用。
     */
    fun reschedule(context: Context, day: LocalDate, items: List<PlannedItemEntity>) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        cancelAll(app)

        val now = System.currentTimeMillis()
        val times = LinkedHashSet<Long>()
        for (item in items) {
            item.start?.takeIf { it > now }?.let { times.add(it) }
            item.end?.takeIf { it > now }?.let { times.add(it) }
        }
        // 次日 00:05：把小组件翻到「新的一天」，提示打开 App 生成计划。
        val nextMidnight = DSTime.toMillis(day.atStartOfDay().plusDays(1).plusMinutes(5))
        if (nextMidnight != null && nextMidnight > now) {
            times.add(nextMidnight)
        }

        val schedule = times.sorted().take(MAX_ALARMS)
        for ((slot, atMillis) in schedule.withIndex()) {
            setAlarm(alarmManager, app, atMillis, REQUEST_CODE_BASE + slot)
        }
    }

    /** 取消所有小组件闹钟（例如用户移除小组件、或关闭相关设置时）。 */
    fun cancelAll(context: Context) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        for (slot in 0 until MAX_ALARMS) {
            val operation = existingPendingIntent(app, REQUEST_CODE_BASE + slot) ?: continue
            runCatching { alarmManager.cancel(operation) }
            operation.cancel()
        }
    }

    private fun setAlarm(
        alarmManager: AlarmManager,
        context: Context,
        atMillis: Long,
        requestCode: Int,
    ) {
        val operation = pendingIntent(context, requestCode)
        try {
            // Android 12+ 精确闹钟需要用户在系统设置里允许；没有权限时退回不精确闹钟，
            // 保证刷新仍会发生（最多延迟几分钟），而不是抛 SecurityException。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
            }
        } catch (_: SecurityException) {
            runCatching {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
            }
        }
    }

    private fun pendingIntent(context: Context, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            refreshIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun existingPendingIntent(context: Context, requestCode: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            refreshIntent(context),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun refreshIntent(context: Context): Intent =
        Intent(context, WidgetRefreshReceiver::class.java).apply {
            action = WidgetRefreshReceiver.ACTION_REFRESH
        }
}
