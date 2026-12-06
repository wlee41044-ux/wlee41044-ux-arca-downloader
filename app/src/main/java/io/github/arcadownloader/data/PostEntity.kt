package io.github.arcadownloader.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object PostStatus {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    /** 다 받았고 확인 화면에서 확인/저장 대기 */
    const val REVIEW = "REVIEW"
    /** 저장(갤러리/ZIP/드라이브) 중 */
    const val SAVING = "SAVING"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
}

/** 대기열 항목이자 완료 기록. status 로 구분한다. */
@Entity(tableName = "posts", indices = [Index("status")])
data class PostEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String? = null,
    val status: String = PostStatus.QUEUED,
    val total: Int = 0,
    val downloaded: Int = 0,
    val error: String? = null,
    /** 완료 알림/기록을 눌렀을 때 갤러리로 열 첫 파일의 content:// 주소 */
    val albumUri: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    /** 저장한 방식 (SaveMode.name). DB v2 에서 추가 */
    val saveMode: String? = null,
)
