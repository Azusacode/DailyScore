// app/src/main/java/com/dailyscore/app/reminders/ReminderSettings.kt
// 设置页里的「强提醒权限」区块：逐项显示权限状态与「去开启」跳转。
// 纯 Compose Material3 + 系统 Intent，不依赖任何图标/字符串资源；颜色全部取自 MaterialTheme，深色模式自适应。
package com.dailyscore.app.reminders

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** 权限快照；每 1 秒刷新一次，从系统设置页返回时状态会自动更新。 */
private data class ReminderPermissionState(
    val notifications: Boolean,
    val exactAlarms: Boolean,
    val fullScreen: Boolean,
    val dndAccess: Boolean,
) {
    companion object {
        fun of(context: Context): ReminderPermissionState = ReminderPermissionState(
            notifications = ReminderScheduler.notificationsAllowed(context),
            exactAlarms = ReminderScheduler.canScheduleExactAlarms(context),
            fullScreen = ReminderScheduler.canUseFullScreenIntent(context),
            dndAccess = ReminderScheduler.canBypassDnd(context),
        )
    }
}

private data class PermissionRowSpec(
    val title: String,
    val description: String,
    val granted: Boolean,
    val action: () -> Unit,
)

/**
 * 设置页嵌一块即可：
 * ```
 * ReminderSettingsSection(Modifier.padding(16.dp))
 * ```
 */
@Composable
fun ReminderSettingsSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(ReminderPermissionState.of(context)) }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        state = ReminderPermissionState.of(context)
        if (!granted) openNotificationSettings(context) // 被拒绝时引导去系统设置
    }

    LaunchedEffect(context) {
        while (true) {
            state = ReminderPermissionState.of(context)
            delay(1000)
        }
    }

    val rows = listOf(
        PermissionRowSpec(
            title = "通知",
            description = "强提醒、签到催促和晚间日报都靠它送达。",
            granted = state.notifications,
            action = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings(context)
                }
            },
        ),
        PermissionRowSpec(
            title = "精确闹钟",
            description = "保证提醒准点触发；每天 08:00 的早间闹钟尤其需要。",
            granted = state.exactAlarms,
            action = { openExactAlarmSettings(context) },
        ),
        PermissionRowSpec(
            title = "全屏通知",
            description = "锁屏时直接显示强提醒界面；Android 14 起需手动允许。",
            granted = state.fullScreen,
            action = { openFullScreenIntentSettings(context) },
        ),
        PermissionRowSpec(
            title = "勿扰权限",
            description = "允许强提醒在勿扰模式下仍然响铃（需手动授权）。",
            granted = state.dndAccess,
            action = { openDndAccessSettings(context) },
        ),
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "强提醒权限",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "关掉其中任何一项，提醒都可能被系统折叠、延迟或没有声音。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column {
                rows.forEachIndexed { index, row ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                    PermissionRow(row)
                }
            }
        }
        AutoStartCard(onOpenAppSettings = { openAppSettings(context) })
    }
}

@Composable
private fun PermissionRow(spec: PermissionRowSpec) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = spec.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = spec.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        StatusPill(spec.granted)
        if (!spec.granted) {
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = spec.action) {
                Text("去开启")
            }
        }
    }
}

@Composable
private fun StatusPill(granted: Boolean) {
    val container = if (granted) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val content = if (granted) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(50)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).background(content, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (granted) "已开启" else "未开启",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun AutoStartCard(onOpenAppSettings: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                text = "自启动 / 省电说明",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "小米/红米：设置 → 应用设置 → 授权管理 → 自启动。\n" +
                    "华为/荣耀：设置 → 应用启动管理，允许自启动与后台活动。\n" +
                    "OPPO/vivo/一加：允许后台运行，关闭省电限制。\n" +
                    "否则重启手机或清理后台后，强提醒可能不会响。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onOpenAppSettings, contentPadding = PaddingValues(0.dp)) {
                Text("去应用设置")
            }
        }
    }
}

// ----------------------------------------------------------------------
// 系统设置页跳转
// ----------------------------------------------------------------------

private fun launchSettings(context: Context, intent: Intent) {
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK
    runCatching { context.startActivity(Intent(intent).addFlags(flags)) }
        .onFailure {
            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(flags)) }
        }
}

private fun packageUri(context: Context): Uri = Uri.parse("package:${context.packageName}")

private fun openNotificationSettings(context: Context) {
    launchSettings(
        context,
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
    )
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        launchSettings(
            context,
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri(context)),
        )
    }
}

private fun openFullScreenIntentSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        launchSettings(
            context,
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri(context)),
        )
    } else {
        // Android 14 之前 USE_FULL_SCREEN_INTENT 是普通权限，不需要单独设置
        openAppSettings(context)
    }
}

private fun openDndAccessSettings(context: Context) {
    launchSettings(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
}

private fun openAppSettings(context: Context) {
    launchSettings(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
    )
}
