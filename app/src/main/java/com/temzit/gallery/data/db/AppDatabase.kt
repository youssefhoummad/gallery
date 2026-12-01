package com.temzit.gallery.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [FolderEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
}
