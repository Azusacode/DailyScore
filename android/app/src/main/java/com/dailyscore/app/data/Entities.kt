// app/src/main/java/com/dailyscore/app/data/Entities.kt
// Room 实体：字段与 iOS SwiftData 模型一一对应（时间存 epochMillis）。
package com.dailyscore.app.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.LocationMatch
import com.dailyscore.app.model.PlaceKind
import com.dailyscore.app.model.ScoringItemInput
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

object DSTime {
    fun dateKey(date: LocalDate): String = date.toString()

    fun parseDate(key: String): LocalDate = LocalDate.parse(key)

    fun toDateTime(millis: Long?): LocalDateTime? =
        millis?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }

    fun toMillis(dateTime: LocalDateTime?): Long? =
        dateTime?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
}

@Entity(tableName = "day_records")
data class DayRecordEntity(
    @PrimaryKey val date: String,                 // yyyy-MM-dd
    val planLockedAt: Long? = null,
    val suggestedWeight: Double = 0.0,
    val screenTimePenalty: Int = 0,
    val finalScore: Int? = null,
    val sleepStart: Long? = null,
    val sleepEnd: Long? = null,
    val asleepMinutes: Int? = null,
    val sleepSource: String? = null,              // "health" | "manual"
    /** 这一天删掉的网页排程项目 itemId（换行分隔）。重新生成时跳过，删掉的不会再出现。 */
    val deletedItemIds: String = "",
) {
    val deletedIds: Set<String> get() = deletedItemIds.split('\n').filter { it.isNotBlank() }.toSet()

    fun withDeleted(itemId: String): DayRecordEntity =
        if (deletedIds.contains(itemId)) this else copy(deletedItemIds = (deletedIds + itemId).joinToString("\n"))
}

@Entity(
    tableName = "planned_items",
    foreignKeys = [
        ForeignKey(
            entity = DayRecordEntity::class,
            parentColumns = ["date"],
            childColumns = ["dayDate"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("dayDate")],
)
data class PlannedItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dayDate: String,
    val itemId: String,
    val title: String,
    val kindRaw: String,
    val placeRaw: String,
    val start: Long? = null,
    val end: Long? = null,
    val weight: Double = 0.0,
    val estMinutes: Int? = null,
    val track: String? = null,
    val strongAlert: Boolean = false,
    val included: Boolean = true,
    val statusRaw: String = ItemStatus.Pending.raw,
    val completedAt: Long? = null,
    val locationMatchRaw: String? = null,
    val focusSeconds: Int = 0,
    val focusStartedAt: Long? = null,
)

@Entity(tableName = "saved_places")
data class SavedPlaceEntity(
    @PrimaryKey val kindRaw: String,
    val name: String,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val radius: Double = 300.0,
)

// MARK: 计算属性（对应 iOS 的计算属性）

val PlannedItemEntity.kind: ItemKind get() = ItemKind.of(kindRaw)
val PlannedItemEntity.place: PlaceKind get() = PlaceKind.of(placeRaw)
val PlannedItemEntity.status: ItemStatus get() = ItemStatus.of(statusRaw)
val PlannedItemEntity.locationMatch: LocationMatch?
    get() = locationMatchRaw?.let { raw -> LocationMatch.entries.firstOrNull { it.raw == raw } }

val PlannedItemEntity.isScored: Boolean get() = kind != ItemKind.Notice && weight > 0
val PlannedItemEntity.isAttendance: Boolean
    get() = kind == ItemKind.ClassSession || kind == ItemKind.Exam || kind == ItemKind.StudySlot
val PlannedItemEntity.isAnytime: Boolean get() = start == null

fun PlannedItemEntity.startAt(): LocalDateTime? = DSTime.toDateTime(start)
fun PlannedItemEntity.endAt(): LocalDateTime? = DSTime.toDateTime(end)

fun PlannedItemEntity.toScoringInput(): ScoringItemInput = ScoringItemInput(
    kind = kind,
    weight = weight,
    plannedStart = startAt(),
    plannedEnd = endAt(),
    estMinutes = estMinutes,
    included = included,
    status = status,
    completedAt = DSTime.toDateTime(completedAt),
    locationMatch = locationMatch,
    focusSeconds = focusSeconds,
)

fun DayRecordEntity.dayStart(): LocalDateTime = DSTime.parseDate(date).atStartOfDay()
fun DayRecordEntity.lockedAt(): LocalDateTime? = DSTime.toDateTime(planLockedAt)
