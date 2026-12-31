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
    REMOVED,
    ABSENT,
    FAILED,
}

/**
 * 长按菜单「获取视频标签」用的数据入口：
 * 按视频号拉取真实标签，并把用户点选的标签写进「内容过滤」插件的视频标签屏蔽词。
 *
 * 首页推荐流的条目常常只有 av 号（`av<aid>`），而标签接口 x/tag/archive/tags
 * 只认 BV 号（传 av 号直接 -400）。这类条目先用 x/web-interface/view 换出真实
 * BV 号再查标签；BV 号则直接打标签接口，少一次请求。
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
        var lastError: Throwable? = null
        var resolvedBvid: String? =
            videoId.takeIf { aid == null && it.startsWith("BV", ignoreCase = true) }
        var detailProbed = false

        // av 号：先借详情接口换出真实 BV 号（对 aid 查询时详情接口一定回 bvid）
        if (resolvedBvid == null) {
            detailProbed = true
            val probe = probeDetail(videoId, aid)
            resolvedBvid = probe.bvid
            if (probe.tags.isNotEmpty()) return Result.success(probe.tags)
            lastError = probe.error
        }

        if (resolvedBvid != null) {
            val fetch = fetchTagsByBvid(resolvedBvid)
            if (fetch.tags.isNotEmpty()) return Result.success(fetch.tags)
            if (fetch.error != null) lastError = fetch.error
        } else {
            Logger.w(TAG, "视频 $videoId 没能解析出 BV 号，无法查询标签接口")
        }

        // 标签接口不通时，再回头看详情接口有没有顺带返回标签
        if (!detailProbed) {
            val probe = probeDetail(videoId, null)
            if (probe.tags.isNotEmpty()) return Result.success(probe.tags)
            if (probe.error != null) lastError = probe.error
        }

        return Result.failure(lastError ?: IllegalStateException("标签加载失败"))
    }

    /** 当前「视频标签屏蔽词」快照，面板据此把已屏蔽标签标成可撤销状态。 */
    suspend fun blockedTags(context: Context): Set<String> =
        runCatching { blockedTagList(readConfig(context).banWordForTag).toSet() }.getOrDefault(emptySet())

    /** 从「视频标签屏蔽词」里摘掉某个标签。 */
    suspend fun removeBlockedTag(context: Context, tag: String): VideoTagBlockResult {
        val keyword = tag.trim()
        if (keyword.isEmpty()) return VideoTagBlockResult.FAILED
        return try {
            val current = readConfig(context)
            val existing = blockedTagList(current.banWordForTag)
            val remaining = existing.filterNot { it.equals(keyword, ignoreCase = true) }
            if (remaining.size == existing.size) {
                VideoTagBlockResult.ABSENT
            } else {
                BiliPaiFeedFilterPlugin.saveAndSyncConfig(
                    context,
                    current.copy(banWordForTag = remaining.joinToString("\n")),
                )
                Logger.d(TAG, "已从视频标签屏蔽词移除: $keyword")
                VideoTagBlockResult.REMOVED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w(TAG, "移除视频标签屏蔽词失败: ${error.message}")
            VideoTagBlockResult.FAILED
        }
    }

    /** 把标签追加到去广告增强的「视频标签屏蔽词」。 */
    suspend fun addBlockedTag(context: Context, tag: String): VideoTagBlockResult {
        val keyword = tag.trim()
        if (keyword.isEmpty()) return VideoTagBlockResult.FAILED
        return try {
            val current = readConfig(context)
            val existing = blockedTagList(current.banWordForTag)
            if (existing.any { it.equals(keyword, ignoreCase = true) }) {
                VideoTagBlockResult.EXISTS
            } else {
                BiliPaiFeedFilterPlugin.saveAndSyncConfig(
                    context,
                    current.copy(banWordForTag = (existing + keyword).joinToString("\n")),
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

    private data class TagFetch(val tags: List<String>, val error: Throwable?)

    private data class DetailProbe(val tags: List<String>, val bvid: String?, val error: Throwable?)

    private suspend fun fetchTagsByBvid(bvid: String): TagFetch {
        var lastError: Throwable? = null
        repeat(MAX_ATTEMPTS) { index ->
            if (index > 0) delay(RETRY_DELAY_MS)
            try {
                val response = NetworkModule.api.getVideoTags(bvid)
                if (response.code == 0) {
                    val tags = response.data.orEmpty()
                        .map { it.tag_name }
                        .filter { it.isNotBlank() }
                        .distinct()
                    Logger.d(TAG, "视频 $bvid 标签接口返回 ${tags.size} 个标签")
                    return TagFetch(tags, null)
                }
                lastError = errorOf("tags", response.code, response.message)
                Logger.w(TAG, "视频 $bvid 标签接口异常: ${lastError.message}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
                Logger.w(TAG, "视频 $bvid 标签接口请求失败: ${error.message}")
            }
        }
        return TagFetch(emptyList(), lastError)
    }

    private suspend fun probeDetail(videoId: String, aid: Long?): DetailProbe {
        return try {
            val detail = if (aid != null) {
                NetworkModule.api.getVideoInfoByAid(aid)
            } else {
                NetworkModule.api.getVideoInfo(videoId)
            }
            if (detail.code != 0) {
                val error = errorOf("view", detail.code, detail.message)
                Logger.w(TAG, "视频 $videoId 详情接口异常: ${error.message}")
                DetailProbe(emptyList(), null, error)
            } else {
                val data = detail.data
                val tags = data?.tags.orEmpty()
                    .map { it.tag_name }
                    .filter { it.isNotBlank() }
                    .distinct()
                val realBvid = data?.bvid?.takeIf { it.startsWith("BV", ignoreCase = true) }
                Logger.d(TAG, "视频 $videoId 详情接口: bvid=${realBvid ?: "-"}, tags=${tags.size}")
                DetailProbe(tags, realBvid, null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w(TAG, "视频 $videoId 详情接口请求失败: ${error.message}")
            DetailProbe(emptyList(), null, error)
        }
    }

    private suspend fun readConfig(context: Context): BiliPaiFeedFilterConfig {
        val raw = PluginStore.getConfigJson(context, BuiltinPluginIds.FEED_FILTER)
            ?: return BiliPaiFeedFilterConfig()
        return runCatching { json.decodeFromString(BiliPaiFeedFilterConfig.serializer(), raw) }
            .getOrElse {
                Logger.w(TAG, "现有内容过滤配置解析失败，按默认配置处理: " + it.message)
                BiliPaiFeedFilterConfig()
            }
    }

    /** 标签屏蔽词在配置里是换行分隔的一整段文本。 */
    private fun blockedTagList(raw: String): List<String> =
        raw.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()

    private fun String.toAidOrNull(): Long? =
        if (startsWith("av", ignoreCase = true)) drop(2).toLongOrNull() else null

    private fun errorOf(source: String, code: Int, message: String): IllegalStateException =
        IllegalStateException("$source code=$code ${message.orEmpty()}".trim())
}
