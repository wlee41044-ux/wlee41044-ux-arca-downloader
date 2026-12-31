package io.github.arcadownloader.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 연결한 구글 드라이브 계정. priority 가 작을수록 먼저 사용 */
@Entity(tableName = "drive_accounts", indices = [Index(value = ["email"], unique = true)])
data class DriveAccount(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val email: String,
    val displayName: String? = null,
    val priority: Int,
    /** "사용 안 함" 이면 false */
    val enabled: Boolean = true,
    /** 로그인 만료/연결 끊김 → 다시 로그인 필요 */
    val needsReauth: Boolean = false,
    val usageBytes: Long = 0,
    /** 전체 용량 (무제한이면 null) */
    val limitBytes: Long? = null,
    val quotaCheckedAt: Long? = null,
    /** 이 계정의 "아카 다운로더" 폴더 ID */
    val rootFolderId: String? = null,
)

object ArchiveStorage {
    const val GALLERY = "GALLERY"
    const val ZIP = "ZIP"
    const val DRIVE_FILES = "DRIVE_FILES"
    const val DRIVE_ZIP = "DRIVE_ZIP"
    /** 사진은 텔레그램, 영상·기타는 MEGA */
    const val CLOUD = "CLOUD"

    fun isDrive(storage: String) = storage == DRIVE_FILES || storage == DRIVE_ZIP
}

object ArchiveState {
    const val UPLOADING = "UPLOADING"
    const val DONE = "DONE"
}

/** 보관함의 글 하나 (드라이브 또는 기기 저장) */
@Entity(tableName = "archive_posts", indices = [Index("sourcePostId"), Index("accountId"), Index("categoryId")])
data class ArchivePost(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 대기열(posts) 의 글 ID */
    val sourcePostId: Long?,
    val postUrl: String,
    val title: String,
    /** URL 의 /b/<채널>/ */
    val channel: String?,
    /** ArchiveStorage */
    val storage: String,
    /** ArchiveState */
    val state: String,
    val accountId: Long? = null,
    val accountEmail: String? = null,
    val driveFolderId: String? = null,
    /** 드라이브에 ZIP 하나로 올렸을 때 그 파일 ID */
    val driveZipFileId: String? = null,
    /** 기기 저장 위치 (content:// 또는 경로 설명) */
    val location: String? = null,
    val imageCount: Int,
    val totalBytes: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val lastViewedAt: Long? = null,
    /** 사용자가 만든 분류 (null = 미분류) — v4 */
    val categoryId: Long? = null,
)

/** 사용자가 만든 보관함 분류 — v4 */
/** 책갈피: 보관함 글의 한 쪽(사진 idx)에 이름 붙여 꽂음. DB v5 */
@Entity(tableName = "bookmarks", indices = [Index("archiveId")])
data class Bookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val archiveId: Long,
    /** ArchiveImage.idx */
    val page: Int,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE archiveId = :archiveId ORDER BY page, id")
    fun observe(archiveId: Long): Flow<List<Bookmark>>

    @Insert
    suspend fun insert(bookmark: Bookmark): Long

    @Query("UPDATE bookmarks SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM bookmarks WHERE archiveId = :archiveId AND page IN (:pages)")
    suspend fun deleteAt(archiveId: Long, pages: List<Int>)

    @Query("DELETE FROM bookmarks WHERE archiveId = :archiveId")
    suspend fun deleteFor(archiveId: Long)

    /** 책 나누기: 옮긴 쪽의 책갈피도 같이 */
    @Query("UPDATE bookmarks SET archiveId = :to WHERE archiveId = :from AND page IN (:pages)")
    suspend fun moveTo(from: Long, to: Long, pages: List<Int>)

    @Query("SELECT * FROM bookmarks WHERE archiveId = :archiveId ORDER BY page, id")
    suspend fun list(archiveId: Long): List<Bookmark>
}

