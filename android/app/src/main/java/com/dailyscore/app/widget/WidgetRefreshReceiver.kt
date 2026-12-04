// app/src/main/java/com/dailyscore/app/widget/WidgetRefreshReceiver.kt
// 小组件刷新广播：
// 1) AlarmManager 在每个项目的开始/结束时间、以及次日 00:05 触发（WidgetScheduler 排的显式广播）；
// 2) App 内任何计划变化（DayRepository.onChange）后调用 companion 的 requestRefresh。
package com.dailyscore.app.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Job

/**
 * 收到广播后异步刷新小组件。
 *
 * 用 [goAsync] 把广播生命周期延长到刷新结束，避免 onReceive 返回后进程被回收导致小组件停在旧数据。
 * 该 receiver 不导出（exported=false），只接收本 App 的显式广播。
 */
class WidgetRefreshReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val job = WidgetUpdater.requestUpdate(context.applicationContext)
        job.invokeOnCompletion {
            runCatching { pendingResult.finish() }
        }
    }

    companion object {
        /** AlarmManager 触发的显式广播 action（仅本 App 使用）。 */
        const val ACTION_REFRESH: String = "com.dailyscore.app.widget.action.REFRESH"

        /**
         * App 内计划发生变化时调用（推荐接在 DayRepository.onChange 上）：
         * ```
         * repository.onChange = { WidgetRefreshReceiver.requestRefresh(context) }
         * ```
         * 会刷新小组件，并按最新计划重排 AlarmManager 闹钟。
         */
        fun requestRefresh(context: Context): Job =
            WidgetUpdater.requestUpdate(context.applicationContext)
    }
}
