package io.github.arcadownloader.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.data.DriveAccount
import io.github.arcadownloader.drive.DriveApi
import io.github.arcadownloader.drive.DriveAuthException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface AccountEvent {
    /** 구글 권한 동의/다시 로그인 화면을 띄워야 함 */
    data class NeedsConsent(val email: String, val intent: Intent) : AccountEvent
    data class Message(val text: String) : AccountEvent
    /** 구글 클라우드 콘솔 등록 안내를 띄워야 함 */
    data object Unregistered : AccountEvent
}

/** 설정 > 드라이브 계정 관리 */
class AccountsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ArcaApp
    private val dao = app.database.accountDao()

    val accounts: StateFlow<List<DriveAccount>> =
        dao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val event = MutableStateFlow<AccountEvent?>(null)
    val busy = MutableStateFlow(false)

    /** 계정 연결 (추가 또는 다시 로그인). 동의가 필요하면 NeedsConsent 이벤트 */
    fun connect(email: String) = viewModelScope.launch {
        busy.value = true
        try {
            val about = DriveApi(app, app.http, email).about()
            val existing = dao.byEmail(email)
            if (existing != null) {
                dao.update(existing.copy(needsReauth = false, displayName = about.displayName ?: existing.displayName))
                dao.setQuota(existing.id, about.usage, about.limit)
                event.value = AccountEvent.Message("$email 다시 연결됨")
            } else {
                val id = dao.insert(
                    DriveAccount(email = email, displayName = about.displayName, priority = dao.maxPriority() + 1)
                )
                dao.setQuota(id, about.usage, about.limit)
                event.value = AccountEvent.Message("$email 계정 추가됨")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DriveAuthException) {
            event.value = when {
                e.unregistered -> AccountEvent.Unregistered
                e.intent != null -> AccountEvent.NeedsConsent(email, e.intent)
                else -> AccountEvent.Message(e.message ?: "로그인 실패")
            }
        } catch (e: Exception) {
            event.value = AccountEvent.Message("연결 실패: ${e.message}")
        } finally {
            busy.value = false
        }
    }

    fun remove(acc: DriveAccount) = viewModelScope.launch { dao.delete(acc.id) }

    fun setEnabled(acc: DriveAccount, enabled: Boolean) = viewModelScope.launch { dao.update(acc.copy(enabled = enabled)) }

    /** 우선순위 위/아래로 */
    fun move(acc: DriveAccount, up: Boolean) = viewModelScope.launch {
        val list = dao.all().toMutableList()
        val i = list.indexOfFirst { it.id == acc.id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) return@launch
        list[i] = list[j].also { list[j] = list[i] }
        dao.updateAll(list.mapIndexed { idx, a -> a.copy(priority = idx) })
    }

    /** 모든 계정 용량 새로고침 (로그인이 만료된 계정은 표시) */
    fun refreshQuotas() = viewModelScope.launch {
        busy.value = true
        try {
            for (acc in dao.all()) {
                try {
                    val about = DriveApi(app, app.http, acc.email).about()
                    dao.setQuota(acc.id, about.usage, about.limit)
                    if (acc.needsReauth) dao.setNeedsReauth(acc.id, false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DriveAuthException) {
                    dao.setNeedsReauth(acc.id, true)
                } catch (e: Exception) {
                    event.value = AccountEvent.Message("${acc.email}: ${e.message}")
                }
            }
        } finally {
            busy.value = false
        }
    }
}
