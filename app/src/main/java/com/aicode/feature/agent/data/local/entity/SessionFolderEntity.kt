package com.aicode.feature.agent.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 会话文件夹：归属工作区，跨工作区不混；删除文件夹只把会话退回未分组，不删会话。 */
@Entity(
    tableName = "session_folders",
    indices = [Index(value = ["workspacePath"])]
)
data class SessionFolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val workspacePath: String,
    val createdAt: Long,
    val sortOrder: Int = 0
)