package io.github.arcadownloader.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PostDao {
    @Insert
    suspend fun insert(post: PostEntity): Long

    /** 진행 중 + 대기 중 (진행 중인 것이 맨 앞) */
    @Query("SELECT * FROM posts WHERE status IN ('QUEUED','RUNNING') ORDER BY CASE status WHEN 'RUNNING' THEN 0 ELSE 1 END, id")
    fun observeActive(): Flow<List<PostEntity>>

    @Query("SELECT * FROM posts WHERE status IN ('DONE','FAILED') ORDER BY finishedAt DESC LIMIT 100")
    fun observeHistory(): Flow<List<PostEntity>>

    /** 확인 대기 + 저장 중 */
    @Query("SELECT * FROM posts WHERE status IN ('REVIEW','SAVING') ORDER BY id")
    fun observeReview(): Flow<List<PostEntity>>

    @Query("SELECT * FROM posts WHERE id = :id")
    suspend fun get(id: Long): PostEntity?

    @Query("SELECT * FROM posts WHERE status = 'REVIEW' AND url = :url ORDER BY id DESC LIMIT 1")
    suspend fun findReviewByUrl(url: String): PostEntity?

    @Query("UPDATE posts SET status = :status, error = :error WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, error: String? = null)

    @Query("UPDATE posts SET status = 'REVIEW', downloaded = :downloaded, total = :total, error = :error WHERE id = :id")
    suspend fun markReview(id: Long, downloaded: Int, total: Int, error: String?)

    @Query("SELECT * FROM posts WHERE id = :id")
    fun observeById(id: Long): Flow<PostEntity?>

    @Query("SELECT * FROM posts WHERE status = 'QUEUED' ORDER BY id LIMIT 1")
    suspend fun nextQueued(): PostEntity?

    /** 아카·트위터 등 (사이트에서 받기 빼고) — 하나씩 차례로 */
    @Query("SELECT * FROM posts WHERE status = 'QUEUED' AND url NOT LIKE 'upload:site:%' ORDER BY id LIMIT 1")
    suspend fun nextQueuedMain(): PostEntity?

    /** 사이트에서 받기 — 위와 따로, 동시에 */
    @Query("SELECT * FROM posts WHERE status = 'QUEUED' AND url LIKE 'upload:site:%' ORDER BY id LIMIT 1")
    suspend fun nextQueuedSite(): PostEntity?

    @Query("SELECT COUNT(*) FROM posts WHERE status IN ('QUEUED','RUNNING')")
    suspend fun countActive(): Int

    @Query("SELECT COUNT(*) FROM posts WHERE status = 'QUEUED'")
    fun observeQueuedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM posts WHERE status IN ('QUEUED','RUNNING') AND url = :url")
    suspend fun countActiveWithUrl(url: String): Int

    @Query("SELECT COUNT(*) FROM posts WHERE url = :url AND status != 'FAILED'")
    suspend fun countNotFailedWithUrl(url: String): Int

    /** 앱이 강제 종료됐다면 RUNNING 으로 남은 것을 다시 대기로 */
    @Query("UPDATE posts SET status = 'QUEUED' WHERE status = 'RUNNING'")
    suspend fun resetRunning()

    @Query("UPDATE posts SET status = 'RUNNING' WHERE id = :id")
    suspend fun markRunning(id: Long)

    @Query("UPDATE posts SET title = :title, total = :total WHERE id = :id")
    suspend fun updateMeta(id: Long, title: String?, total: Int)

    @Query("UPDATE posts SET downloaded = :downloaded WHERE id = :id")
    suspend fun updateDownloaded(id: Long, downloaded: Int)

    @Query(
        "UPDATE posts SET status = :status, downloaded = :downloaded, total = :total, error = :error, " +
            "albumUri = :albumUri, finishedAt = :finishedAt WHERE id = :id"
    )
    suspend fun finish(
        id: Long,
        status: String,
        downloaded: Int,
        total: Int,
        error: String?,
        albumUri: String?,
        finishedAt: Long = System.currentTimeMillis(),
    )

    @Query("UPDATE posts SET saveMode = :mode WHERE id = :id")
    suspend fun setSaveMode(id: Long, mode: String)

    @Query("DELETE FROM posts WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM posts WHERE status IN ('DONE','FAILED')")
    suspend fun clearHistory()

    @Query("SELECT * FROM posts ORDER BY id")
    suspend fun allForTest(): List<PostEntity>
}
