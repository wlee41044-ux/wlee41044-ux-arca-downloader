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
    /** 보관함을 책장 모양으로 보기 (끄면 목록) */
    val archiveShelf: Boolean = true,
    /** 책 읽기 돋보기(꾹 누르면 확대) 지름(dp) */
    val loupeDp: Int = DEFAULT_LOUPE_DP,
) {
    companion object {
        const val DEFAULT_CONCURRENCY = 2
        const val DEFAULT_LOUPE_DP = 170
        const val MIN_LOUPE_DP = 100
        const val MAX_LOUPE_DP = 300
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
    /** 마지막으로 로그인한 메가 이메일 (입력 칸 채우기용) */
    val megaEmail: String? = null,
    /** 메가 계정들 (위에서부터 먼저 씀, 가득 차면 다음 계정) */
    val megaAccounts: List<MegaAccount> = emptyList(),
) {
    val telegramReady get() = !telegramToken.isNullOrBlank() && telegramChatId != null
    val megaReady get() = megaAccounts.isNotEmpty()

    override fun toString() = "CloudConfig(telegram=$telegramReady, mega=$megaReady)"
}

/** 메가 계정 하나: 로그인 세션만 (비밀번호 없음) */
data class MegaAccount(
    val email: String,
    val sid: String,
    /** base64 */
    val masterKey: String,
    val user: String,
    /** "아카 다운로더" 폴더 핸들 */
    val root: String? = null,
    val usedBytes: Long = 0,
    val totalBytes: Long = 0,
    val checkedAt: Long = 0,
) {
    override fun toString() = "MegaAccount($email)"

    fun toJson(): kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.buildJsonObject {
        put("email", kotlinx.serialization.json.JsonPrimitive(email))
        put("sid", kotlinx.serialization.json.JsonPrimitive(sid))
        put("key", kotlinx.serialization.json.JsonPrimitive(masterKey))
        put("user", kotlinx.serialization.json.JsonPrimitive(user))
        root?.let { put("root", kotlinx.serialization.json.JsonPrimitive(it)) }
        put("used", kotlinx.serialization.json.JsonPrimitive(usedBytes))
        put("total", kotlinx.serialization.json.JsonPrimitive(totalBytes))
        put("at", kotlinx.serialization.json.JsonPrimitive(checkedAt))
    }

    companion object {
        fun listToJson(list: List<MegaAccount>): String =
            kotlinx.serialization.json.JsonArray(list.map { it.toJson() }).toString()

        fun listFromJson(text: String?): List<MegaAccount> = runCatching {
            val arr = kotlinx.serialization.json.Json.parseToJsonElement(text ?: return emptyList()) as kotlinx.serialization.json.JsonArray
            arr.mapNotNull { e ->
                val o = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
                fun num(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                MegaAccount(
                    email = str("email") ?: return@mapNotNull null,
                    sid = str("sid") ?: return@mapNotNull null,
                    masterKey = str("key") ?: return@mapNotNull null,
                    user = str("user") ?: "",
                    root = str("root"),
                    usedBytes = num("used"),
                    totalBytes = num("total"),
                    checkedAt = num("at"),
                )
            }
        }.getOrDefault(emptyList())
    }
}

private val Context.dataStore by preferencesDataStore(name = "settings")

/** 자동 역식 설정. 키는 앱 전용 저장소에만 두고 로그·toString 에 안 찍음 */
data class AutoTrConfig(
    val deeplKey: String = "",
    val azureKey: String = "",
    val azureRegion: String = "",
    val geminiKey: String = "",
    /** 그림 위 글자(효과음)도 지우고 번역 */
    val artText: Boolean = false,
    /** true = 둥근 글꼴(주아), false = 굵은 고딕(나눔고딕) */
    val roundFont: Boolean = false,
) {
    override fun toString() = "AutoTrConfig(deepl=${deeplKey.isNotBlank()}, azure=${azureKey.isNotBlank()}, gemini=${geminiKey.isNotBlank()})"
}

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
    private val keyArchiveShelf = booleanPreferencesKey("archive_shelf")
    // 예전 API 역식(0.0.71~0.0.79)이 쓰던 키들. API 역식을 없애서 앱을 켤 때 지움 (키 이름은 그대로 둠)
    private val oldAiKeys = listOf(
        "gemini_api_key", "gemini_model", "mistral_api_key", "openrouter_api_key", "openrouter_model",
        "tr_provider", "local_ai_url", "local_ai_model",
    ).map { stringPreferencesKey(it) }
    // 자동 역식(폰에서) — 예전 API 역식 키와 이름이 겹치지 않게 auto_tr_ 로 시작
    private val keyAtDeepl = stringPreferencesKey("auto_tr_deepl_key")
    private val keyAtAzure = stringPreferencesKey("auto_tr_azure_key")
    private val keyAtAzureRegion = stringPreferencesKey("auto_tr_azure_region")
    private val keyAtGemini = stringPreferencesKey("auto_tr_gemini_key")
    private val keyAtArt = booleanPreferencesKey("auto_tr_art_text")
    private val keyAtRound = booleanPreferencesKey("auto_tr_round_font")

    val autoTr: Flow<AutoTrConfig> = context.dataStore.data.map { p ->
        AutoTrConfig(
            p[keyAtDeepl].orEmpty(), p[keyAtAzure].orEmpty(), p[keyAtAzureRegion].orEmpty(), p[keyAtGemini].orEmpty(),
            p[keyAtArt] ?: false, p[keyAtRound] ?: false,
        )
    }

    suspend fun setAutoTr(c: AutoTrConfig) {
        context.dataStore.edit {
            it[keyAtDeepl] = c.deeplKey.trim(); it[keyAtAzure] = c.azureKey.trim(); it[keyAtAzureRegion] = c.azureRegion.trim()
            it[keyAtGemini] = c.geminiKey.trim(); it[keyAtArt] = c.artText; it[keyAtRound] = c.roundFont
        }
    }

    private val keyLoupe = intPreferencesKey("reader_loupe_dp")
    private val keyTgToken = stringPreferencesKey("telegram_token")
    private val keyTgChat = longPreferencesKey("telegram_chat_id")
    private val keyTgChatTitle = stringPreferencesKey("telegram_chat_title")
    private val keyMegaEmail = stringPreferencesKey("mega_email")
    private val keyMegaSid = stringPreferencesKey("mega_session")
    private val keyMegaMaster = stringPreferencesKey("mega_master_key")
    private val keyMegaUser = stringPreferencesKey("mega_user")
    private val keyMegaRoot = stringPreferencesKey("mega_root")
    /** 여러 메가 계정 (JSON). 예전 한 계정 키(mega_session 등)는 처음 읽을 때 이리로 옮김 */
    private val keyMegaAccounts = stringPreferencesKey("mega_accounts")

    private fun readMegaAccounts(p: androidx.datastore.preferences.core.Preferences): List<MegaAccount> {
        p[keyMegaAccounts]?.let { return MegaAccount.listFromJson(it) }
        val sid = p[keyMegaSid]
        val key = p[keyMegaMaster]
        val email = p[keyMegaEmail]
        return if (sid != null && key != null && email != null) listOf(MegaAccount(email, sid, key, p[keyMegaUser] ?: "", p[keyMegaRoot])) else emptyList()
    }

    private suspend fun editMega(change: (List<MegaAccount>) -> List<MegaAccount>) {
        context.dataStore.edit { p ->
            p[keyMegaAccounts] = MegaAccount.listToJson(change(readMegaAccounts(p)))
            p.remove(keyMegaSid); p.remove(keyMegaMaster); p.remove(keyMegaUser); p.remove(keyMegaRoot)
        }
    }

    /** 계정 추가 (같은 이메일이면 새 세션으로 바꿈, 순서 유지) */
    suspend fun addMegaAccount(acc: MegaAccount) {
        editMega { list -> if (list.any { it.email == acc.email }) list.map { if (it.email == acc.email) acc else it } else list + acc }
        context.dataStore.edit { it[keyMegaEmail] = acc.email }
    }

    suspend fun removeMegaAccount(email: String) = editMega { list -> list.filter { it.email != email } }

    suspend fun setMegaRoot(email: String, handle: String?) =
        editMega { list -> list.map { if (it.email == email) it.copy(root = handle) else it } }

    suspend fun setMegaQuota(email: String, used: Long, total: Long) =
        editMega { list -> list.map { if (it.email == email) it.copy(usedBytes = used, totalBytes = total, checkedAt = System.currentTimeMillis()) else it } }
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
            megaAccounts = readMegaAccounts(p),
        )
    }

    suspend fun cloudConfig(): CloudConfig = cloud.first()

    suspend fun setTelegram(token: String, chatId: Long, title: String) {
        context.dataStore.edit { it[keyTgToken] = token; it[keyTgChat] = chatId; it[keyTgChatTitle] = title }
    }

    // 텔레그램 백업: 어느 채널의 백업을 확인했는지 + 그 채널의 백업 메시지 번호 (0 = 아직 없음)
    private val keyTgBackupChat = longPreferencesKey("telegram_backup_chat")
    private val keyTgBackupMsg = longPreferencesKey("telegram_backup_msg")

    suspend fun tgBackupState(): Pair<Long?, Long> = context.dataStore.data.first().let { it[keyTgBackupChat] to (it[keyTgBackupMsg] ?: 0L) }

    suspend fun setTgBackupState(chatId: Long, messageId: Long) {
        context.dataStore.edit { it[keyTgBackupChat] = chatId; it[keyTgBackupMsg] = messageId }
    }

    suspend fun clearTelegram() {
        context.dataStore.edit { it.remove(keyTgToken); it.remove(keyTgChat); it.remove(keyTgChatTitle) }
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
            archiveShelf = p[keyArchiveShelf] ?: true,
            loupeDp = (p[keyLoupe] ?: Settings.DEFAULT_LOUPE_DP).coerceIn(Settings.MIN_LOUPE_DP, Settings.MAX_LOUPE_DP),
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

    /** 예전 API 역식 키 지우기 (저장된 API 키를 남기지 않음) */
    suspend fun dropOldAiKeys() {
        if (oldAiKeys.none { context.dataStore.data.first().contains(it) }) return
        context.dataStore.edit { p -> oldAiKeys.forEach { p.remove(it) } }
    }

    suspend fun setLoupeDp(dp: Int) {
        context.dataStore.edit { it[keyLoupe] = dp.coerceIn(Settings.MIN_LOUPE_DP, Settings.MAX_LOUPE_DP) }
    }

    suspend fun setArchiveShelf(value: Boolean) {
        context.dataStore.edit { it[keyArchiveShelf] = value }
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
