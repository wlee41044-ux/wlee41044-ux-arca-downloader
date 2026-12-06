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
    fun allMigrationsValidateAgainstExportedSchemas() {
        helper.createDatabase(dbName + "2", 1).close()
        val latest = AppDatabase::class.java.getAnnotation(androidx.room.Database::class.java)!!.version
        helper.runMigrationsAndValidate(dbName + "2", latest, true, *Migrations.ALL).close()
    }
}