@Entity(tableName = "categories", indices = [Index(value = ["name"], unique = true)])
data class Category(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<Category>>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun get(id: Long): Category?

    @Query("SELECT * FROM categories WHERE name = :name")
    suspend fun byName(name: String): Category?

    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    suspend fun all(): List<Category>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM categories")
    suspend fun maxSort(): Int

    @Insert
    suspend fun insert(category: Category): Long

    @Query("UPDATE categories SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun delete(id: Long)
}

/** 보관함 글의 사진 하나 */
@Entity(tableName = "archive_images", indices = [Index("archiveId")])
data class ArchiveImage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val archiveId: Long,
    /** 순서 (1부터) */
    val idx: Int,
    val fileName: String,
    val driveFileId: String? = null,
    /** 앱 내부 썸네일 파일 경로 */
    val thumbPath: String? = null,
    val size: Long,
    val uploadedAt: Long? = null,
    /** 새로고침 때 드라이브에서 지워진 것으로 확인됨 */
    val missing: Boolean = false,
)

@Dao
interface AccountDao {
    @Query("SELECT * FROM drive_accounts ORDER BY priority, id")
    fun observeAll(): Flow<List<DriveAccount>>

    @Query("SELECT * FROM drive_accounts ORDER BY priority, id")
    suspend fun all(): List<DriveAccount>

    @Query("SELECT * FROM drive_accounts WHERE enabled = 1 ORDER BY priority, id")
    suspend fun enabled(): List<DriveAccount>

    @Query("SELECT * FROM drive_accounts WHERE id = :id")
    suspend fun get(id: Long): DriveAccount?

    @Query("SELECT * FROM drive_accounts WHERE email = :email")
    suspend fun byEmail(email: String): DriveAccount?

    @Query("SELECT COALESCE(MAX(priority), -1) FROM drive_accounts")
    suspend fun maxPriority(): Int

    @Insert
    suspend fun insert(account: DriveAccount): Long

    @Update
    suspend fun update(account: DriveAccount)

    @Update
    suspend fun updateAll(accounts: List<DriveAccount>)

    @Query("UPDATE drive_accounts SET needsReauth = :value WHERE id = :id")
    suspend fun setNeedsReauth(id: Long, value: Boolean)

    @Query("UPDATE drive_accounts SET usageBytes = :usage, limitBytes = :limit, quotaCheckedAt = :at WHERE id = :id")
    suspend fun setQuota(id: Long, usage: Long, limit: Long?, at: Long = System.currentTimeMillis())

    @Query("UPDATE drive_accounts SET rootFolderId = :folderId WHERE id = :id")
    suspend fun setRootFolder(id: Long, folderId: String?)

