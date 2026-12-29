package com.android.purebilibili.core.network

import android.content.Context
import com.android.purebilibili.core.store.TokenManager

/**
 * 读取/重置 B 站服务端下发的设备指纹（buvid3 / buvid4 / b_nut）。
 *
 * 删除只是清掉本机保存的指纹值：下一次请求时 [BuvidManager.ensureBuvid3] 会发现
 * 指纹缺失（或被标记为本地伪值），自动向 SPI 领取一套新值。登录凭据（SESSDATA 等）
 * 不在本对象处理范围内。
 */
object AccountDeviceFingerprintStore {

    private val FINGERPRINT_KEYS = setOf("buvid3", "buvid4", "b_nut")
    private const val LOCAL_BUVID_MARKER = "infoc"
    private const val MASK_HEAD = 6
    private const val MASK_TAIL = 6

    /** 已存在的指纹摘要；为空表示本机还没有真实指纹。 */
    fun maskedSummary(context: Context): String {
        val cookies = runCatching {
            AccountCookieStore.read(context, AccountCookieSession.main())
        }.getOrNull().orEmpty()
        val buvid3 = cookies["buvid3"].orEmpty()
        if (buvid3.isBlank() || buvid3.endsWith(LOCAL_BUVID_MARKER)) return ""
        return mask(buvid3)
    }

    /** 清掉本机保存的设备指纹，下一次请求会重新领取。 */
    suspend fun reset(context: Context) {
        val session = AccountCookieSession.main()
        runCatching { AccountCookieStore.removeKeys(context, session, FINGERPRINT_KEYS) }
        TokenManager.clearBuvid3(context)
        NetworkModule.clearRuntimeCookies()
    }

    private fun mask(value: String): String =
        if (value.length <= MASK_HEAD + MASK_TAIL) {
            value
        } else {
            value.take(MASK_HEAD) + "…" + value.takeLast(MASK_TAIL)
        }
}
