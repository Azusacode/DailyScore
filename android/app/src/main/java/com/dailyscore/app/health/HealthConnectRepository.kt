// app/src/main/java/com/dailyscore/app/health/HealthConnectRepository.kt
// Health Connect（Android 版「健康」）读取层：可用性、开关、权限、一天数据读取、主睡眠合并、写回 Room、健身候选。
//
// 设计约定（与 iOS HealthService.swift / DayHealth.swift 对应）：
// - 只读，不向 Health Connect 写数据；数据只在本机使用，是否附在 AI 点评里由 shareWithAI 开关决定。
// - 「某一天的睡眠」= 前一天 18:00 到当天 14:00 之间、当天早上醒来的那一觉。
// - 设备没有 Health Connect（Android 8 或未安装 Health Connect 的 Android 9~13）时 isAvailable() 为 false，
//   界面直接隐藏整个健康功能，不报错、不引导（项目不依赖 Google Play services）。
// - 睡眠手动填写优先：sleepSource == "manual" 时刷新不会覆盖 Room 里的数据。
package com.dailyscore.app.health

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.data.endAt
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.startAt
import com.dailyscore.app.data.status
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/** 读写健康数据的唯一入口；界面与 ViewModel 只通过它访问 Health Connect。 */
object HealthConnectRepository {

    /** Health Connect 数据提供方包名（与 `HealthConnectClient.DEFAULT_PROVIDER_PACKAGE_NAME` 相同）。 */
    const val PROVIDER_PACKAGE: String = "com.google.android.apps.healthdata"

