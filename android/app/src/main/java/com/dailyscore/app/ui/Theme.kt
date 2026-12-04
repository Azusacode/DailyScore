// app/src/main/java/com/dailyscore/app/ui/Theme.kt
// 设计常量、Material3 主题与显示格式。对应 iOS 的 DSTheme.swift + DSFormat。
package com.dailyscore.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.PlaceKind
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** 设计常量：主色、等级色、学习线颜色、页面与卡片底色。与 iOS DSTheme 一一对应。 */
object DsColors {
    // 主色：浅色 #3D4FC4，深色 #7A8DFF。
    val primaryLight: Color = Color(0xFF3D4FC4)
    val primaryDark: Color = Color(0xFF7A8DFF)

    // 等级色：S 金、A 绿、B 蓝、C 橙、D 红。
    val gradeS: Color = Color(0xFFF5B700)
    val gradeA: Color = Color(0xFF34C759)
    val gradeB: Color = Color(0xFF0A84FF)
    val gradeC: Color = Color(0xFFFF9F0A)
    val gradeD: Color = Color(0xFFFF453A)

    // 学习线颜色：jt 珊瑚红、dk 琥珀黄、ip/iw 天蓝、my 薄荷绿。
    val trackJt: Color = Color(0xFFFF6B6B)
    val trackDk: Color = Color(0xFFFFBF40)
    val trackIp: Color = Color(0xFF4599FF)
    val trackIw: Color = Color(0xFF4599FF)
    val trackMy: Color = Color(0xFF38D6A6)

    // 状态色。
    val warning: Color = Color(0xFFFF9F0A)
    val success: Color = Color(0xFF34C759)
    val danger: Color = Color(0xFFFF453A)
    val neutralDot: Color = Color(0xFF8E8E93)

    // 页面与卡片底色。
    val pageLight: Color = Color(0xFFF2F3F7)
    val pageDark: Color = Color(0xFF111318)
    val cardLight: Color = Color(0xFFFFFFFF)
    val cardDark: Color = Color(0xFF1C1F27)

    /** 等级 → 颜色。 */
    fun gradeColor(grade: String): Color = when (grade) {
        "S" -> gradeS
        "A" -> gradeA
        "B" -> gradeB
        "C" -> gradeC
        else -> gradeD
    }

    /** 学习线 → 颜色。 */
    fun trackColor(track: String?): Color = when (track) {
        "jt" -> trackJt
        "dk" -> trackDk
        "ip", "iw" -> trackIp
        "my" -> trackMy
        else -> neutralDot
    }

    /** 总分 → 等级（与 ScoringEngine.grade 一致）。 */
    fun gradeForTotal(total: Int): String = when {
        total >= 90 -> "S"
        total >= 80 -> "A"
        total >= 65 -> "B"
        total >= 50 -> "C"
        else -> "D"
    }
}

private val LightColorScheme = lightColorScheme(
    primary = DsColors.primaryLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE1FF),
    onPrimaryContainer = Color(0xFF0B1470),
    secondary = Color(0xFF565A70),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE5E6F0),
    onSecondaryContainer = Color(0xFF1B1D2A),
    tertiary = DsColors.trackMy,
    background = DsColors.pageLight,
    onBackground = Color(0xFF1A1B22),
    surface = DsColors.cardLight,
    onSurface = Color(0xFF1A1B22),
    surfaceVariant = Color(0xFFE9EAF1),
    onSurfaceVariant = Color(0xFF5F6172),
    outline = Color(0xFFC3C5D2),
    outlineVariant = Color(0xFFE3E5EE),
    error = DsColors.danger,
    onError = Color.White,
)

private val DarkColorScheme = darkColorScheme(
    primary = DsColors.primaryDark,
    onPrimary = Color(0xFF0B1470),
    primaryContainer = Color(0xFF2A3180),
    onPrimaryContainer = Color(0xFFE0E3FF),
    secondary = Color(0xFFB9BBCC),
    onSecondary = Color(0xFF24263A),
    secondaryContainer = Color(0xFF2C2F3E),
    onSecondaryContainer = Color(0xFFE5E6F0),
    tertiary = DsColors.trackMy,
    background = DsColors.pageDark,
    onBackground = Color(0xFFE6E7EF),
    surface = DsColors.cardDark,
    onSurface = Color(0xFFE6E7EF),
    surfaceVariant = Color(0xFF2A2D38),
    onSurfaceVariant = Color(0xFFB0B3C3),
    outline = Color(0xFF4A4D5C),
    outlineVariant = Color(0xFF2E313C),
    error = DsColors.danger,
    onError = Color.White,
)

