package io.github.arcadownloader.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.arcadownloader.core.FileNames
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class Settings(
    val concurrency: Int = DEFAULT_CONCURRENCY,
    val rootFolder: String = DEFAULT_FOLDER,
) {
    companion object {
        const val DEFAULT_CONCURRENCY = 2
        const val DEFAULT_FOLDER = "ArcaDownloader"
    }
}

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private val keyConcurrency = intPreferencesKey("concurrency")
    private val keyFolder = stringPreferencesKey("root_folder")

    val settings: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(
            concurrency = (p[keyConcurrency] ?: Settings.DEFAULT_CONCURRENCY).coerceIn(1, 4),
            rootFolder = FileNames.sanitize(p[keyFolder]) ?: Settings.DEFAULT_FOLDER,
        )
    }

    suspend fun current(): Settings = settings.first()

    suspend fun setConcurrency(value: Int) {
        context.dataStore.edit { it[keyConcurrency] = value.coerceIn(1, 4) }
    }

    suspend fun setRootFolder(value: String) {
        val clean = FileNames.sanitize(value) ?: Settings.DEFAULT_FOLDER
        context.dataStore.edit { it[keyFolder] = clean }
    }
}
