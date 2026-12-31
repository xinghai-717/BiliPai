package com.android.purebilibili.core.network

import android.content.Context
import com.android.purebilibili.core.store.TokenManager

/**
 * 读取/重置 B 站服务端下发的设备指纹（buvid3 / buvid4 / b_nut）。
 *
 * 删除只是清掉本机保存的指纹值：下一次请求时 [BuvidManager.ensureBuvid3] 会发现
 * 指纹缺失（或被标记为本地伪值），自动向 SPI 领取一套新值。登录凭据（SESSDATA 等）
 * 不在本对象处理范围内。
 *
 * 注意：服务端签发的 buvid3 同样是「UUID + infoc」形态，不能只凭 infoc 后缀判断真假值，
 * 否则真实指纹会被当成伪值反复重领，界面也会一直显示「尚未生成」。
 * 这里改用「是否被服务端签发过」的显式标记 + SPI 附带的 buvid4 / b_nut 字段来判定。
 */
object AccountDeviceFingerprintStore {

    private val FINGERPRINT_KEYS = setOf("buvid3", "buvid4", "b_nut")
    private const val LOCAL_BUVID_MARKER = "infoc"
    private const val MASK_HEAD = 6
    private const val MASK_TAIL = 6
    private const val FLAGS_STORE = "account_fingerprint_flags"
    private const val FLAG_PREFIX = "issued_"

    /** 已存在的指纹摘要；为空表示本机还没有真实指纹。 */
    fun maskedSummary(context: Context): String {
        val session = AccountCookieSession.main()
        val cookies = runCatching {
            AccountCookieStore.read(context, session)
        }.getOrNull().orEmpty()
        val buvid3 = cookies["buvid3"].orEmpty()
        if (buvid3.isBlank()) return ""
        // 只过滤「本地拼接伪值」，服务端签发的 infoc 形态照常展示。
        if (looksLocalPlaceholder(buvid3) && !isServerIssued(context, session, cookies)) return ""
        return mask(buvid3)
    }

    /**
     * 主动确保本机已有服务端签发的指纹：本地还没有真实 buvid3 时立即向 SPI 领取一套，
     * 再返回摘要。领取失败（如离线）时返回空串，由调用方展示「尚未生成」。
     */
    suspend fun ensureFingerprint(context: Context): String {
        maskedSummary(context).takeIf { it.isNotBlank() }?.let { return it }
        // 直接用本次 SPI 签发值展示：即使 Cookie 写回被拦，也能看到真实指纹。
        val issued = runCatching { BuvidManager.issueFingerprint() }.getOrNull().orEmpty()
        if (issued.isNotBlank()) return mask(issued)
        runCatching { BuvidManager.ensureBuvid3() }
        maskedSummary(context).takeIf { it.isNotBlank() }?.let { return it }
        // 兜底：SPI 写入的备份值（Cookie 解密失败时仍可用）。
        val backup = TokenManager.buvid3Cache.orEmpty()
        return if (backup.isBlank()) "" else mask(backup)
    }

    /** 清掉本机保存的设备指纹，下一次请求会重新领取。 */
    suspend fun reset(context: Context) {
        val session = AccountCookieSession.main()
        runCatching { AccountCookieStore.removeKeys(context, session, FINGERPRINT_KEYS) }
        clearIssuedFlag(context, session)
        TokenManager.clearBuvid3(context)
        NetworkModule.clearRuntimeCookies()
    }

    /** 当前 buvid3 是否还需要向 SPI 重新领取（空白或仍是本地拼接的伪值）。 */
    fun needsServerIssue(
        context: Context?,
        session: AccountCookieSession,
        cookies: Map<String, String>,
    ): Boolean {
        val buvid3 = cookies["buvid3"].orEmpty()
        if (buvid3.isBlank()) return true
        if (isServerIssued(context, session, cookies)) return false
        return looksLocalPlaceholder(buvid3)
    }

    /** SPI 成功签发后打标，后续不再重复领取。 */
    fun markServerIssued(context: Context?, session: AccountCookieSession) {
        val ctx = context ?: return
        runCatching {
            ctx.getSharedPreferences(FLAGS_STORE, Context.MODE_PRIVATE).edit()
                .putBoolean(FLAG_PREFIX + session.storageKey, true).apply()
        }
    }

    private fun isServerIssued(
        context: Context?,
        session: AccountCookieSession,
        cookies: Map<String, String>,
    ): Boolean {
        // SPI 会同时写 buvid4 / b_nut，本地伪值只会有 buvid3。
        if (cookies["buvid4"].orEmpty().isNotBlank()) return true
        if (cookies["b_nut"].orEmpty().isNotBlank()) return true
        val ctx = context ?: return false
        return runCatching {
            ctx.getSharedPreferences(FLAGS_STORE, Context.MODE_PRIVATE)
                .getBoolean(FLAG_PREFIX + session.storageKey, false)
        }.getOrDefault(false)
    }

    private fun clearIssuedFlag(context: Context, session: AccountCookieSession) {
        runCatching {
            context.getSharedPreferences(FLAGS_STORE, Context.MODE_PRIVATE).edit()
                .remove(FLAG_PREFIX + session.storageKey).apply()
        }
    }

    /** 本地伪值：32 位小写 hex（无短横线）+ infoc，长度固定 37。 */
    private fun looksLocalPlaceholder(value: String): Boolean {
        if (value.length != 37 || !value.endsWith(LOCAL_BUVID_MARKER)) return false
        return value.take(32).all { it in '0'..'9' || it in 'a'..'f' }
    }

    private fun mask(value: String): String =
        if (value.length <= MASK_HEAD + MASK_TAIL) {
            value
        } else {
            value.take(MASK_HEAD) + "…" + value.takeLast(MASK_TAIL)
        }
}
