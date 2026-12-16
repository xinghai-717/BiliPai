package com.android.purebilibili.feature.plugin

import android.content.Context
import com.android.purebilibili.core.network.NetworkModule
import com.android.purebilibili.core.plugin.BuiltinPluginIds
import com.android.purebilibili.core.plugin.PluginStore
import com.android.purebilibili.core.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/** 把单个标签写入「视频标签屏蔽词」的结果。 */
internal enum class VideoTagBlockResult {
    ADDED,
    EXISTS,
    FAILED,
}

/**
 * 长按菜单「获取视频标签」用的数据入口：
 * 按 bvid 拉取真实标签，并把用户点选的标签写进去广告增强的屏蔽词。
 */
internal object VideoTagBlockService {

    private const val TAG = "VideoTagBlock"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 拉取视频标签；失败返回带异常信息的 failure。 */
    suspend fun loadTags(bvid: String): Result<List<String>> {
        if (bvid.isBlank()) return Result.success(emptyList())
        return try {
            val response = NetworkModule.api.getVideoTags(bvid)
            if (response.code != 0) {
                Result.failure(IllegalStateException(response.message.ifBlank { "code=${response.code}" }))
            } else {
                Result.success(
                    response.data.orEmpty()
                        .map { it.tag_name }
                        .filter { it.isNotBlank() }
                        .distinct(),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w(TAG, "视频 $bvid 标签获取失败: ${error.message}")
            Result.failure(error)
        }
    }

    /** 把标签追加到去广告增强的「视频标签屏蔽词」。 */
    suspend fun addBlockedTag(context: Context, tag: String): VideoTagBlockResult {
        val keyword = tag.trim()
        if (keyword.isEmpty()) return VideoTagBlockResult.FAILED
        return try {
            val current = readConfig(context)
            if (current.blockedTagKeywords.any { it.equals(keyword, ignoreCase = true) }) {
                VideoTagBlockResult.EXISTS
            } else {
                val updated = current.copy(blockedTagKeywords = current.blockedTagKeywords + keyword)
                PluginStore.setConfigJson(
                    context,
                    BuiltinPluginIds.AD_FILTER,
                    json.encodeToString(AdFilterConfig.serializer(), updated),
                )
                Logger.d(TAG, "已加入视频标签屏蔽词: $keyword")
                VideoTagBlockResult.ADDED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w(TAG, "写入视频标签屏蔽词失败: ${error.message}")
            VideoTagBlockResult.FAILED
        }
    }

    private suspend fun readConfig(context: Context): AdFilterConfig {
        val raw = PluginStore.getConfigJson(context, BuiltinPluginIds.AD_FILTER)
            ?: return AdFilterConfig()
        return runCatching { json.decodeFromString(AdFilterConfig.serializer(), raw) }
            .getOrElse {
                Logger.w(TAG, "现有去广告配置解析失败，按默认配置写入: ${it.message}")
                AdFilterConfig()
            }
    }
}
