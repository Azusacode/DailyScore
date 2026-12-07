// app/src/main/java/com/dailyscore/app/reminders/FullScreenAlarmActivity.kt
// 强提醒的全屏界面：锁屏上直接显示任务标题、时间，并响铃 + 震动。
// 「知道了」停掉声音并结束；「打开」进入 MainActivity 后再结束。
// 没有 raw 资源：直接播放系统默认闹钟铃声（MediaPlayer 循环，失败时退回 Ringtone / ToneGenerator）。
package com.dailyscore.app.reminders

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dailyscore.app.MainActivity
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class FullScreenAlarmActivity : ComponentActivity() {

    private val handler = Handler(Looper.getMainLooper())

    private var mediaPlayer: MediaPlayer? = null
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var toneGenerator: ToneGenerator? = null
    private var beepRunnable: Runnable? = null
    private var autoStopRunnable: Runnable? = null

    // 供 Compose 读取；onNewIntent 时（多个闹钟叠加）也会更新
    private var alarmTitle by mutableStateOf("强提醒")
    private var alarmBody by mutableStateOf("")
    private var timeLabel by mutableStateOf("")
    private var alarmKind by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (QuietMode.isQuietNow(this)) {
            // 免打扰中：不亮屏、不响铃，只留一条静默通知（早间闹钟照样续约下一天）
            applyIntent(intent)
            QuietMode.postSilent(this, alarmTitle, alarmBody)
            if (alarmKind == ReminderScheduler.KIND_MORNING) ReminderScheduler.ensureMorningAlarm(this)
            finish()
            return
        }
        applyWindowBackground()
        showOverLockScreen()
        setVolumeControlStream(AudioManager.STREAM_ALARM)
        applyIntent(intent)

        startAlarmSound()
        startVibration()

        // 早间确认闹钟负责「续约」第二天的 08:00，保证每天都有
        if (alarmKind == ReminderScheduler.KIND_MORNING) {
            ReminderScheduler.ensureMorningAlarm(this)
        }

        setContent {
            MaterialTheme(
                colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
            ) {
                AlarmScreen(
                    title = alarmTitle,
                    body = alarmBody,
                    time = timeLabel,
                    badge = if (alarmKind == ReminderScheduler.KIND_MORNING) "早间确认" else "强提醒",
                    onDismiss = { stopAndFinish() },
                    onOpen = { openMainActivity() },
                )
            }
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    stopAndFinish()
                }
            },
        )

        // 兜底：无人操作时 5 分钟后自动停止，避免一直响
        autoStopRunnable = Runnable { stopAndFinish() }.also {
            handler.postDelayed(it, AUTO_STOP_MILLIS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
        if (mediaPlayer == null && ringtone == null && beepRunnable == null) startAlarmSound()
        startVibration()
    }

    override fun onDestroy() {
        stopAlarmSound()
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // 锁屏展示 / 屏幕常亮
    // ------------------------------------------------------------------

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun applyWindowBackground() {
        val nightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val color = if (nightMode == Configuration.UI_MODE_NIGHT_YES) {
            0xFF141318.toInt()
        } else {
            0xFFFDFBFF.toInt()
        }
        window.setBackgroundDrawable(ColorDrawable(color))
    }

    private fun applyIntent(intent: Intent?) {
        alarmTitle = intent?.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "强提醒"
        alarmBody = intent?.getStringExtra(ReminderScheduler.EXTRA_BODY).orEmpty()
        alarmKind = intent?.getStringExtra(ReminderScheduler.EXTRA_KIND).orEmpty()
        timeLabel = intent?.getStringExtra(ReminderScheduler.EXTRA_TIME_LABEL)
            ?: LocalTime.now().format(TIME_FORMAT)
    }

    // ------------------------------------------------------------------
    // 响铃 / 震动
    // ------------------------------------------------------------------

    private fun startAlarmSound() {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        if (uri != null) {
            val played = runCatching {
                val player = MediaPlayer()
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                player.setDataSource(applicationContext, uri)
                player.isLooping = true
                player.prepare()
                player.start()
                mediaPlayer = player
            }.isSuccess

            if (!played) {
                runCatching {
                    val player = RingtoneManager.getRingtone(applicationContext, uri)
                    if (player != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) player.isLooping = true
                        player.play()
                        ringtone = player
                    }
                }
            }
        }
        if (mediaPlayer == null && ringtone == null) startBeepLoop()
    }

    /** 连默认闹铃都没有的极简机型：用 ToneGenerator 循环滴滴声，至少别静默。 */
    private fun startBeepLoop() {
        val generator = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull() ?: return
        toneGenerator = generator
        val tick = object : Runnable {
            override fun run() {
                runCatching { generator.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 3000) }
                handler.postDelayed(this, 3500)
            }
        }
        beepRunnable = tick
        handler.post(tick)
    }

    private fun startVibration() {
        val manager = getSystemService(Vibrator::class.java) ?: return
        if (!manager.hasVibrator()) return
        vibrator = manager
        runCatching {
            manager.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400, 800), 0))
        }
    }

    private fun stopAlarmSound() {
        autoStopRunnable?.let { handler.removeCallbacks(it) }
        autoStopRunnable = null
        beepRunnable?.let { handler.removeCallbacks(it) }
        beepRunnable = null
        toneGenerator?.let { generator ->
            runCatching { generator.stopTone() }
            runCatching { generator.release() }
        }
        toneGenerator = null
        mediaPlayer?.let { player ->
            runCatching { if (player.isPlaying) player.stop() }
            runCatching { player.release() }
        }
        mediaPlayer = null
        ringtone?.let { player ->
            runCatching { if (player.isPlaying) player.stop() }
        }
        ringtone = null
        vibrator?.let { runCatching { it.cancel() } }
        vibrator = null
    }

    // ------------------------------------------------------------------
    // 按钮
    // ------------------------------------------------------------------

    private fun stopAndFinish() {
        stopAlarmSound()
        finish()
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        runCatching { startActivity(intent) }
        stopAndFinish()
    }

    companion object {
        private const val AUTO_STOP_MILLIS = 5 * 60 * 1000L
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}

@Composable
private fun AlarmScreen(
    title: String,
    body: String,
    time: String,
    badge: String,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .safeDrawingPadding()
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = time,
                style = MaterialTheme.typography.displayLarge,
                fontWeight = FontWeight.Bold,
                color = colors.primary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = badge,
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                textAlign = TextAlign.Center,
            )
            if (body.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(44.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("知道了", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onOpen,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("打开", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