    /** 需要读取的权限集合；Manifest 里必须逐一声明 `android.permission.health.READ_*`。 */
    val readPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
    )

    /** 睡眠语义窗口：前一天 18:00 ～ 当天 14:00。 */
    private const val SLEEP_WINDOW_START_HOUR = 18
    private const val SLEEP_WINDOW_END_HOUR = 14

    /** 主睡眠合并：片段间隔 < 90 分钟视为同一觉（与 iOS 一致）。 */
    const val MAIN_SLEEP_MAX_GAP_MINUTES: Long = 90

    /** 查询时在语义窗口两侧各放宽的小时数，避免跨窗口边界的会话被服务端过滤掉。 */
    private const val QUERY_PADDING_HOURS: Long = 6

    /** 健身项目与训练记录重叠至少 20 分钟才算自动核验候选（与 iOS 一致）。 */
    const val GYM_OVERLAP_MINUTES: Long = 20

    private const val PREFS_NAME = "ds_health"
    private const val KEY_ENABLED = "ds.health.enabled"          // 与 iOS UserDefaults 键名一致
    private const val KEY_SHARE_WITH_AI = "ds.health.shareWithAI" // 与 iOS UserDefaults 键名一致

    // MARK: 可用性与开关

    /**
     * 设备是否可用 Health Connect：设备没有提供方（Android 8、未安装 Health Connect 的 Android 9~13）时返回 false。
     * 调用方在 false 时直接隐藏健康功能即可，不要引导用户安装。
     */
    fun isAvailable(context: Context): Boolean = try {
        HealthConnectClient.getSdkStatus(context, PROVIDER_PACKAGE) == HealthConnectClient.SDK_AVAILABLE
    } catch (e: Exception) {
        false
    }

    /** 创建客户端；不可用或创建失败时返回 null（不抛异常）。 */
    fun createClient(context: Context): HealthConnectClient? = try {
        if (isAvailable(context)) HealthConnectClient.getOrCreate(context) else null
    } catch (e: Exception) {
        null
    }

    /** 用户在设置里打开「读取健康」后才读取。 */
    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** 是否把健康摘要附在 AI 点评里（默认开，设置里可关；与 iOS 行为一致）。 */
    fun shareWithAI(context: Context): Boolean = prefs(context).getBoolean(KEY_SHARE_WITH_AI, true)

    fun setShareWithAI(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHARE_WITH_AI, value).apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // MARK: 权限

    /**
     * 权限申请 launcher 使用的 contract。界面这样用：
     * ```
     * val launcher = rememberLauncherForActivityResult(
     *     contract = HealthConnectRepository.requestPermissionContract(),
     * ) { granted -> if (granted.containsAll(HealthConnectRepository.readPermissions)) { ... } }
     * launcher.launch(HealthConnectRepository.readPermissions)
     * ```
     */
    fun requestPermissionContract(): ActivityResultContract<Set<String>, Set<String>> =
        PermissionController.createRequestPermissionResultContract()

    /** 用户当前已授予的权限（可随时被用户在系统里撤销）。 */
    suspend fun grantedPermissions(client: HealthConnectClient): Set<String> =
        safe { client.permissionController.getGrantedPermissions() } ?: emptySet()

    suspend fun hasAllReadPermissions(client: HealthConnectClient): Boolean =
        grantedPermissions(client).containsAll(readPermissions)

    suspend fun missingReadPermissions(client: HealthConnectClient): Set<String> {
        val granted = grantedPermissions(client)
        return readPermissions.filterNot { it in granted }.toSet()
    }

    // MARK: 读取一天

    /**
     * 读取某一天的健康概览。权限被拒/系统异常时对应字段为 null（其余字段照常返回），不抛异常。
     * 调用前应确认 [hasAllReadPermissions]；这里对每类数据单独容错，便于「只授权了睡眠」的场景。
     */
    suspend fun readDay(context: Context, client: HealthConnectClient, date: LocalDate): DSHealthDay {
        val zone = ZoneId.systemDefault()
        val dayStart = date.atStartOfDay()
        val dayEnd = date.plusDays(1).atStartOfDay()
        val dayStartInstant = dayStart.instant(zone)
        val dayEndInstant = dayEnd.instant(zone)

        // 睡眠语义窗口：前一天 18:00 ～ 当天 14:00（查询时两侧放宽，再按语义窗口过滤片段）。
        val sleepFrom = date.minusDays(1).atTime(SLEEP_WINDOW_START_HOUR, 0)
        val sleepTo = date.atTime(SLEEP_WINDOW_END_HOUR, 0)
        val sleepFromInstant = sleepFrom.instant(zone)
        val sleepToInstant = sleepTo.instant(zone)

        var result = DSHealthDay(date = date)

        // 1) 睡眠：把会话展平成阶段片段，合并多来源重叠，取最长的一段主睡眠。
        val sleepSessions = readRecords(
            client = client,
            recordType = SleepSessionRecord::class,
            from = sleepFrom.minusHours(QUERY_PADDING_HOURS),
            to = sleepTo.plusHours(QUERY_PADDING_HOURS),
            zone = zone,
        )
        val sleepSlices = sleepSlices(sleepSessions)
            .filter { it.end.isAfter(sleepFromInstant) && it.start.isBefore(sleepToInstant) }
        val sleep = summarizeMainSleep(sleepSlices, zone)
        result = result.copy(
            sleepStart = sleep.start,
            sleepEnd = sleep.end,
            asleepMinutes = sleep.asleepMinutes,
            deepMinutes = sleep.deepMinutes,
            remMinutes = sleep.remMinutes,
            awakeMinutes = sleep.awakeMinutes,
        )

        // 2) 步数 / 活动热量 / 锻炼时长：累计型数据用 aggregate（自动去重多来源、裁剪到当天）。
        val totals = aggregate(
            client = client,
            metrics = setOf<AggregateMetric<*>>(
                StepsRecord.COUNT_TOTAL,
                ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                ExerciseSessionRecord.EXERCISE_DURATION_TOTAL,
            ),
            from = dayStart,
            to = dayEnd,
            zone = zone,
        )
        if (totals != null) {
            result = result.copy(
                steps = totals[StepsRecord.COUNT_TOTAL]?.toInt(),
                activeKcal = totals[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]
                    ?.inKilocalories?.roundToInt(),
                exerciseMinutes = totals[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]
                    ?.toMinutes()?.toInt(),
            )
        }

        // 3) 静息心率：当天平均。
        val resting = readRecords(
            client = client,
            recordType = RestingHeartRateRecord::class,
            from = dayStart,
            to = dayEnd,
            zone = zone,
        )
        if (resting.isNotEmpty()) {
            result = result.copy(restingHeartRate = resting.map { it.beatsPerMinute }.average().roundToInt())
        }

        // 4) HRV：窗口与 iOS 一致（前一天 18:00 ～ 当天结束）；Health Connect 只有 RMSSD。
        val hrv = readRecords(
            client = client,
            recordType = HeartRateVariabilityRmssdRecord::class,
            from = sleepFrom,
            to = dayEnd,
            zone = zone,
        )
        if (hrv.isNotEmpty()) {
            result = result.copy(hrvMs = hrv.map { it.heartRateVariabilityMillis }.average().roundToInt())
        }

        // 5) 体能训练：当天发生的训练（与 iOS workoutList 一致，按开始时间先后）。
        val workouts = readRecords(
            client = client,
            recordType = ExerciseSessionRecord::class,
            from = dayStart.minusHours(QUERY_PADDING_HOURS),
            to = dayEnd.plusHours(QUERY_PADDING_HOURS),
            zone = zone,
        )
            .filter { it.startTime.isBefore(dayEndInstant) && it.endTime.isAfter(dayStartInstant) }
            .sortedBy { it.startTime }
            .map { session ->
                DSWorkout(
                    type = workoutTypeName(session.exerciseType),
                    start = session.startTime.dateTime(zone),
                    end = session.endTime.dateTime(zone),
                    kcal = null,   // Health Connect 的训练热量不随 ExerciseSessionRecord 返回，留空
                )
            }
        result = result.copy(workouts = workouts)

        return result
    }

    /**
     * 刷新当天数据并把作息写入 Room（手动填写过的不覆盖）。返回当天的健康概览，失败（不可用/客户端创建失败/
     * 一个权限都没给）时返回 null。
     *
     * 手动填写优先规则与 iOS `DayLifecycle.refreshHealth` 一致：sleepSource == "manual" 时只读不写。
     */
    suspend fun refresh(day: DayRecordEntity, repo: DayRepository, context: Context): DSHealthDay? {
        if (!isAvailable(context)) return null
        val client = createClient(context) ?: return null
        val granted = grantedPermissions(client)
        if (granted.isEmpty()) return null

        val health = readDay(context, client, DSTime.parseDate(day.date))
        if (day.sleepSource != "manual" && health.hasSleep) {
            val currentStart = DSTime.toDateTime(day.sleepStart)
            if (currentStart != health.sleepStart || day.asleepMinutes != health.asleepMinutes) {
                repo.updateSleep(
                    day = day,
                    start = health.sleepStart,
                    end = health.sleepEnd,
                    asleepMinutes = health.asleepMinutes,
                    source = "health",
                )
            }
        }
        return health
    }

    // MARK: 健身自动核验

    /**
     * 健身项目与体能训练记录重叠 ≥20 分钟时返回「可一键完成」的候选（对应 iOS `DayLifecycle.gymCandidates`）。
     * 只会返回未完成、未放弃、已包含在计划里的健身项目；健康数据为空时返回空列表。
     */
    fun gymCandidates(
        items: List<PlannedItemEntity>,
        health: DSHealthDay?,
    ): List<Pair<PlannedItemEntity, DSWorkout>> {
        val workouts = health?.workouts.orEmpty()
        if (workouts.isEmpty()) return emptyList()
        return items.mapNotNull { item ->
            if (item.kind != ItemKind.Gym) return@mapNotNull null
            if (!item.included) return@mapNotNull null
            if (item.status == ItemStatus.Done || item.status == ItemStatus.Skipped) return@mapNotNull null
            val start = item.startAt() ?: return@mapNotNull null
            val end = item.endAt() ?: return@mapNotNull null
            val workout = workouts.firstOrNull {
                overlaps(it.start, it.end, start, end, GYM_OVERLAP_MINUTES)
            } ?: return@mapNotNull null
            item to workout
        }
    }

    /**
     * 按体能训练记录完成健身：完成时间 = 训练结束时间（不晚于现在），地点照常由 [DayRepository.complete] 判定。
     * 界面在 `onCompleteGym` 回调里调用，然后重新 [refresh] 并重建 [HealthUiState]。
     */
    suspend fun completeGym(
        repo: DayRepository,
        item: PlannedItemEntity,
        workout: DSWorkout,
        now: LocalDateTime = LocalDateTime.now(),
    ) {
        val completedAt = if (workout.end.isAfter(now)) now else workout.end
        repo.complete(item, completedAt)
    }

    // MARK: 睡眠合并（纯函数，可 JVM 测试）

    /**
     * 把 SleepSessionRecord 展平成睡眠片段：有 stages 用 stages（真正的分段数据），
     * 没有 stages 的会话整段按「睡着」处理。
     */
    fun sleepSlices(sessions: List<SleepSessionRecord>): List<DSSleepStageSlice> =
        sessions.flatMap { session ->
            if (session.stages.isEmpty()) {
                listOf(
                    DSSleepStageSlice(
                        start = session.startTime,
                        end = session.endTime,
                        stage = SleepSessionRecord.STAGE_TYPE_SLEEPING,
                    ),
                )
            } else {
                session.stages.map { stage ->
                    DSSleepStageSlice(
                        start = stage.startTime,
                        end = stage.endTime,
                        stage = stage.stage,
                    )
                }
            }
        }.filter { it.end.isAfter(it.start) }

    /** 合并重叠片段（iPhone + 手表等多个来源会写入互相重叠的睡眠片段，先合并再计时）。 */
    fun mergeOverlapping(slices: List<DSSleepStageSlice>): List<DSSleepStageSlice> {
        val sorted = slices.sortedBy { it.start }
        val merged = ArrayList<DSSleepStageSlice>(sorted.size)
        for (slice in sorted) {
            val last = merged.lastOrNull()
            if (last != null && !slice.start.isAfter(last.end)) {
                merged[merged.size - 1] = last.copy(end = maxOf(last.end, slice.end))
            } else {
                merged.add(slice)
            }
        }
        return merged
    }

    /**
     * 主睡眠合并（与 iOS `HealthService.apply(sleep:to:)` 一致）：
     * 1. 只取「睡着」阶段：SLEEPING / LIGHT / DEEP / REM；
     * 2. 合并重叠片段；
     * 3. 间隔 < 90 分钟的片段视为同一觉，取总时长最长的一段；
     * 4. 深睡 / REM / 清醒分钟 = 与主睡眠区间相交的对应阶段片段总时长（没数据时为 null）。
     */
    fun summarizeMainSleep(
        slices: List<DSSleepStageSlice>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): DSSleepSummary {
        val asleep = mergeOverlapping(slices.filter { it.stage in ASLEEP_STAGES })
        if (asleep.isEmpty()) return DSSleepSummary.EMPTY

        val blocks = ArrayList<MutableList<DSSleepStageSlice>>()
        for (slice in asleep) {
            val last = blocks.lastOrNull()?.lastOrNull()
            if (last != null && Duration.between(last.end, slice.start).toMinutes() < MAIN_SLEEP_MAX_GAP_MINUTES) {
                blocks.last().add(slice)
            } else {
                blocks.add(mutableListOf(slice))
            }
        }
        val main = blocks.maxByOrNull { totalMinutes(it) } ?: return DSSleepSummary.EMPTY
        val mainStart = main.first().start
        val mainEnd = main.last().end

        return DSSleepSummary(
            start = mainStart.dateTime(zone),
            end = mainEnd.dateTime(zone),
            asleepMinutes = totalMinutes(main),
            deepMinutes = stageMinutes(slices, setOf(SleepSessionRecord.STAGE_TYPE_DEEP), mainStart, mainEnd),
            remMinutes = stageMinutes(slices, setOf(SleepSessionRecord.STAGE_TYPE_REM), mainStart, mainEnd),
            awakeMinutes = stageMinutes(slices, AWAKE_STAGES, mainStart, mainEnd),
        )
    }

    private val ASLEEP_STAGES: Set<Int> = setOf(
        SleepSessionRecord.STAGE_TYPE_SLEEPING,
        SleepSessionRecord.STAGE_TYPE_LIGHT,
        SleepSessionRecord.STAGE_TYPE_DEEP,
        SleepSessionRecord.STAGE_TYPE_REM,
    )

    /** 睡眠中的清醒：AWAKE / AWAKE_IN_BED / OUT_OF_BED。 */
    private val AWAKE_STAGES: Set<Int> = setOf(
        SleepSessionRecord.STAGE_TYPE_AWAKE,
        SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED,
    )

    private fun stageMinutes(
        slices: List<DSSleepStageSlice>,
        stages: Set<Int>,
        from: Instant,
        to: Instant,
    ): Int? {
        val parts = mergeOverlapping(
            slices.filter { slice ->
                slice.stage in stages && slice.end.isAfter(from) && slice.start.isBefore(to)
            },
        )
        if (parts.isEmpty()) return null
        return totalMinutes(parts)
    }

    private fun totalMinutes(slices: List<DSSleepStageSlice>): Int =
        slices.sumOf { maxOf(0L, Duration.between(it.start, it.end).toMinutes()) }.toInt()

    // MARK: 运动类型名

    /** Health Connect 运动类型 → 中文名（对应 iOS `HealthService.name(of:)`）。 */
    fun workoutTypeName(exerciseType: Int): String = when (exerciseType) {
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
        -> "力量训练"

        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
        -> "跑步"

        ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING,
        -> "步行"

        ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
        -> "骑行"

        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
        -> "游泳"

        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "椭圆机"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING,
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE,
        -> "划船"

        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "瑜伽"
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "普拉提"
        ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "拉伸"
        ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS -> "自重训练"
        ExerciseSessionRecord.EXERCISE_TYPE_GYMNASTICS -> "体操"
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING,
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE,
        -> "爬楼"

        ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL -> "篮球"
        ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "羽毛球"
        ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS -> "乒乓球"
        ExerciseSessionRecord.EXERCISE_TYPE_TENNIS -> "网球"
        ExerciseSessionRecord.EXERCISE_TYPE_SOCCER -> "足球"
        ExerciseSessionRecord.EXERCISE_TYPE_BOXING -> "拳击"
        ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS -> "武术"
        ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> "跳舞"
        ExerciseSessionRecord.EXERCISE_TYPE_EXERCISE_CLASS -> "团课"
        ExerciseSessionRecord.EXERCISE_TYPE_GUIDED_BREATHING -> "呼吸训练"
        else -> "运动"
    }

    // MARK: 内部工具

    /** Health Connect 的读取会抛 SecurityException / RemoteException / IllegalStateException，按字段容错。 */
    private suspend fun <T> safe(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun <T : Record> readRecords(
        client: HealthConnectClient,
        recordType: KClass<T>,
        from: LocalDateTime,
        to: LocalDateTime,
        zone: ZoneId,
    ): List<T> {
        if (!from.isBefore(to)) return emptyList()
        return safe {
            client.readRecords(
                ReadRecordsRequest(recordType, TimeRangeFilter.between(from.instant(zone), to.instant(zone))),
            ).records
        }.orEmpty()
    }

    private suspend fun aggregate(
        client: HealthConnectClient,
        metrics: Set<AggregateMetric<*>>,
        from: LocalDateTime,
        to: LocalDateTime,
        zone: ZoneId,
    ): AggregationResult? {
        if (!from.isBefore(to)) return null
        return safe {
            client.aggregate(
                AggregateRequest(metrics, TimeRangeFilter.between(from.instant(zone), to.instant(zone))),
            )
        }
    }

    private fun LocalDateTime.instant(zone: ZoneId): Instant = atZone(zone).toInstant()

    private fun Instant.dateTime(zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(this, zone)

    private fun overlaps(
        aStart: LocalDateTime,
        aEnd: LocalDateTime,
        bStart: LocalDateTime,
        bEnd: LocalDateTime,
        minMinutes: Long,
    ): Boolean {
        val overlapStart = maxOf(aStart, bStart)
        val overlapEnd = minOf(aEnd, bEnd)
        return Duration.between(overlapStart, overlapEnd).toMinutes() >= minMinutes
    }
}
