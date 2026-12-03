package com.android.purebilibili.core.network

import android.content.Context
import com.android.purebilibili.core.store.StoredAccountSession
import com.android.purebilibili.core.store.TokenManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 设备标识由服务端 SPI 签发（与 PiliPlus 一致）；每个会话在进程内至多激活一次。 */
object BuvidManager {
    /** 本地伪造 buvid3 的后缀，用于识别需要替换掉的旧值。 */
    private const val LOCAL_BUVID_MARKER = "infoc"

    private val mutex = Mutex()
    private val activatedSessions = mutableSetOf<String>()

    suspend fun ensureBuvid3(account: StoredAccountSession? = null): Unit = mutex.withLock {
        val session = account?.let(AccountCookieSession::from) ?: AccountCookieSession.main()
        val context = NetworkModule.appContext
        val cookies = AccountCookieStore.read(context, session).toMutableMap()
        val storedBuvid = cookies["buvid3"].orEmpty()
        // 本地 UUID+"infoc" 不是真实设备指纹，服务端会当成全新设备，改用 SPI 签发值。
        if (storedBuvid.isBlank() || storedBuvid.endsWith(LOCAL_BUVID_MARKER)) {
            requestSpiBuvid(context, session, cookies)
        }
        val key = session.storageKey + ":" + cookies["buvid3"].orEmpty()
        if (!activatedSessions.add(key)) return@withLock
        val api = if (account != null) NetworkModule.playbackApi() else NetworkModule.api
        try {
            val random = kotlin.random.Random
            val bytes = ByteArray(32) { random.nextInt(256).toByte() } +
                byteArrayOf(0, 0, 0, 0, 73, 69, 78, 68) + ByteArray(4) { random.nextInt(256).toByte() }
            val pngEnd = java.util.Base64.getEncoder().encodeToString(bytes).takeLast(50)
            val payload = org.json.JSONObject().apply {
                put("3064", 1)
                put("39c8", "333.1387.fp.risk")
                put("3c43", org.json.JSONObject().apply {
                    put("adca", "Linux")
                    put("bfe9", pngEnd)
                })
            }.toString()
            api.activateSessionBuvid(mapOf("payload" to payload))
        } catch (cancelled: CancellationException) {
            activatedSessions.remove(key)
            throw cancelled
        } catch (error: Exception) {
            CoreDataLog.w("BuvidManager", "Device activation failed: ${error.message}")
        }
    }

    /** 取服务端签发的 buvid3/buvid4 并写回会话 Cookie，保证后续请求与激活用的是同一身份。 */
    private suspend fun requestSpiBuvid(
        context: Context?,
        session: AccountCookieSession,
        cookies: MutableMap<String, String>,
    ) {
        val response = try {
            NetworkModule.buvidApi.getSpi()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            CoreDataLog.w("BuvidManager", "SPI buvid request failed: ${error.message}")
            return
        }
        val buvid3 = response.data?.b_3.orEmpty()
        if (response.code != 0 || buvid3.isBlank()) {
            CoreDataLog.w("BuvidManager", "SPI buvid rejected: code=${response.code}")
            return
        }
        cookies["buvid3"] = buvid3
        response.data?.b_4?.takeIf { it.isNotBlank() }?.let { cookies["buvid4"] = it }
        cookies["b_nut"] = (System.currentTimeMillis() / 1000).toString()
        AccountCookieStore.replace(context, session, cookies)
        if (context != null) {
            TokenManager.saveBuvid3(context, buvid3)
        }
    }
}
