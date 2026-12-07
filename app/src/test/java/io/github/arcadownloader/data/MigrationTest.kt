package io.github.arcadownloader.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 업데이트해도 기록이 남는지 확인: 예전 버전 스키마로 DB 를 만들고 데이터를 넣은 뒤,
 * 현재 앱 코드(모든 Migration 포함)로 열어서 데이터가 그대로인지 본다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {
    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun version1DataSurvivesToLatest() {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                "INSERT INTO posts (id, url, title, status, total, downloaded, error, albumUri, createdAt, finishedAt) " +
                    "VALUES (1, 'https://arca.live/b/test/1', '제목', 'DONE', 10, 9, '1장 실패', 'content://x', 100, 200)"
            )
            close()
        }
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*Migrations.ALL)
            .allowMainThreadQueries()
            .build()
        val history = runBlocking { db.postDao().allForTest() }
        assertEquals(1, history.size)
        assertEquals("제목", history[0].title)
        assertEquals(9, history[0].downloaded)
        db.close()
    }

    @Test
    fun version3ArchiveSurvivesToLatest() {
        helper.createDatabase(dbName + "3", 3).apply {
            execSQL(
                "INSERT INTO archive_posts (id, sourcePostId, postUrl, title, channel, storage, state, imageCount, totalBytes, createdAt) " +
                    "VALUES (5, 1, 'https://arca.live/b/ch/1', '보관 글', 'ch', 'DRIVE_FILES', 'DONE', 3, 300, 100)"
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName + "3", AppDatabase.VERSION, true, *Migrations.ALL)
        db.query("SELECT title, categoryId FROM archive_posts WHERE id = 5").use { c ->
            assertEquals(true, c.moveToFirst())
            assertEquals("보관 글", c.getString(0))
            assertEquals(true, c.isNull(1))
        }
        db.close()
    }

    @Test
    fun version4CategoriesSurviveAndBookmarksWork() {
        helper.createDatabase(dbName + "4", 4).apply {
            execSQL("INSERT INTO categories (id, name, sortOrder, createdAt) VALUES (2, '만화', 0, 100)")
            execSQL(
                "INSERT INTO archive_posts (id, sourcePostId, postUrl, title, channel, storage, state, imageCount, totalBytes, createdAt, categoryId) " +
                    "VALUES (7, 1, 'https://arca.live/b/ch/2', '책', 'ch', 'CLOUD', 'DONE', 5, 500, 100, 2)"
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName + "4", AppDatabase.VERSION, true, *Migrations.ALL)
        db.query("SELECT title, categoryId FROM archive_posts WHERE id = 7").use { c ->
            assertEquals(true, c.moveToFirst())
            assertEquals("책", c.getString(0))
            assertEquals(2L, c.getLong(1))
        }
        db.execSQL("INSERT INTO bookmarks (archiveId, page, name, createdAt) VALUES (7, 3, '여기까지', 200)")
        db.query("SELECT name, page FROM bookmarks WHERE archiveId = 7").use { c ->
            assertEquals(true, c.moveToFirst())
            assertEquals("여기까지", c.getString(0))
            assertEquals(3, c.getInt(1))
        }
        db.close()
    }

    @Test
    fun allMigrationsValidateAgainstExportedSchemas() {
        helper.createDatabase(dbName + "2", 1).close()
        helper.runMigrationsAndValidate(dbName + "2", AppDatabase.VERSION, true, *Migrations.ALL).close()
    }
}
