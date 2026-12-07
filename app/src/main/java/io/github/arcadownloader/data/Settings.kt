package io.github.arcadownloader.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.arcadownloader.core.FileNames
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** 저장 방식 (DataStore 에 name 으로 저장되므로 이름 바꾸지 말 것) */
enum class SaveMode(val label: String) {
    GALLERY("갤러리"),
    ZIP("ZIP"),
    DRIVE("구글 드라이브"),
    /** 사진 → 텔레그램 비공개 채널, 영상·기타 파일 → MEGA */
    CLOUD("텔레그램 + 메가"),
    ;

    companion object {
        /** 구글 드라이브 저장은 잠시 꺼 둠 (구글 클라우드 제한이 많아서). 코드는 남겨 둠 */
        const val DRIVE_ENABLED = false

        /** 화면에서 고를 수 있는 저장 방식 */
        val selectable: List<SaveMode> get() = entries.filter { it != DRIVE || DRIVE_ENABLED }
    }
}

/** 드라이브 업로드 형태 */
enum class DriveForm(val label: String) {
    FILES("사진 그대로"),
    ZIP("ZIP 하나로"),
}

data class Settings(
    val concurrency: Int = DEFAULT_CONCURRENCY,
    val rootFolder: String = DEFAULT_FOLDER,
    /** 확인 없이 바로 저장 (기본 저장 방식으로) */
    val autoSave: Boolean = false,
    val defaultSaveMode: SaveMode = SaveMode.GALLERY,
    val wifiOnly: Boolean = false,
    val driveForm: DriveForm = DriveForm.FILES,
    /** 계정을 넘길 때 남겨둘 여유 공간(MB) */
    val driveMarginMb: Int = DEFAULT_MARGIN_MB,
    /** 뷰어 임시 저장 용량(MB). 0 이면 글 화면을 나가면 바로 지움 */
    val viewCacheMb: Int = DEFAULT_VIEW_CACHE_MB,
) {
    companion object {
        const val DEFAULT_CONCURRENCY = 2
        const val DEFAULT_FOLDER = "ArcaDownloader"
        const val DEFAULT_MARGIN_MB = 500
        const val DEFAULT_VIEW_CACHE_MB = 300
        val VIEW_CACHE_CHOICES = listOf(0, 300, 1024)
    }
}

/**
 * 텔레그램 봇 + MEGA 연결 정보. 앱 전용 저장소(DataStore)에만 보관하고 로그에 남기지 않는다.
 * MEGA 는 비밀번호를 저장하지 않고 로그인 세션(sid)과 마스터 키만 보관.
 */
data class CloudConfig(
    val telegramToken: String? = null,
    val telegramChatId: Long? = null,
    val telegramChatTitle: String? = null,
    val megaEmail: String? = null,
    val megaSid: String? = null,
    /** base64 */
    val megaMasterKey: String? = null,
    val megaUser: String? = null,
    /** MEGA 의 "아카 다운로더" 폴더 핸들 (없으면 다음 업로드 때 찾거나 만듦) */
    val megaRoot: String? = null,
) {
    val telegramReady get() = !telegramToken.isNullOrBlank() && telegramChatId != null
    val megaReady get() = !megaSid.isNullOrBlank() && !megaMasterKey.isNullOrBlank()

    override fun toString() = "CloudConfig(telegram=$telegramReady, mega=$megaReady)"
}

private val Context.dataStore by preferencesDataStore(name = "settings")

/**
 * 설정 저장소. 업데이트 후에도 설정이 유지되도록 **키 이름은 절대 바꾸지 않는다** (새 설정은 새 키로 추가만).
 */
class SettingsRepository(private val context: Context) {
    private val keyConcurrency = intPreferencesKey("concurrency")
    private val keyFolder = stringPreferencesKey("root_folder")
    private val keyLastUpdateCheck = longPreferencesKey("last_update_check")
    private val keyNotifiedUpdate = intPreferencesKey("notified_update_build")
    private val keyDeviceToken = stringPreferencesKey("device_token")
    private val keyAutoSave = booleanPreferencesKey("auto_save")
    private val keyDefaultSaveMode = stringPreferencesKey("default_save_mode")
    private val keyWifiOnly = booleanPreferencesKey("wifi_only")
    private val keyDriveForm = stringPreferencesKey("drive_form")
    private val keyDriveMargin = intPreferencesKey("drive_margin_mb")
    private val keyViewCache = intPreferencesKey("view_cache_mb")
    private val keyTgToken = stringPreferencesKey("telegram_token")
    private val keyTgChat = longPreferencesKey("telegram_chat_id")
    private val keyTgChatTitle = stringPreferencesKey("telegram_chat_title")
    private val keyMegaEmail = stringPreferencesKey("mega_email")
    private val keyMegaSid = stringPreferencesKey("mega_session")
    private val keyMegaMaster = stringPreferencesKey("mega_master_key")
    private val keyMegaUser = stringPreferencesKey("mega_user")
    private val keyMegaRoot = stringPreferencesKey("mega_root")
    private val keyMigrateUrls = androidx.datastore.preferences.core.stringSetPreferencesKey("migrate_urls")

    /** 드라이브 → 텔레그램 + 메가로 옮기려고 원본 글에서 다시 받는 주소들 */
    suspend fun migrateUrls(): Set<String> = context.dataStore.data.first()[keyMigrateUrls] ?: emptySet()

