// app/src/main/java/com/dailyscore/app/MainActivity.kt
// App 入口：组装数据层、定位、提醒、小组件与健康界面。
package com.dailyscore.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.dailyscore.app.data.AppDatabase
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.health.HealthCardSection
import com.dailyscore.app.health.HealthSettingsSection
import com.dailyscore.app.location.LocationService
import com.dailyscore.app.reminders.ReminderScheduler
import com.dailyscore.app.reminders.ReminderSettingsSection
import com.dailyscore.app.ui.DailyScoreApp
import com.dailyscore.app.widget.WidgetScheduler
import com.dailyscore.app.widget.WidgetUpdater
import kotlinx.coroutines.launch
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val repo: DayRepository by lazy {
        DayRepository(
            applicationContext,
            AppDatabase.get(applicationContext),
            LocationService.createChecker(applicationContext),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LocationService.install(applicationContext)
        ReminderScheduler.ensureChannels(applicationContext)

        repo.onChange = { syncSideEffects() }
        syncSideEffects()

        setContent {
            DailyScoreApp(
                repo = repo,
                currentLocation = {
                    LocationService.currentLocation(this)?.let { it.latitude to it.longitude }
                },
                healthCard = { HealthCardSection(repo) },
                reminderSection = { ReminderSettingsSection() },
                healthSection = { HealthSettingsSection() },
            )
        }
    }

    /** 数据变动后：结算、重排提醒、刷新小组件。 */
    private fun syncSideEffects() {
        lifecycleScope.launch {
            runCatching {
                repo.settleIfNeeded(LocalDate.now())
                val day = repo.ensureDay(LocalDate.now())
                val items = repo.orderedItems(day)
                ReminderScheduler.reschedule(this@MainActivity, day, items)
                WidgetScheduler.reschedule(this@MainActivity, LocalDate.now(), items)
                WidgetUpdater.update(this@MainActivity)
            }
        }
    }
}
