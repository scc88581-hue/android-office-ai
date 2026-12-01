package com.tools123.epubreader.data.db

import androidx.room.Entity

@Entity(tableName = "reading_sessions", primaryKeys = ["day", "bookId"])
data class ReadingSessionEntity(
    val day: String,
    val bookId: String,
    val seconds: Long,
)