    suspend fun addMigrateUrls(urls: Collection<String>) {
        context.dataStore.edit { it[keyMigrateUrls] = (it[keyMigrateUrls] ?: emptySet()) + urls }
    }

    suspend fun removeMigrateUrl(url: String) {
        context.dataStore.edit { it[keyMigrateUrls] = (it[keyMigrateUrls] ?: emptySet()) - url }
    }

    val cloud: Flow<CloudConfig> = context.dataStore.data.map { p ->
        CloudConfig(
            telegramToken = p[keyTgToken],
            telegramChatId = p[keyTgChat],
            telegramChatTitle = p[keyTgChatTitle],
            megaEmail = p[keyMegaEmail],
            megaSid = p[keyMegaSid],
            megaMasterKey = p[keyMegaMaster],
            megaUser = p[keyMegaUser],
            megaRoot = p[keyMegaRoot],
        )
    }

    suspend fun cloudConfig(): CloudConfig = cloud.first()

    suspend fun setTelegram(token: String, chatId: Long, title: String) {
        context.dataStore.edit { it[keyTgToken] = token; it[keyTgChat] = chatId; it[keyTgChatTitle] = title }
    }

    suspend fun clearTelegram() {
        context.dataStore.edit { it.remove(keyTgToken); it.remove(keyTgChat); it.remove(keyTgChatTitle) }
    }

    suspend fun setMega(email: String, sid: String, masterKey: String, user: String) {
        context.dataStore.edit {
            it[keyMegaEmail] = email; it[keyMegaSid] = sid; it[keyMegaMaster] = masterKey; it[keyMegaUser] = user
            it.remove(keyMegaRoot)
        }
    }

    suspend fun setMegaRoot(handle: String?) {
        context.dataStore.edit { if (handle == null) it.remove(keyMegaRoot) else it[keyMegaRoot] = handle }
    }

    /** 로그아웃 (이메일은 다음 로그인 칸에 채워 두려고 남김) */
    suspend fun clearMega() {
        context.dataStore.edit { it.remove(keyMegaSid); it.remove(keyMegaMaster); it.remove(keyMegaUser); it.remove(keyMegaRoot) }
    }

    val settings: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(
            concurrency = (p[keyConcurrency] ?: Settings.DEFAULT_CONCURRENCY).coerceIn(1, 4),
            rootFolder = FileNames.sanitize(p[keyFolder]) ?: Settings.DEFAULT_FOLDER,
            autoSave = p[keyAutoSave] ?: false,
            defaultSaveMode = SaveMode.selectable.firstOrNull { it.name == p[keyDefaultSaveMode] } ?: SaveMode.GALLERY,
            wifiOnly = p[keyWifiOnly] ?: false,
            driveForm = DriveForm.entries.firstOrNull { it.name == p[keyDriveForm] } ?: DriveForm.FILES,
            driveMarginMb = (p[keyDriveMargin] ?: Settings.DEFAULT_MARGIN_MB).coerceIn(0, 100_000),
            viewCacheMb = (p[keyViewCache] ?: Settings.DEFAULT_VIEW_CACHE_MB).coerceIn(0, 100_000),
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

    suspend fun setAutoSave(value: Boolean) {
        context.dataStore.edit { it[keyAutoSave] = value }
    }

    suspend fun setDefaultSaveMode(mode: SaveMode) {
        context.dataStore.edit { it[keyDefaultSaveMode] = mode.name }
    }

    suspend fun setWifiOnly(value: Boolean) {
        context.dataStore.edit { it[keyWifiOnly] = value }
    }

    suspend fun setDriveForm(form: DriveForm) {
        context.dataStore.edit { it[keyDriveForm] = form.name }
    }

    suspend fun setDriveMarginMb(mb: Int) {
        context.dataStore.edit { it[keyDriveMargin] = mb.coerceIn(0, 100_000) }
    }

    suspend fun setViewCacheMb(mb: Int) {
        context.dataStore.edit { it[keyViewCache] = mb.coerceIn(0, 100_000) }
    }

    suspend fun lastUpdateCheck(): Long = context.dataStore.data.first()[keyLastUpdateCheck] ?: 0L

    suspend fun setLastUpdateCheck(time: Long) {
        context.dataStore.edit { it[keyLastUpdateCheck] = time }
    }

    /** 같은 새 버전 알림을 매일 반복하지 않게, 마지막으로 알린 빌드 번호 */
    suspend fun notifiedUpdateBuild(): Int = context.dataStore.data.first()[keyNotifiedUpdate] ?: 0

    suspend fun setNotifiedUpdateBuild(build: Int) {
        context.dataStore.edit { it[keyNotifiedUpdate] = build }
    }

    /** 아카라이브 앱 API 용 X-Device-Token. 처음 한 번 만들어 저장하고 계속 사용 */
    suspend fun deviceToken(): String {
        context.dataStore.data.first()[keyDeviceToken]?.let { return it }
        var token = ""
        context.dataStore.edit { p ->
            token = p[keyDeviceToken] ?: io.github.arcadownloader.core.ArcaApi.newDeviceToken().also { p[keyDeviceToken] = it }
        }
        return token
    }
}
