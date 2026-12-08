package com.android.purebilibili.data.repository

import android.content.Context
import com.android.purebilibili.core.network.AppSignUtils
import com.android.purebilibili.core.network.NetworkModule
import com.android.purebilibili.core.network.AccountCookieSession
import com.android.purebilibili.core.network.AccountCookieStore
import com.android.purebilibili.core.store.AccountSessionIdentity
import com.android.purebilibili.core.store.AccountSessionStore
import com.android.purebilibili.core.store.TokenManager
import com.android.purebilibili.data.model.response.NavData
import com.android.purebilibili.data.model.response.TvPollResponse
import com.android.purebilibili.data.model.response.TvQrCodeResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.android.purebilibili.data.core.R
import com.android.purebilibili.core.util.coreDataLocalizedString

object SessionRepository {
    suspend fun account(): Result<NavData?> = dataRequest {
        val response = NetworkModule.api.getNavInfo()
        if (response.code == -101) return@dataRequest null
        if (response.code != 0) throw ContentRequestException(response.code, response.message)
        response.data?.takeIf { it.isLogin }
    }

    suspend fun save(
        context: Context, sessData: String, csrf: String = "", buvid3: String = "",
        mid: Long = 0, accessToken: String = "", refreshToken: String = "",
        accessTokenPlatform: String = TokenManager.ACCESS_TOKEN_PLATFORM_TV,
        cookies: Map<String, String> = emptyMap(),
    ) = withContext(Dispatchers.IO) {
        require(sessData.isNotBlank()) { coreDataLocalizedString(R.string.cd_sess_no_sessdata, "登录数据缺少 SESSDATA") }
        val resolvedMid = mid.takeIf { it > 0L } ?: cookies["DedeUserID"]?.toLongOrNull() ?: 0L
        val selectedBuvid = buvid3.ifBlank { cookies["buvid3"].orEmpty() }
            .ifBlank { java.util.UUID.randomUUID().toString() + "infoc" }
        val session = AccountCookieSession.from(sessData, csrf, resolvedMid, selectedBuvid)
        AccountCookieStore.replace(context, session, cookies + session.seed)
        TokenManager.applyStoredSession(
            context = context, sessData = sessData, csrf = csrf, mid = resolvedMid,
            accessToken = accessToken, refreshToken = refreshToken,
            accessTokenPlatform = accessTokenPlatform, buvid3 = selectedBuvid, isVip = false,
            forceEvictHttpCache = true,
        )
    }

    suspend fun signOut(
        context: Context,
        expectedIdentity: AccountSessionIdentity? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        TokenManager.clear(
            context = context,
            expectedIdentity = expectedIdentity,
            shouldClearPlaybackAccountClient = { true },
            onClearedLocked = {
                AccountSessionStore.clearActiveAccount(context, clearNetworkState = false)
                AccountSessionStore.setPlaybackAccountMid(context, null)
            },
        )
    }

    suspend fun completeQrLogin(context: Context, response: TvPollResponse) = withContext(Dispatchers.IO) {
        check(response.code == 0) { coreDataLocalizedString(R.string.cd_qr_not_confirmed, "扫码尚未确认") }
        val data = response.data ?: error(coreDataLocalizedString(R.string.cd_login_data_empty, "登录数据为空"))
        val cookies = data.cookieInfo?.cookies.orEmpty().associate { it.name to it.value }
        save(context, cookies["SESSDATA"].orEmpty(), cookies["bili_jct"].orEmpty(),
            cookies["buvid3"].orEmpty(), data.mid, data.accessToken, data.refreshToken,
            accessTokenPlatform = TokenManager.ACCESS_TOKEN_PLATFORM_ANDROID_HD, cookies = cookies)
        AccountSessionStore.upsertCurrentAccount(context)
    }
}

/** The polling lifecycle belongs to the caller so refresh/back cancels it immediately. */
object QrLoginRepository {
    suspend fun generate(identity: LoginClientIdentity = LoginClientIdentity.PHONE_APP): TvQrCodeResponse =
        NetworkModule.passportApi.generateHdQrCode(buildQrLoginParams(identity, authCode = null))

    suspend fun poll(
        authCode: String,
        identity: LoginClientIdentity = LoginClientIdentity.PHONE_APP,
    ): TvPollResponse = NetworkModule.passportApi.pollHdQrCode(
        buildQrLoginParams(identity, authCode)
    )
}

/**
 * 扫码登录的客户端身份。凭证平台由签发它的 appkey 决定，之后所有签名都必须沿用同一套密钥。
 * - [PHONE_APP]：官方手机 App（appkey=android），App 端推荐与官方首页同 surface；
 * - [HD]：平板 HD 客户端（appkey=android_hd），画质链路历史沿用值。
 */
enum class LoginClientIdentity { PHONE_APP, HD }

internal fun buildQrLoginParams(
    identity: LoginClientIdentity,
    authCode: String?,
    timestampSeconds: Long = AppSignUtils.getTimestamp(),
): Map<String, String> = when (identity) {
    LoginClientIdentity.HD -> buildHdQrLoginParams(authCode, timestampSeconds)
    LoginClientIdentity.PHONE_APP -> buildAppQrLoginParams(authCode, timestampSeconds)
}

internal fun buildAppQrLoginParams(
    authCode: String?, timestampSeconds: Long = AppSignUtils.getTimestamp()
): Map<String, String> {
    val params = mutableMapOf("local_id" to "0", "ts" to timestampSeconds.toString())
    if (authCode == null) {
        params["platform"] = "android"
        params["mobi_app"] = "android"
    } else {
        params["auth_code"] = authCode
    }
    // 必须带上 appkey 一起签名：passport 靠 appkey 决定签发哪种客户端身份，
    // 只签名不带 appkey 会被判 -400，用旧 1d8b… 则被判 -403。
    return AppSignUtils.signForAndroid64Login(params)
}

internal fun buildHdQrLoginParams(
    authCode: String?, timestampSeconds: Long = AppSignUtils.getTimestamp()
): Map<String, String> {
    val params = mutableMapOf("local_id" to "0", "ts" to timestampSeconds.toString())
    if (authCode == null) {
        params["platform"] = "android"
        params["mobi_app"] = "android_hd"
    } else {
        params["auth_code"] = authCode
    }
    return AppSignUtils.signForAndroidHdLogin(params)
}