    @Query("DELETE FROM drive_accounts WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ArchiveDao {
    @Query("SELECT * FROM archive_posts WHERE state = 'DONE' ORDER BY createdAt DESC")
    fun observeDone(): Flow<List<ArchivePost>>

    @Query("SELECT * FROM archive_posts WHERE id = :id")
    fun observe(id: Long): Flow<ArchivePost?>

    @Query("SELECT * FROM archive_posts WHERE id = :id")
    suspend fun get(id: Long): ArchivePost?

    @Query("SELECT * FROM archive_posts WHERE sourcePostId = :postId AND state = 'UPLOADING' ORDER BY id DESC LIMIT 1")
    suspend fun findUploading(postId: Long): ArchivePost?

    /** 같은 원본 주소의 드라이브 기록 (옮기기 끝나면 지움) */
    @Query("SELECT * FROM archive_posts WHERE postUrl = :url AND storage IN ('DRIVE_FILES', 'DRIVE_ZIP') ORDER BY createdAt")
    suspend fun driveByUrl(url: String): List<ArchivePost>

    /** 텔레그램(+메가)에 다 올린 책들 (텔레그램 백업용) */
    @Query("SELECT * FROM archive_posts WHERE storage = 'CLOUD' AND state = 'DONE' ORDER BY createdAt")
    suspend fun cloudPosts(): List<ArchivePost>

    @Insert
    suspend fun insert(post: ArchivePost): Long

    @Update
    suspend fun update(post: ArchivePost)

    @Query("UPDATE archive_posts SET state = :state WHERE id = :id")
    suspend fun setState(id: Long, state: String)

    @Query("UPDATE archive_posts SET driveZipFileId = :fileId WHERE id = :id")
    suspend fun setZipFile(id: Long, fileId: String)

    @Query("UPDATE archive_posts SET lastViewedAt = :at WHERE id = :id")
    suspend fun touch(id: Long, at: Long = System.currentTimeMillis())

    @Query("DELETE FROM archive_posts WHERE id = :id")
    suspend fun deletePost(id: Long)

    @Query("UPDATE archive_posts SET title = :title WHERE id = :id")
    suspend fun setTitle(id: Long, title: String)

    @Query("UPDATE archive_posts SET location = :location WHERE id = :id")
    suspend fun setLocation(id: Long, location: String?)

    @Query("UPDATE archive_posts SET accountEmail = :email WHERE id = :id")
    suspend fun setAccountEmail(id: Long, email: String?)

    @Query("UPDATE archive_posts SET driveFolderId = :folderId WHERE id = :id")
    suspend fun setFolder(id: Long, folderId: String?)

    @Query("UPDATE archive_posts SET categoryId = :categoryId WHERE id = :id")
    suspend fun setCategory(id: Long, categoryId: Long?)

    @Query("SELECT * FROM archive_posts WHERE categoryId = :categoryId")
    suspend fun inCategory(categoryId: Long): List<ArchivePost>

    @Insert
    suspend fun insertImages(images: List<ArchiveImage>)

    @Query("SELECT * FROM archive_images WHERE archiveId = :archiveId ORDER BY idx")
    suspend fun images(archiveId: Long): List<ArchiveImage>

    @Query("SELECT * FROM archive_images WHERE archiveId = :archiveId ORDER BY idx")
    fun observeImages(archiveId: Long): Flow<List<ArchiveImage>>

    /** 보관함 목록용: 글마다 첫 장 썸네일 */
    @Query("SELECT * FROM archive_images WHERE idx = (SELECT MIN(i2.idx) FROM archive_images i2 WHERE i2.archiveId = archive_images.archiveId)")
    fun observeFirstImages(): Flow<List<ArchiveImage>>

    @Query("UPDATE archive_images SET driveFileId = :fileId, uploadedAt = :at WHERE id = :id")
    suspend fun setUploaded(id: Long, fileId: String, at: Long = System.currentTimeMillis())

    @Query("DELETE FROM archive_images WHERE id IN (:ids)")
    suspend fun deleteImageRows(ids: List<Long>)

    @Query("UPDATE archive_posts SET imageCount = :count, totalBytes = :bytes WHERE id = :id")
    suspend fun setCounts(id: Long, count: Int, bytes: Long)

    /** 쪽 파일을 다른 것으로 바꿈 (번역본을 텔레그램에 올려 원본 대신 쓰기 / 되돌리기) */
    @Query("UPDATE archive_images SET driveFileId = :ref, size = :size, missing = 0 WHERE id = :id")
    suspend fun replaceFile(id: Long, ref: String, size: Long)

    @Query("UPDATE archive_images SET thumbPath = :path WHERE id = :id")
    suspend fun setThumb(id: Long, path: String)

    @Query("UPDATE archive_images SET missing = :missing WHERE id = :id")
    suspend fun setMissing(id: Long, missing: Boolean)

    @Query("DELETE FROM archive_images WHERE archiveId = :archiveId")
    suspend fun deleteImages(archiveId: Long)

    /** 책 나누기: 쪽들을 다른 책으로 옮김 (쪽 순서 idx 는 그대로) */
    @Query("UPDATE archive_images SET archiveId = :to WHERE id IN (:ids)")
    suspend fun moveImages(ids: List<Long>, to: Long)
}
