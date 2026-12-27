package com.ishay.summery.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DigestDao {
    @Query("SELECT * FROM digests WHERE kind = :kind AND groupKey = :groupKey")
    fun observe(kind: String, groupKey: String): Flow<DigestEntity?>

    @Query("SELECT * FROM digests")
    fun observeAll(): Flow<List<DigestEntity>>

    @Query("SELECT * FROM digests WHERE kind = :kind AND groupKey = :groupKey")
    suspend fun get(kind: String, groupKey: String): DigestEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DigestEntity)

    @Query("DELETE FROM digests WHERE kind = :kind AND groupKey = :groupKey")
    suspend fun delete(kind: String, groupKey: String)
}
