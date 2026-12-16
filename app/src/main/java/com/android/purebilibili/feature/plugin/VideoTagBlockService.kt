package com.android.purebilibili.feature.plugin

import android.content.Context
import com.android.purebilibili.core.network.NetworkModule
import com.android.purebilibili.core.plugin.BuiltinPluginIds
import com.android.purebilibili.core.plugin.PluginStore
import com.android.purebilibili.core.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json

/** 把单个标签写入「视频标签屏蔽词」的结果。 */
internal enum class VideoTagBlockResult {
    ADDED,
    EXISTS,
    FAILED,
}

/**
 * 长按菜单「获取视频标签」用的数据入口：
 * 按视频号拉取真实标签，并把用户点选的标签写进去广告增强的屏蔽词。
 *
 * 取标签优先走 x/web-interface/view（首页、空间页本来就会请求它，风控比
 * x/tag/archive/tags 宽松得多），拿不到再回退标签专用接口。
 */
internal object VideoTagBlockService {

    private const val TAG = "VideoTagBlock"

    private const val MAX_ATTEMPTS = 2
    private const val RETRY_DELAY_MS = 400L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 拉取视频标签；失败返回带 code/message 的 failure，便于在界面上展示原因。 */
    suspend fun loadTags(bvid: String): Result<List<String>> {
        val videoId = bvid.trim()
        if (videoId.isEmpty()) return Result.success(emptyList())
        val aid = videoId.toAidOrNull()
        var lastError: Throwable = IllegalStateException("标签加载失败")

        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            if (attempt > 0) delay(RETRY_DELAY_MS)
            attempt += 1

            try {
                val detail = if (aid != null) {
                    NetworkModule.api.getVideoInfoByAid(aid)
                } else {
                    NetworkModule.api.getVideoInfo(videoId)
                }
                if (detail.code != 0) {
                    lastError = errorOf("view", detail.code, detail.message)
                    Logger.w(TAG, "视频 $videoId 详情接口异常: ${lastError.message}")
                } else {
                    val tags = detail.data?.tags.orEmpty()
                        .map { it.tag_name }
                        .filter { it.isNotBlank() }
                        .distinct()
                    if (tags.isNotEmpty()) return Result.success(tags)
                    Logger.d(TAG, "视频 $videoId 详情接口未返回标签，改用标签接口")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
                Logger.w(TAG, "视频 $videoId 详情接口请求失败: ${error.message}")
            }

            // av 号只有详情接口认，标签接口用 bvid 查询，跳过。
            if (aid == null) {
                try {
                    val response = NetworkModule.api.getVideoTags(videoId)
                    if (response.code == 0) {
                        return Result.success(
                            response.data.orEmpty()
                                .map { it.tag_name }
                                .filter { it.isNotBlank() }
                                .distinct(),
                        )
                    }
                    lastError = errorOf("tags", response.code, response.message)
                    Logger.w(TAG, "视频 $videoId 标签接口异常: ${lastError.message}")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    lastError = error
                    Logger.w(TAG, "视频 $videoId 标签接口请求失败: ${error.message}")
                }
            }
        }
        return Result.failure(lastError)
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

    private fun String.toAidOrNull(): Long? =
        if (startsWith("av", ignoreCase = true)) drop(2).toLongOrNull() else null

    private fun errorOf(source: String, code: Int, message: String): IllegalStateException =
        IllegalStateException("$source code=$code ${message.orEmpty()}".trim())
}
