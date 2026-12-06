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
@Database(entities = [PostEntity::class], version = AppDatabase.VERSION, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun postDao(): PostDao

    companion object {
        const val NAME = "arca-downloader.db"
        const val VERSION = 2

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

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2)
}
