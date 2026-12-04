// app/src/main/java/com/dailyscore/app/reminders/BootReceiver.kt
// 开机 / 覆盖安装 / 改时间或时区后，从 Room 重排今天的提醒。
// AlarmManager 里的闹钟在重启后会清空，所以必须在这里重新预约一遍。
package com.dailyscore.app.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.dailyscore.app.data.AppDatabase
import com.dailyscore.app.data.DayRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ACTIONS) return

        val app = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                // 频道与每天 08:00 的早间闹钟先恢复，不依赖 Room 里有没有今天的记录
                ReminderScheduler.ensureChannels(app)
                ReminderScheduler.ensureMorningAlarm(app)

                val repository = DayRepository(app, AppDatabase.get(app))
                val today = LocalDate.now()
                // 今天还没有记录就生成一份（与 DayRepository.ensureDay 一致），这样重排才有东西可排
                val day = repository.fetchDay(today) ?: repository.ensureDay(today)
                ReminderScheduler.reschedule(app, day, repository.orderedItems(day))
            } catch (t: Throwable) {
                Log.w(TAG, "开机后恢复提醒失败", t)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "BootReceiver"

        /** AndroidManifest 里 BootReceiver 的 intent-filter 需要与这里一致。 */
        private val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
