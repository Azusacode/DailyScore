// app/src/main/java/com/dailyscore/app/model/Contracts.kt
// 与 iOS 版 Contracts.swift 一一对应的接口契约。字段名、取值、规则必须与 iOS 版保持一致。
package com.dailyscore.app.model

import java.time.LocalDateTime

enum class ItemKind(val raw: String) {
    ClassSession("classSession"),  // 课程出席，权重 2
    Exam("exam"),                  // 考试，权重 4
    Gym("gym"),                    // 健身，权重 3
    StudySlot("studySlot"),        // 自习时段签到，权重 2
    StudyTask("studyTask"),        // 学习任务，权重沿用网页 1~5，需专注计时
    WordsTask("wordsTask"),        // 英语单词（随时），权重 3
    Weekly("weekly"),              // 周固定事项，权重 3
    Notice("notice");              // 提示类，权重 0

    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: Notice }
}

enum class PlaceKind(val raw: String) {
    School("school"),
    Home("home"),
    Any("any"),
    Office("office"),
    Library("library"),
    Cafe("cafe"),
    Gym("gym"),
    Outdoor("outdoor");

    /** 任意地点、户外不需要定位核对。 */
    val needsCheck: Boolean get() = this != Any && this != Outdoor

    companion object {
        /** 设置里可保存坐标的地点（共 6 个）。 */
        val savable: List<PlaceKind> = listOf(School, Home, Office, Library, Cafe, Gym)

        fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: Any
    }
}

enum class ItemStatus(val raw: String) {
    Pending("pending"), InProgress("inProgress"), Done("done"), Skipped("skipped");
    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: Pending }
}

enum class LocationMatch(val raw: String) {
    InPlace("inPlace"), Outside("outside"), Unknown("unknown"), NotRequired("notRequired")
}

/** 排程输出（PlannerBridge 生成） */
data class PlanItem(
    val id: String,
    val title: String,
    val kind: ItemKind,
    val start: LocalDateTime?,      // 随时类为 null
    val end: LocalDateTime?,
    val place: PlaceKind,
    val weight: Double,
    val estMinutes: Int?,
    val track: String?,             // "jt" "dk" "ip" "iw" "my"
    val strongAlert: Boolean,
)

data class DayPlan(val items: List<PlanItem>, val doneIds: Set<String>)

// ---------- 评分（ScoringEngine 实现，规则与 iOS 完全一致） ----------

data class ScoringItemInput(
    val kind: ItemKind,
    val weight: Double,
    val plannedStart: LocalDateTime?,
    val plannedEnd: LocalDateTime?,
    val estMinutes: Int?,
    val included: Boolean,
    val status: ItemStatus,
    val completedAt: LocalDateTime?,
    val locationMatch: LocationMatch?,
    val focusSeconds: Int,
)

data class ScoringDayInput(
    val date: java.time.LocalDate,
    val planLockedAt: LocalDateTime?,
    val suggestedWeight: Double,
    val items: List<ScoringItemInput>,
    val screenTimePenalty: Int,
)

// ---------- 作息目标（对应 iOS DSSleepGoal + ScoringRules.with(sleepGoal:)） ----------

/**
 * 一个作息档位：
 * - 入睡档位：入睡时间在「当天 00:00 之后多少分钟」≤ threshold 时得 points 分；
 * - 时长档位：实际睡着的分钟 ≥ threshold 时得 points 分。
 */
data class SleepTier(val threshold: Int, val points: Double)

/**
 * 用户自己定的作息目标（设置 → 作息目标）。
 * 存入 SharedPreferences（键 ds.sleep.bedtime / ds.sleep.duration），默认 24:00 入睡、睡 7 小时。
 */
