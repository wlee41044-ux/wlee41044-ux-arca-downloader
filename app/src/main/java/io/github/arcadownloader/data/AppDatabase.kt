package io.github.arcadownloader.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * DB 스키마를 바꿀 때 규칙 (업데이트해도 기록이 남아 있어야 함):
 * 1. version 을 1 올리고
 * 2. [Migrations.ALL] 에 이전 버전 → 새 버전 Migration 을 추가하고
 * 3. 빌드하면 app/schemas/ 에 새 스키마 JSON 이 생기니 함께 커밋 (CI 가 확인함)
 * 4. MigrationTest 에 테스트 추가
 *
 * fallbackToDestructiveMigration 은 절대 쓰지 않는다 (마이그레이션이 없으면 앱이 바로 죽어서 개발 중에 알 수 있음).
 */
@Database(
    entities = [PostEntity::class, DriveAccount::class, ArchivePost::class, ArchiveImage::class, Category::class, Bookmark::class],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun postDao(): PostDao
    abstract fun accountDao(): AccountDao
    abstract fun archiveDao(): ArchiveDao
    abstract fun categoryDao(): CategoryDao
    abstract fun bookmarkDao(): BookmarkDao

    companion object {
        const val NAME = "arca-downloader.db"
        const val VERSION = 5

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .addMigrations(*Migrations.ALL)
                .build()
    }
}

object Migrations {
    /** v1 → v2: 저장 방식(갤러리/ZIP) 기록 */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE posts ADD COLUMN saveMode TEXT")
        }
    }

    /** v2 → v3: 드라이브 계정, 보관함(글/사진) 테이블 */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `drive_accounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`email` TEXT NOT NULL, `displayName` TEXT, `priority` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, " +
                    "`needsReauth` INTEGER NOT NULL, `usageBytes` INTEGER NOT NULL, `limitBytes` INTEGER, " +
                    "`quotaCheckedAt` INTEGER, `rootFolderId` TEXT)"
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_drive_accounts_email` ON `drive_accounts` (`email`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `archive_posts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`sourcePostId` INTEGER, `postUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT, " +
                    "`storage` TEXT NOT NULL, `state` TEXT NOT NULL, `accountId` INTEGER, `accountEmail` TEXT, " +
                    "`driveFolderId` TEXT, `driveZipFileId` TEXT, `location` TEXT, `imageCount` INTEGER NOT NULL, " +
                    "`totalBytes` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `lastViewedAt` INTEGER)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_archive_posts_sourcePostId` ON `archive_posts` (`sourcePostId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_archive_posts_accountId` ON `archive_posts` (`accountId`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `archive_images` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`archiveId` INTEGER NOT NULL, `idx` INTEGER NOT NULL, `fileName` TEXT NOT NULL, `driveFileId` TEXT, " +
                    "`thumbPath` TEXT, `size` INTEGER NOT NULL, `uploadedAt` INTEGER, `missing` INTEGER NOT NULL)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_archive_images_archiveId` ON `archive_images` (`archiveId`)")
        }
    }

    /** v3 → v4: 보관함 분류 */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)"
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_name` ON `categories` (`name`)")
            db.execSQL("ALTER TABLE archive_posts ADD COLUMN categoryId INTEGER")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_archive_posts_categoryId` ON `archive_posts` (`categoryId`)")
        }
    }

    /** v4 → v5: 책갈피 */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`archiveId` INTEGER NOT NULL, `page` INTEGER NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_archiveId` ON `bookmarks` (`archiveId`)")
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
}
