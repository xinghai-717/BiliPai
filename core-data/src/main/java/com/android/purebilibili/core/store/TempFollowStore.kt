package com.android.purebilibili.core.store

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 临时关注条目：只在本机记录“想多看几眼”的 UP 主。
 * 不写入关注列表、不调用关注接口，命中后仅在推荐流里做稳定提权。
 */
@Serializable
data class TempFollowUp(
    val mid: Long,
    val name: String = "",
    val face: String = "",
    val addedAtMs: Long = 0L,
)

object TempFollowStore {
    private const val DATASTORE_NAME = "temp_follow_up_store"
    private const val MAX_ENTRIES = 200

    private val KEY_UPS = stringPreferencesKey("ups")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // Compose 侧直接 collect 这个内存快照，避免每次重组都去读 DataStore。
    private val _ups = MutableStateFlow<List<TempFollowUp>>(emptyList())
    val ups: StateFlow<List<TempFollowUp>> = _ups.asStateFlow()

    fun isTempFollowed(mid: Long): Boolean = _ups.value.any { it.mid == mid }

    fun encode(ups: List<TempFollowUp>): String = json.encodeToString(ups)

    fun decode(raw: String?): List<TempFollowUp> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<TempFollowUp>>(raw) }.getOrDefault(emptyList())
    }

    /** 稳定提权：临时关注 UP 主的视频整体前移，其余保持原相对顺序。 */
    fun <T> boostByTempFollow(items: List<T>, tempMids: Set<Long>, midOf: (T) -> Long): List<T> {
        if (tempMids.isEmpty() || items.size < 2) return items
        val boosted = ArrayList<T>(items.size)
        val rest = ArrayList<T>(items.size)
        items.forEach { item -> if (midOf(item) in tempMids) boosted += item else rest += item }
        if (boosted.isEmpty()) return items
        return boosted + rest
    }

    private fun store(context: Context) = MultiProcessPreferences.get(context, DATASTORE_NAME)

    fun observe(context: Context): Flow<List<TempFollowUp>> =
        store(context).data.map { prefs -> decode(prefs[KEY_UPS]) }

    suspend fun collect(context: Context) {
        observe(context).collect { snapshot -> _ups.value = snapshot }
    }

    suspend fun snapshot(context: Context): List<TempFollowUp> =
        decode(store(context).data.first()[KEY_UPS])

    suspend fun mids(context: Context): Set<Long> =
        snapshot(context).mapTo(mutableSetOf()) { up -> up.mid }

    suspend fun add(context: Context, up: TempFollowUp) {
        val existing = decode(store(context).data.first()[KEY_UPS]).filterNot { it.mid == up.mid }
        val updated = (listOf(up) + existing).take(MAX_ENTRIES)
        store(context).edit { prefs -> prefs[KEY_UPS] = encode(updated) }
        _ups.value = updated
    }

    suspend fun remove(context: Context, mid: Long) {
        val existing = decode(store(context).data.first()[KEY_UPS])
        val updated = existing.filterNot { it.mid == mid }
        if (updated.size == existing.size) return
        store(context).edit { prefs -> prefs[KEY_UPS] = encode(updated) }
        _ups.value = updated
    }
}
