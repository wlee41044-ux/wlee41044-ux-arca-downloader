package io.github.arcadownloader

import android.app.Application
import android.content.Context
import io.github.arcadownloader.data.AppDatabase
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.data.SettingsRepository
import io.github.arcadownloader.download.DownloadService
import io.github.arcadownloader.download.Http
import io.github.arcadownloader.download.Notifications

class ArcaApp : Application() {
    val database by lazy { AppDatabase.create(this) }
    val settings by lazy { SettingsRepository(this) }
    val http by lazy { Http.createClient() }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
    }

    /** 대기열에 추가. 이미 대기 중인 같은 주소면 추가하지 않고 false. */
    suspend fun enqueue(url: String): Boolean {
        val dao = database.postDao()
        if (dao.countActiveWithUrl(url) > 0) return false
        dao.insert(PostEntity(url = url))
        DownloadService.start(this)
        return true
    }

    companion object {
        fun from(context: Context): ArcaApp = context.applicationContext as ArcaApp
    }
}
