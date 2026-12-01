package com.tools123.epubreader.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BookEntity::class,
        BookChatTurn::class,
        ChapterEntity::class,
        ProgressEntity::class,
        TranslationEntity::class,
        AnnotationEntity::class,
        ReadingSessionEntity::class,
        GlossaryEntity::class,
    ],
    version = 12,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookChatDao(): BookChatDao
    abstract fun bookDao(): BookDao
    abstract fun chapterDao(): ChapterDao
    abstract fun progressDao(): ProgressDao
    abstract fun translationDao(): TranslationDao
    abstract fun translationCacheDao(): TranslationCacheDao
    abstract fun glossaryDao(): GlossaryDao
    abstract fun annotationDao(): AnnotationDao
    abstract fun readingSessionDao(): ReadingSessionDao

    companion object {
        val MIGRATION_11_12_ORIGIN_SQL = "ALTER TABLE `books` ADD COLUMN `originId` TEXT"
        // Copies made before AI versions were tracked only carry the " (AI)" title suffix. Attach
        // each to the newest source document with the same base title so the shelf can fold them
        // under their original instead of listing every generated file as a book of its own.
        internal const val MIGRATION_11_12_LINK_SQL =
            "UPDATE `books` SET `originId` = (" +
                "SELECT `source`.`id` FROM `books` `source` " +
                "WHERE `source`.`id` != `books`.`id` AND `source`.`title` NOT LIKE '% (AI)' " +
                "AND `books`.`title` = `source`.`title` || ' (AI)' " +
                "ORDER BY `source`.`addedAt` DESC LIMIT 1) " +
                "WHERE `books`.`title` LIKE '% (AI)' AND `books`.`originId` IS NULL"

        val MIGRATION_11_12: Migration = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_11_12_ORIGIN_SQL)
                db.execSQL(MIGRATION_11_12_LINK_SQL)
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS lyrics")
                db.execSQL("DROP TABLE IF EXISTS songs")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE annotations ADD COLUMN bookmarkPosition TEXT")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS book_chat_turns (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    bookId TEXT NOT NULL, sessionId TEXT NOT NULL, question TEXT NOT NULL, answer TEXT,
                    FOREIGN KEY(bookId) REFERENCES books(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_book_chat_turns_bookId_sessionId ON book_chat_turns(bookId, sessionId)")
            }
        }

        internal const val MIGRATION_1_2_SQL =
            "CREATE TABLE IF NOT EXISTS `reading_sessions` (" +
                "`day` TEXT NOT NULL, `bookId` TEXT NOT NULL, `seconds` INTEGER NOT NULL, " +
                "PRIMARY KEY(`day`, `bookId`))"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_1_2_SQL)
            }
        }

        internal const val MIGRATION_2_3_SQL =
            "ALTER TABLE `books` ADD COLUMN `pinned` INTEGER NOT NULL DEFAULT 0"

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_2_3_SQL)
            }
        }

        internal const val LEGACY_OFFLINE_MODEL = "offline-mlkit"
        internal const val MIGRATION_3_4_SQL =
            "DELETE FROM `translations` WHERE `model` = '$LEGACY_OFFLINE_MODEL'"

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_3_4_SQL)
            }
        }

        internal const val MIGRATION_4_5_SQL =
            "ALTER TABLE `books` ADD COLUMN `format` TEXT NOT NULL DEFAULT 'epub'"

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_4_5_SQL)
            }
        }

        internal const val MIGRATION_5_6_TABLE_SQL =
            "CREATE TABLE IF NOT EXISTS `songs` (`id` TEXT NOT NULL, `uri` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `artist` TEXT, `durationMs` INTEGER NOT NULL, " +
                "`addedAt` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        internal const val MIGRATION_5_6_INDEX_SQL =
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_songs_uri` ON `songs` (`uri`)"

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_5_6_TABLE_SQL)
                db.execSQL(MIGRATION_5_6_INDEX_SQL)
            }
        }

        internal const val MIGRATION_6_7_SQL =
            "CREATE TABLE IF NOT EXISTS `lyrics` (`songId` TEXT NOT NULL, `origin` TEXT NOT NULL, " +
                "`text` TEXT NOT NULL, `translation` TEXT, `targetLang` TEXT, `model` TEXT, " +
                "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`songId`))"

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_6_7_SQL)
            }
        }

        internal const val MIGRATION_7_8_PIN_SQL =
            "ALTER TABLE `translations` ADD COLUMN `pinned` INTEGER NOT NULL DEFAULT 0"
        internal const val MIGRATION_7_8_GLOSSARY_TABLE_SQL =
            "CREATE TABLE IF NOT EXISTS `glossary` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`bookId` TEXT NOT NULL, `targetLang` TEXT NOT NULL, `source` TEXT NOT NULL, " +
                "`target` TEXT NOT NULL, `manual` INTEGER NOT NULL DEFAULT 0, " +
                "`seen` INTEGER NOT NULL DEFAULT 1, `updatedAt` INTEGER NOT NULL)"
        internal const val MIGRATION_7_8_GLOSSARY_INDEX_SQL =
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_glossary_bookId_targetLang_source` " +
                "ON `glossary` (`bookId`, `targetLang`, `source`)"

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_7_8_PIN_SQL)
                db.execSQL(MIGRATION_7_8_GLOSSARY_TABLE_SQL)
                db.execSQL(MIGRATION_7_8_GLOSSARY_INDEX_SQL)
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "tools123-reader.db")
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                )
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
