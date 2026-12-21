package com.collection.tracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ItemDao {
    @Query("SELECT * FROM items WHERE deleted_at IS NULL ORDER BY updated_at DESC")
    fun observeLive(): Flow<List<ItemEntity>>

    @Query("SELECT * FROM items WHERE deleted_at IS NULL ORDER BY updated_at DESC")
    suspend fun live(): List<ItemEntity>

    @Query("SELECT * FROM items ORDER BY updated_at DESC")
    suspend fun allIncludingDeleted(): List<ItemEntity>

    @Query("SELECT * FROM items WHERE id = :id AND deleted_at IS NULL")
    suspend fun liveById(id: Long): ItemEntity?

    @Query("SELECT * FROM items WHERE sync_id = :syncId AND deleted_at IS NULL")
    suspend fun liveBySyncId(syncId: String): ItemEntity?

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun includingDeletedById(id: Long): ItemEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(items: List<ItemEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replace(item: ItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceAll(items: List<ItemEntity>): List<Long>

    @Update
    suspend fun update(item: ItemEntity)

    @Query("DELETE FROM items")
    suspend fun deleteAll()

    @Query("DELETE FROM items WHERE deleted_at IS NOT NULL AND deleted_at < :cutoff")
    suspend fun purgeExpiredTombstones(cutoff: Long): Int
}
