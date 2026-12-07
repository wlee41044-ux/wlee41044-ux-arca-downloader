package io.github.arcadownloader.drive

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthException
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** 로그인이 필요함 (만료/연결 끊김/권한 동의 필요). [intent] 가 있으면 그걸 띄우면 다시 로그인 */
class DriveAuthException(
    message: String,
    val intent: Intent? = null,
    /** 구글 클라우드 콘솔에 앱(패키지명 + SHA-1)이 등록되지 않음 */
    val unregistered: Boolean = false,
) : IOException(message)

/**
 * 구글 계정별 Drive 토큰. 권한 범위는 drive.file 만 사용.
 * 여러 계정을 쓰기 위해 계정(이메일)을 지정해서 토큰을 받는다.
 */
object DriveAuth {
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val TOKEN_TYPE = "oauth2:$SCOPE"
    private const val ACCOUNT_TYPE = "com.google"

    /** 기기의 구글 계정 고르기 (계정 추가도 가능) */
    fun chooseAccountIntent(): Intent =
        AccountManager.newChooseAccountIntent(null, null, arrayOf(ACCOUNT_TYPE), null, null, null, null)

    fun emailFromChooser(data: Intent?): String? = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)

    /**
     * 토큰 받기 (백그라운드에서도 됨).
     * 동의가 필요하거나 로그인이 만료되면 [DriveAuthException] (intent 포함).
     */
    suspend fun token(context: Context, email: String): String = withContext(Dispatchers.IO) {
        try {
            GoogleAuthUtil.getToken(context, Account(email, ACCOUNT_TYPE), TOKEN_TYPE)
        } catch (e: UserRecoverableAuthException) {
            throw DriveAuthException("다시 로그인 필요 ($email)", e.intent)
        } catch (e: GoogleAuthException) {
            val code = e.message.orEmpty().replace("_", "").lowercase()
            val msg = when {
                "unregisteredonapiconsole" in code ->
                    "구글 클라우드 콘솔에 이 앱이 아직 등록되지 않았어요. README 6장대로 Android 클라이언트 ID(패키지명 + SHA-1)를 만들어 주세요"
                e.message?.contains("BadUsername") == true -> "이 기기에 $email 계정이 없어요"
                else -> "구글 로그인 실패: ${e.message}"
            }
            throw DriveAuthException(msg, unregistered = "unregisteredonapiconsole" in code)
        }
    }

    /** 만료된 토큰 지우기 (다음 token() 때 새로 받음) */
    suspend fun invalidate(context: Context, token: String) = withContext(Dispatchers.IO) {
        runCatching { GoogleAuthUtil.clearToken(context, token) }
        Unit
    }
}