data class DSSleepGoal(
    /** 目标入睡时间：相对当天 00:00 的分钟数，23:00 = -60，00:30 = 30；范围 -180（21:00）…120（02:00）。 */
    val bedtimeMinutes: Int = 0,
    /** 目标睡眠时长（分钟），范围 300…600。 */
    val durationMinutes: Int = 420,
) {
    /** 「23:30」这样的显示文字。 */
    val bedtimeText: String
        get() {
            val minutes = ((bedtimeMinutes % 1440) + 1440) % 1440
            return String.format(java.util.Locale.US, "%02d:%02d", minutes / 60, minutes % 60)
        }

    /** 按时入睡 5 / 晚 30 分钟内 3 / 晚 1 小时内 1（与 iOS ScoringRules.with(sleepGoal:) 一致）。 */
    fun bedtimeTiers(): List<SleepTier> = listOf(
        SleepTier(bedtimeMinutes, 5.0),
        SleepTier(bedtimeMinutes + 30, 3.0),
        SleepTier(bedtimeMinutes + 60, 1.0),
    )

    /** 睡满目标 5 / 少 1 小时内 3 / 少 2 小时内 1（与 iOS ScoringRules.with(sleepGoal:) 一致）。 */
    fun durationTiers(): List<SleepTier> = listOf(
        SleepTier(durationMinutes, 5.0),
        SleepTier(durationMinutes - 60, 3.0),
        SleepTier(durationMinutes - 120, 1.0),
    )

    companion object {
        val bedtimeRange: IntRange = -180..120
        val durationRange: IntRange = 300..600
        const val BEDTIME_KEY = "ds.sleep.bedtime"
        const val DURATION_KEY = "ds.sleep.duration"
        private const val PREFS_NAME = "ds_prefs"

        /** 应用级 Context：DayRepository 构造时注册；JVM 单元测试没有也能读出厂默认值。 */
        @Volatile
        private var appContext: android.content.Context? = null

        fun install(context: android.content.Context) {
            appContext = context.applicationContext
        }

        private fun prefs(context: android.content.Context): android.content.SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)

        fun load(context: android.content.Context): DSSleepGoal {
            val prefs = prefs(context)
            return clamp(
                DSSleepGoal(
                    bedtimeMinutes = prefs.getInt(BEDTIME_KEY, 0),
                    durationMinutes = prefs.getInt(DURATION_KEY, 420),
                ),
            )
        }

        fun save(context: android.content.Context, goal: DSSleepGoal) {
            val clean = clamp(goal)
            prefs(context).edit()
                .putInt(BEDTIME_KEY, clean.bedtimeMinutes)
                .putInt(DURATION_KEY, clean.durationMinutes)
                .apply()
        }

        /** 当前设置（没设置过就是 24:00 / 7 小时）。 */
        val current: DSSleepGoal
            get() = appContext?.let { load(it) } ?: DSSleepGoal()

        fun clamp(goal: DSSleepGoal): DSSleepGoal = DSSleepGoal(
            bedtimeMinutes = goal.bedtimeMinutes.coerceIn(bedtimeRange.first, bedtimeRange.last),
            durationMinutes = goal.durationMinutes.coerceIn(durationRange.first, durationRange.last),
        )
    }
}

data class ScoringRules(
    val morningMax: Double = 10.0,
    val tasksMax: Double = 80.0,   // 早间 10 + 作息 10（SleepScoring）+ 任务 80
    val morningFullBefore: Pair<Int, Int> = 8 to 30,
    val morningPartialBefore: Pair<Int, Int> = 9 to 0,
    val morningPartialPoints: Double = 6.0,
    val minPlanRatio: Double = 0.8,
    val graceMinutes: Int = 30,
    val checkInMinutes: Int = 15,
    val lateAttendanceCompletion: Double = 0.5,
    val nightCutoffHour: Int = 22,
    val lateFactor: Double = 0.8,
    val afterNightFactor: Double = 0.6,
    val outsideFactor: Double = 0.7,
    val unknownLocationFactor: Double = 0.8,
    val studyFullRatio: Double = 0.8,
    val studyNoTimerCompletion: Double = 0.5,
    val screenPenaltyCap: Int = 20,
    /** 作息 10 分 = 入睡时间 5 + 睡眠时长 5；默认按当前作息目标生成（对应 iOS ScoringRules.default）。 */
    val bedtimeTiers: List<SleepTier> = DSSleepGoal.current.bedtimeTiers(),
    val durationTiers: List<SleepTier> = DSSleepGoal.current.durationTiers(),
) {
    /** 作息满分（入睡第一档 + 时长第一档，正常是 10 分）。 */
    val sleepMax: Double
        get() = (bedtimeTiers.firstOrNull()?.points ?: 0.0) + (durationTiers.firstOrNull()?.points ?: 0.0)

    /**
     * 按作息目标生成档位：按时入睡 5 / 晚 30 分 3 / 晚 60 分 1；睡够目标 5 / 少 1 小时 3 / 少 2 小时 1。
     * 与 iOS `ScoringRules.with(sleepGoal:)` 完全一致。
     */
    fun with(sleepGoal: DSSleepGoal): ScoringRules = copy(
        bedtimeTiers = sleepGoal.bedtimeTiers(),
        durationTiers = sleepGoal.durationTiers(),
    )

    companion object {
        /** 出厂规则：作息目标 24:00 入睡、睡 7 小时（与用户设置无关）。 */
        val standard: ScoringRules = ScoringRules(
            bedtimeTiers = listOf(SleepTier(0, 5.0), SleepTier(30, 3.0), SleepTier(60, 1.0)),
            durationTiers = listOf(SleepTier(420, 5.0), SleepTier(360, 3.0), SleepTier(300, 1.0)),
        )
    }
}

data class ItemScore(
    val maxPoints: Double,
    val earned: Double,
    val completion: Double,
    val timeFactor: Double,
    val placeFactor: Double,
)

data class DayScore(
    val morning: Double,
    val taskPoints: Double,
    val penalty: Int,
    val total: Int,
    val grade: String,
    val breakdown: List<ItemScore>,
)
