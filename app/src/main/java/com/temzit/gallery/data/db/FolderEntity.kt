package com.temzit.gallery.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey val bucketId: Long,
    val name: String,
    val count: Int,
    val coverUri: String?,
    val coverIsVideo: Boolean
)
