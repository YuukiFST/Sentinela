package com.tiriig.whatsdeleted.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Step 1: Rename the table to preserve the old data
        db.execSQL("ALTER TABLE Chat RENAME TO Chat_old")

        // Step 2: Create the new schema for the Chat table (with correct column names)
        db.execSQL("""
            CREATE TABLE Chat (
                id TEXT NOT NULL PRIMARY KEY,
                user TEXT NOT NULL,
                message TEXT NOT NULL,
                dateTime INTEGER NOT NULL,  -- Correct column name
                app TEXT NOT NULL DEFAULT '',
                isDeleted INTEGER NOT NULL DEFAULT 0,
                isGroup INTEGER NOT NULL DEFAULT 0
            )
        """)

        // Step 3: Copy data from the old table to the new one (mapping 'time' to 'dateTime')
        db.execSQL("""
            INSERT INTO Chat (id, user, message, dateTime, app, isDeleted, isGroup)
            SELECT id, user, message, time, app, isDeleted, isGroup FROM Chat_old
        """)

        // Step 4: Drop the old table after data has been transferred
        db.execSQL("DROP TABLE Chat_old")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Sentinela allowlist (opt-out): only rows for contacts the user switched OFF exist.
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `allowed_contact` (
                `user` TEXT NOT NULL,
                `app` TEXT NOT NULL,
                `allowed` INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY(`user`, `app`)
            )
        """.trimIndent())
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Nullable local path of the staged media copy linked to a deleted message.
        db.execSQL("ALTER TABLE Chat ADD COLUMN mediaPath TEXT")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Per-contact text capture switch; 0 = contact ignored entirely.
        db.execSQL("ALTER TABLE allowed_contact ADD COLUMN saveMessages INTEGER NOT NULL DEFAULT 1")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Favorite messages survive conversation deletion and the automatic cleanup.
        db.execSQL("ALTER TABLE Chat ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Locked conversations stay out of the chat list's selection and bulk delete/block.
        db.execSQL("ALTER TABLE allowed_contact ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
    }
}
