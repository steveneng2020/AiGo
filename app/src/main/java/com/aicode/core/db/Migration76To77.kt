package com.aicode.core.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 76→77 会话目录组织（folderId / archivedAt / session_folders）。
 *
 * 守卫式而非纯 SQL：vc2021 曾以不一致的 SQL 建表并在失败前提交，留下
 * 「user_version=76 + 列已加 + 表形状错」的半迁移态；纯 SQL 重跑 ADD COLUMN 会重复列报错。
 * 这里按 PRAGMA table_info 守卫加列、drop/recreate 文件夹表到与实体完全一致的形状
 * （sortOrder 无 DEFAULT、workspacePath 有索引），对半迁移态与全新安装都可重放。
 */
val MIGRATION_76_77 = object : Migration(76, 77) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val columns = HashSet<String>()
        db.query("PRAGMA table_info(chat_sessions)").use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) columns.add(cursor.getString(nameIndex))
        }
        if ("folderId" !in columns) {
            db.execSQL("ALTER TABLE chat_sessions ADD COLUMN folderId TEXT")
        }
        if ("archivedAt" !in columns) {
            db.execSQL("ALTER TABLE chat_sessions ADD COLUMN archivedAt INTEGER NOT NULL DEFAULT 0")
        }
        db.execSQL("DROP TABLE IF EXISTS session_folders")
        db.execSQL(
            "CREATE TABLE session_folders (" +
                "id TEXT NOT NULL PRIMARY KEY, " +
                "name TEXT NOT NULL, " +
                "workspacePath TEXT NOT NULL, " +
                "createdAt INTEGER NOT NULL, " +
                "sortOrder INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_session_folders_workspacePath " +
                "ON session_folders (workspacePath)"
        )
    }
}