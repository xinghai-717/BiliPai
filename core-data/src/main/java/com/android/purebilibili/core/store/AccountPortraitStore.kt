package com.android.purebilibili.core.store

import android.content.Context
import java.util.UUID

/**
 * 本机画像设备标识：仅用于本 fork 自己的画像分组与统计，与 B 站服务端下发的
 * buvid 设备指纹完全独立，可随时重置且不影响登录状态。
 */
object AccountPortraitStore {

    private const val SP_NAME = "account_portrait"
    private const val KEY_DEVICE_ID = "portrait_device_id"
    private const val KEY_CREATED_AT = "portrait_device_id_created_at"
    private const val KEY_RESET_COUNT = "portrait_device_id_reset_count"
    private const val DEVICE_ID_PREFIX = "bp-"

    /** 读取当前标识，首次调用时生成并落盘。 */
    @Synchronized
    fun getOrCreate(context: Context): String {
        val prefs = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        return regenerate(context)
    }

    /** 生成新的标识并落盘，返回新值。 */
    @Synchronized
    fun regenerate(context: Context): String {
        val prefs = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        val next = DEVICE_ID_PREFIX + UUID.randomUUID().toString().replace("-", "").take(24)
        prefs.edit()
            .putString(KEY_DEVICE_ID, next)
            .putLong(KEY_CREATED_AT, System.currentTimeMillis())
            .putInt(KEY_RESET_COUNT, prefs.getInt(KEY_RESET_COUNT, 0) + 1)
            .apply()
        return next
    }

    /** 标识的生成时间（毫秒），未生成时返回 0。 */
    fun createdAt(context: Context): Long =
        context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_CREATED_AT, 0L)

    /** 已重置次数。 */
    fun resetCount(context: Context): Int =
        context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_RESET_COUNT, 0)
}
