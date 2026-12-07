package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TabProfileDao {
    @Query("SELECT * FROM tab_profiles WHERE isOpen = 1 ORDER BY sortOrder ASC")
    fun observeOpenTabs(): Flow<List<TabProfileEntity>>

    @Query("SELECT * FROM tab_profiles WHERE isOpen = 0 ORDER BY lastAccessedAt DESC")
    fun observeArchivedProfiles(): Flow<List<TabProfileEntity>>

    @Query("SELECT * FROM tab_profiles WHERE isOpen = 1 ORDER BY sortOrder ASC")
    suspend fun getOpenTabsSync(): List<TabProfileEntity>

    @Query("SELECT * FROM tab_profiles")
    suspend fun getAllProfilesSync(): List<TabProfileEntity>

    @Query("SELECT * FROM tab_profiles WHERE id = :id LIMIT 1")
    suspend fun getProfileById(id: String): TabProfileEntity?

    @Query("SELECT COUNT(*) FROM tab_profiles WHERE isOpen = 1")
    suspend fun countOpenTabs(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: TabProfileEntity)

    @Query("DELETE FROM tab_profiles WHERE id = :id")
    suspend fun deleteById(id: String)
}