/** 全局主题：浅色 / 深色自动切换。 */
@Composable
fun DsTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        content = content,
    )
}

/** 统一卡片：18 圆角、浅阴影。 */
@Composable
fun DsCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    shape: Shape = RoundedCornerShape(18.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/** 小节标题（灰字）。 */
@Composable
fun DsSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 小标签（药丸形）。 */
@Composable
fun DsTag(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

// ---------- 显示格式（对应 iOS DSFormat） ----------

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val MONTH_DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val DAY_TITLE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M 月 d 日 EEEE", Locale.CHINA)

/** "HH:mm"；null 显示占位。 */
fun formatTime(value: LocalDateTime?): String = value?.format(TIME_FORMAT) ?: "--:--"

/** "08:00–08:45" / "08:00" / "随时"。 */
fun formatRange(start: LocalDateTime?, end: LocalDateTime?): String = when {
    start != null && end != null -> formatTime(start) + "–" + formatTime(end)
    start != null -> formatTime(start)
    else -> "随时"
}

/** 一位小数，例如 8.0。 */
fun formatPoints(value: Double): String = String.format(Locale.US, "%.1f", value)

/** 秒数 → "mm:ss"（超过 1 小时给 "h:mm:ss"）。 */
fun formatDuration(seconds: Int): String {
    val total = maxOf(0, seconds)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val remain = total % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remain)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, remain)
    }
}

/** "12/3"。 */
fun formatMonthDay(date: LocalDate?): String = date?.format(MONTH_DAY_FORMAT) ?: "—"

/** "2026-12-03"。 */
fun formatDate(date: LocalDate?): String = date?.format(DATE_FORMAT) ?: "未导入"

/** "12 月 3 日 星期四"。 */
fun formatDayTitle(date: LocalDate): String = date.format(DAY_TITLE_FORMAT)

/** "80%"。 */
fun formatPercent(numerator: Int, denominator: Int): String {
    if (denominator <= 0) return "—"
    return "${(numerator * 100.0 / denominator).roundToInt()}%"
}

/** 项目类型中文名。 */
fun kindTitle(kind: ItemKind): String = when (kind) {
    ItemKind.ClassSession -> "课程"
    ItemKind.Exam -> "考试"
    ItemKind.Gym -> "健身"
    ItemKind.StudySlot -> "自习"
    ItemKind.StudyTask -> "学习"
    ItemKind.WordsTask -> "英语单词"
    ItemKind.Weekly -> "周常"
    ItemKind.Notice -> "提示"
}

/** 新建/编辑项目时可选类型的中文名。 */
fun kindPickerTitle(kind: ItemKind): String = when (kind) {
    ItemKind.StudyTask -> "学习任务"
    ItemKind.Weekly -> "固定事项"
    ItemKind.Gym -> "健身"
    ItemKind.WordsTask -> "随时任务"
    else -> kindTitle(kind)
}

/** 地点中文名。 */
fun placeTitle(place: PlaceKind): String = when (place) {
    PlaceKind.School -> "学校"
    PlaceKind.Home -> "家"
    PlaceKind.Any -> "任意"
    PlaceKind.Office -> "办公室"
    PlaceKind.Library -> "图书馆"
    PlaceKind.Cafe -> "咖啡馆"
    PlaceKind.Gym -> "健身房"
    PlaceKind.Outdoor -> "户外"
}

/** 学习线中文名。 */
fun trackTitle(track: String?): String = when (track) {
    "jt" -> "考试A"
    "dk" -> "考试B"
    "ip" -> "英语练习"
    "iw" -> "英语单词"
    "my" -> "自定义"
    else -> "学习任务"
}
