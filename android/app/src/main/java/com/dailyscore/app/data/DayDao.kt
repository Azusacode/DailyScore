// app/src/main/java/com/dailyscore/app/data/DayDao.kt
package com.dailyscore.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert

@Dao
interface DayDao {
    @Query("SELECT * FROM day_records WHERE date = :date LIMIT 1")
    suspend fun day(date: String): DayRecordEntity?

    @Query("SELECT * FROM day_records WHERE date < :before AND finalScore IS NULL")
    suspend fun unsettled(before: String): List<DayRecordEntity>

    @Query("SELECT * FROM day_records ORDER BY date DESC")
    suspend fun allDays(): List<DayRecordEntity>

    @Query("SELECT * FROM day_records WHERE date BETWEEN :from AND :to ORDER BY date ASC")
    suspend fun daysBetween(from: String, to: String): List<DayRecordEntity>

    /**
     * 有就原地更新、没有就插入。不能用 @Insert(REPLACE)：REPLACE 会先删掉旧的当天记录，
     * 外键 CASCADE 会把这一天的所有计划项目一起删掉（锁定计划、写入睡眠、结算时都会触发）。
     */
    @Upsert
    suspend fun upsertDay(day: DayRecordEntity)

    @Query("DELETE FROM day_records WHERE date = :date")
    suspend fun deleteDay(date: String)

    @Query("SELECT * FROM planned_items WHERE dayDate = :date")
    suspend fun items(date: String): List<PlannedItemEntity>

    @Query("SELECT * FROM planned_items WHERE id = :id LIMIT 1")
    suspend fun item(id: Long): PlannedItemEntity?

    @Insert
    suspend fun insertItem(item: PlannedItemEntity): Long

    @Update
    suspend fun updateItem(item: PlannedItemEntity)

    @Query("DELETE FROM planned_items WHERE id = :id")
    suspend fun deleteItem(id: Long)

    @Query("SELECT * FROM planned_items WHERE itemId LIKE 'guide:%'")
    suspend fun tutorialItems(): List<PlannedItemEntity>

    @Query("SELECT * FROM planned_items WHERE statusRaw = 'done' AND itemId LIKE 't:%'")
    suspend fun completedPlannerTasks(): List<PlannedItemEntity>

    @Query("SELECT * FROM saved_places ORDER BY kindRaw")
    suspend fun places(): List<SavedPlaceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlace(place: SavedPlaceEntity)
}
