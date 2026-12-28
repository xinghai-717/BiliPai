// 文件路径: feature/plugin/AdFilterPlugin.kt
package com.android.purebilibili.feature.plugin

import com.android.purebilibili.core.filter.recordFilteredVideo
import com.android.purebilibili.core.store.ContentFilterReason
import com.android.purebilibili.core.plugin.BuiltinPluginIds

import com.android.purebilibili.core.ui.AppContentColors

import coil3.request.crossfade
import com.android.purebilibili.core.ui.components.AppIcon
import com.android.purebilibili.core.ui.components.AppText
import com.android.purebilibili.core.ui.components.AppHorizontalDivider

import android.content.Context
import androidx.compose.foundation.background
import com.android.purebilibili.core.ui.components.appCombinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
//  Material Icons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.request.ImageRequest
import com.android.purebilibili.core.plugin.BuiltinPlugin
import com.android.purebilibili.plugin.sdk.FeedKind
import com.android.purebilibili.plugin.sdk.FeedPlugin
import com.android.purebilibili.plugin.sdk.PluginCapability
import com.android.purebilibili.plugin.sdk.PluginCapabilityManifest
import com.android.purebilibili.core.plugin.PluginManager
import com.android.purebilibili.core.plugin.PluginStore
import com.android.purebilibili.core.network.NetworkModule
import com.android.purebilibili.core.util.FormatUtils
import com.android.purebilibili.core.util.Logger
import com.android.purebilibili.data.model.response.VideoItem
import com.android.purebilibili.data.repository.SearchRepository
import com.android.purebilibili.core.ui.components.*
import com.android.purebilibili.core.ui.AppAlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.android.purebilibili.core.ui.AppShapes
import com.android.purebilibili.core.ui.ContainerLevel
import com.android.purebilibili.R
import androidx.compose.ui.res.stringResource
import com.android.purebilibili.core.util.localizedString
import com.android.purebilibili.core.ui.AppDialogAction

private const val TAG = "AdFilterPlugin"
private const val AD_FILTER_CUSTOM_LIST_PREVIEW_LIMIT = 3
private const val AD_FILTER_PROFILE_REFRESH_LIMIT = 10
private val AD_FILTER_EVENT_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

internal data class AdFilterCustomListSummary(
    val countText: String,
    val previewText: String,
    val hiddenCountText: String?
)

internal fun resolveAdFilterCustomListSummary(
    items: List<String>,
    emptyText: String,
    previewLimit: Int = AD_FILTER_CUSTOM_LIST_PREVIEW_LIMIT
): AdFilterCustomListSummary {
    val safePreviewLimit = previewLimit.coerceAtLeast(1)
    val previewItems = items.take(safePreviewLimit)
    val hiddenCount = (items.size - previewItems.size).coerceAtLeast(0)
    return AdFilterCustomListSummary(
        countText = localizedString(R.string.w15_ad_count_items_fmt, "${items.size} 个", items.size),
        previewText = if (items.isEmpty()) emptyText else previewItems.joinToString("、"),
        hiddenCountText = if (hiddenCount > 0) {
            localizedString(R.string.w15_ad_hidden_more_fmt, localizedString(R.string.w15_ad_hidden_more_fmt, localizedString(R.string.w15_ad_hidden_more_fmt, localizedString(R.string.w15_ad_hidden_more_fmt, localizedString(R.string.w15_ad_hidden_more_fmt, localizedString(R.string.w15_ad_hidden_more_fmt, localizedString(R.string.w15_ad_hidden_more_fmt, localizedString(R.string.w15_ad_hidden_more_fmt, "还有 ${hiddenCount} 个，展开查看全部", hiddenCount), hiddenCount), hiddenCount), hiddenCount), hiddenCount), hiddenCount), hiddenCount), hiddenCount)
        } else {
            null
        }
    )
}

internal fun resolveAdFilterCustomListVisibleItems(
    items: List<String>,
    expanded: Boolean,
    previewLimit: Int = AD_FILTER_CUSTOM_LIST_PREVIEW_LIMIT
): List<String> {
    return if (expanded) items else items.take(previewLimit.coerceAtLeast(1))
}

internal fun removeAdFilterCustomListItem(
    items: List<String>,
    item: String
): List<String> {
    return items.filterNot { it == item }
}

/**
 * 从标签加载失败信息里还原接口 code（形如 `tags code=-412 请求被拦截`），
 * 供 VideoTagFilter 判断是否属于限流，读不到就按 0 处理（悲观看作普通失败）。
 */
internal fun resolveVideoTagFailureCode(message: String?): Int {
    if (message.isNullOrBlank()) return 0
    val match = Regex("code=(-?\\d+)").find(message) ?: return 0
    return match.groupValues[1].toIntOrNull() ?: 0
}

private val sharedVideoTagLookupUpdates = MutableSharedFlow<Unit>(
    extraBufferCapacity = 1,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
)

internal val videoTagLookupUpdates: Flow<Unit> = sharedVideoTagLookupUpdates

internal fun notifyVideoTagLookupUpdated() {
    sharedVideoTagLookupUpdates.tryEmit(Unit)
}

internal fun hasAnyEnabledVideoTagRules(): Boolean =
    PluginManager.getEnabledPlugin(AdFilterPlugin::class)?.hasVideoTagRules() == true ||
        PluginManager.getEnabledPlugin(BiliPaiFeedFilterPlugin::class)?.hasVideoTagRules() == true

private fun emitAsyncFeedFilterEffectHint(removedCount: Int, pluginNames: List<String>) {
    if (removedCount <= 0 || pluginNames.isEmpty()) return
    com.android.purebilibili.core.plugin.PluginEffectHintBus.tryEmit(
        com.android.purebilibili.core.plugin.resolveFeedFilterEffectHint(
            removedCount = removedCount,
            pluginNames = pluginNames,
        ),
        cooldownMs = com.android.purebilibili.core.plugin.PLUGIN_EFFECT_HINT_FEED_COOLDOWN_MS,
    )
}

internal suspend fun <T> filterVideoTagMatches(
    items: List<T>,
    bvid: (T) -> String,
    asVideoItem: (T) -> VideoItem,
): List<T> {
    if (items.isEmpty()) return items
    PluginManager.awaitPluginReady(BuiltinPluginIds.AD_FILTER)
    PluginManager.awaitPluginReady(BuiltinPluginIds.FEED_FILTER)
    val adPlugin = PluginManager.getEnabledPlugin(AdFilterPlugin::class)
    val feedPlugin = PluginManager.getEnabledPlugin(BiliPaiFeedFilterPlugin::class)
    val afterAd = adPlugin?.filterVideoTags(items, bvid, asVideoItem) ?: items
    val afterFeed = feedPlugin?.filterVideoTags(afterAd, bvid, asVideoItem) ?: afterAd
    val hitPlugins = buildList {
        if (afterAd.size < items.size && adPlugin != null) add(adPlugin.name)
        if (afterFeed.size < afterAd.size && feedPlugin != null) add(feedPlugin.name)
    }
    emitAsyncFeedFilterEffectHint(items.size - afterFeed.size, hitPlugins)
    return afterFeed
}

/** 按 UP 主找规则：有 mid 优先按 mid 精确匹配，没有 mid 时按昵称匹配。 */
internal fun findUpTagRule(rules: List<UpTagRule>, mid: Long, upName: String): UpTagRule? {
    if (rules.isEmpty()) return null
    if (mid > 0L) {
        rules.firstOrNull { it.mid == mid }?.let { return it }
    }
    val name = upName.trim()
    if (name.isEmpty()) return null
    return rules.firstOrNull { it.mid <= 0L && it.upName.trim().equals(name, ignoreCase = true) }
}

/**
 * 该条目是否保留。
 * - 标签没拿到（失败或超时）：保留，宁放勿杀。
 * - 白名单：命中任一标签才保留；标签为空时按严格模式决定（默认保留）。
 * - 黑名单：命中任一标签即丢弃。
 */
internal fun resolveUpTagKeepDecision(
    rule: UpTagRule,
    lookup: VideoTagLookup?,
    strictWhitelist: Boolean,
): Boolean {
    if (lookup == null || lookup.failed) return true
    val keywords = rule.tags.map(String::trim).filter(String::isNotEmpty)
    if (keywords.isEmpty()) return true
    val matched = lookup.tags.any { tag ->
        keywords.any { keyword -> tag.contains(keyword, ignoreCase = true) }
    }
    return when (rule.mode) {
        UpTagRuleMode.BLACKLIST -> !matched
        UpTagRuleMode.WHITELIST -> matched || (lookup.tags.isEmpty() && !strictWhitelist)
    }
}

internal suspend fun <T> filterVideoTagMatchesFromCache(
    items: List<T>,
    bvid: (T) -> String,
    asVideoItem: (T) -> VideoItem,
): List<T> {
    if (items.isEmpty()) return items
    PluginManager.awaitPluginReady(BuiltinPluginIds.AD_FILTER)
    PluginManager.awaitPluginReady(BuiltinPluginIds.FEED_FILTER)
    val adPlugin = PluginManager.getEnabledPlugin(AdFilterPlugin::class)
    val feedPlugin = PluginManager.getEnabledPlugin(BiliPaiFeedFilterPlugin::class)
    val afterAd = adPlugin?.filterVideoTagsFromCache(items, bvid, asVideoItem) ?: items
    val afterFeed = feedPlugin?.filterVideoTagsFromCache(afterAd, bvid, asVideoItem) ?: afterAd
    val hitPlugins = buildList {
        if (afterAd.size < items.size && adPlugin != null) add(adPlugin.name)
        if (afterFeed.size < afterAd.size && feedPlugin != null) add(feedPlugin.name)
    }
    emitAsyncFeedFilterEffectHint(items.size - afterFeed.size, hitPlugins)
    return afterFeed
}

internal suspend fun <T> filterVideoTagMatchesCachedAndPrefetch(
    items: List<T>,
    bvid: (T) -> String,
    asVideoItem: (T) -> VideoItem,
): List<T> {
    if (items.isEmpty()) return items
    PluginManager.awaitPluginReady(BuiltinPluginIds.AD_FILTER)
    PluginManager.awaitPluginReady(BuiltinPluginIds.FEED_FILTER)
    val adPlugin = PluginManager.getEnabledPlugin(AdFilterPlugin::class)
    val feedPlugin = PluginManager.getEnabledPlugin(BiliPaiFeedFilterPlugin::class)
    val afterAd = adPlugin?.filterVideoTagsCachedAndPrefetch(items, bvid, asVideoItem) ?: items
    val afterFeed = feedPlugin?.filterVideoTagsCachedAndPrefetch(afterAd, bvid, asVideoItem) ?: afterAd
    val hitPlugins = buildList {
        if (afterAd.size < items.size && adPlugin != null) add(adPlugin.name)
        if (afterFeed.size < afterAd.size && feedPlugin != null) add(feedPlugin.name)
    }
    emitAsyncFeedFilterEffectHint(items.size - afterFeed.size, hitPlugins)
    return afterFeed
}

/**
 * 🚫 去广告增强插件 v2.0
 *
 * 功能：
 * 1. 过滤广告/推广/商业合作内容
 * 2. 过滤标题党视频
 * 3. 过滤低质量视频（播放量低）
 * 4. UP主拉黑（按名称或MID）
 * 5. 自定义关键词屏蔽
 */
class AdFilterPlugin : BuiltinPlugin, FeedPlugin<VideoItem> {

    override val id = BuiltinPluginIds.AD_FILTER
    override val name: String get() = localizedString(R.string.w15_ad_plugin_name, "去广告增强")
    override val description: String get() = localizedString(R.string.w15_ad_plugin_desc, "过滤广告、拉黑UP主、屏蔽标题与视频标签，支持按 UP 主配置标签白/黑名单")
    override val version = "2.0.1"
    override val author: String get() = localizedString(R.string.w15_author_bilipai, "BiliPai项目组")
    override val icon: ImageVector = Icons.Outlined.Close
    override val capabilityManifest: PluginCapabilityManifest = PluginCapabilityManifest(
        pluginId = id,
        displayName = name,
        version = version,
        apiVersion = 1,
        entryClassName = "com.android.purebilibili.feature.plugin.AdFilterPlugin",
        capabilities = setOf(
            PluginCapability.RECOMMENDATION_CANDIDATES,
            PluginCapability.LOCAL_FEEDBACK_READ,
            PluginCapability.PLUGIN_STORAGE,
            PluginCapability.NETWORK,
        )
    )

    @Volatile
    private var config: AdFilterConfig = AdFilterConfig()
    private val filteredCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val _tagLookupUpdates = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    internal val tagLookupUpdates: Flow<Unit> = _tagLookupUpdates
    private val videoTagFilter = VideoTagFilter(
        // 与「获取视频标签」共用同一条取标签链路：av 号先换 BV 号，详情接口优先、标签接口兜底。
        // 上游靠 VideoTagLookupException 的 code 判断是否被风控，这里从失败信息里还原 code。
        loadTags = { bvid ->
            VideoTagBlockService.loadTags(bvid).getOrElse { error ->
                throw VideoTagLookupException(
                    code = resolveVideoTagFailureCode(error.message),
                    message = error.message.orEmpty(),
                )
            }
        },
        onFailure = { bvid, error -> Logger.w(TAG, "视频 $bvid 标签加载失败，保留条目: ${error.message}") },
        onCacheUpdated = {
            _tagLookupUpdates.tryEmit(Unit)
            notifyVideoTagLookupUpdated()
        },
    )

    internal fun hasVideoTagRules(): Boolean =
        config.blockedTagKeywords.isNotEmpty() || config.upTagRules.isNotEmpty()

    /**
     * 一次拉标签，再同时判断「全局标签屏蔽词」和「按 UP 主白/黑名单」。
     * 只对命中规则的条目发起请求；标签拿不到（失败/超时）的条目一律保留，避免误杀。
     */
    internal suspend fun <T> filterVideoTags(
        items: List<T>,
        bvid: (T) -> String,
        asVideoItem: (T) -> VideoItem,
    ): List<T> {
        if (items.isEmpty()) return items
        reloadConfigAsync()
        val globalKeywords = config.blockedTagKeywords
        val rules = config.upTagRules
        if (globalKeywords.isEmpty() && rules.isEmpty()) return items
        val strictWhitelist = config.strictUpTagWhitelist
        val lookups = videoTagFilter.lookup(
            items = items,
            bvid = bvid,
            needsLookup = { item ->
                val video = asVideoItem(item)
                globalKeywords.isNotEmpty() || findUpTagRule(rules, video.owner.mid, video.owner.name) != null
            },
        )
        return items.filter { item ->
            val video = asVideoItem(item)
            val lookup = lookups[bvid(item)]
            val globalHit = if (globalKeywords.isNotEmpty() && lookup != null && !lookup.failed) {
                globalKeywords.firstOrNull { keyword ->
                    lookup.tags.any { tag -> tag.contains(keyword, ignoreCase = true) }
                }
            } else {
                null
            }
            if (globalHit != null) {
                filteredCount.incrementAndGet()
                recordFilteredItem(video, AdFilterReasonType.TAG_KEYWORD, globalHit)
                return@filter false
            }
            val rule = findUpTagRule(rules, video.owner.mid, video.owner.name)
            if (rule != null && !resolveUpTagKeepDecision(rule, lookup, strictWhitelist)) {
                filteredCount.incrementAndGet()
                recordFilteredItem(
                    item = video,
                    reasonType = if (rule.mode == UpTagRuleMode.WHITELIST) {
                        AdFilterReasonType.UP_TAG_WHITELIST
                    } else {
                        AdFilterReasonType.UP_TAG_BLACKLIST
                    },
                    matchedText = rule.tags.joinToString("、").ifBlank { rule.displayName },
                )
                return@filter false
            }
            true
        }
    }

    internal suspend fun <T> filterVideoTagsFromCache(
        items: List<T>,
        bvid: (T) -> String,
        asVideoItem: (T) -> VideoItem,
    ): List<T> {
        reloadConfigAsync()
        // 缓存路径只判断全局屏蔽词；配了按 UP 主的白/黑名单时退回全量链路，避免规则失效。
        if (config.upTagRules.isNotEmpty()) return filterVideoTags(items, bvid, asVideoItem)
        return videoTagFilter.filterCached(items, config.blockedTagKeywords, bvid) { item, keyword ->
            filteredCount.incrementAndGet()
            recordFilteredItem(asVideoItem(item), AdFilterReasonType.TAG_KEYWORD, keyword)
        }
    }

    internal suspend fun <T> filterVideoTagsCachedAndPrefetch(
        items: List<T>,
        bvid: (T) -> String,
        asVideoItem: (T) -> VideoItem,
    ): List<T> {
        reloadConfigAsync()
        if (config.upTagRules.isNotEmpty()) return filterVideoTags(items, bvid, asVideoItem)
        return videoTagFilter.filterCachedAndPrefetch(
            items,
            config.blockedTagKeywords,
            bvid,
        ) { item, keyword ->
            filteredCount.incrementAndGet()
            recordFilteredItem(asVideoItem(item), AdFilterReasonType.TAG_KEYWORD, keyword)
        }
    }

    //  配置版本号，用于检测是否需要重载
    @Volatile
    private var configVersion = 0
    @Volatile
    private var lastConfigReloadMs = 0L
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    //  内置广告关键词（强化版）
    private val AD_KEYWORDS = listOf(
        // 商业合作类
        "商业合作", "恰饭", "推广", "广告", "赞助", "植入",
        "合作推广", "品牌合作", "本期合作", "本视频由",
        // 平台推广类
        "官方活动", "官方推荐", "平台活动", "创作激励",
        // 淘宝/电商类
        "淘宝", "天猫", "京东", "拼多多", "双十一", "双11",
        "优惠券", "领券", "限时优惠", "好物推荐", "种草",
        // 游戏推广类
        "新游推荐", "游戏推广", "首发", "公测", "不删档"
    )

    //  标题党关键词（强化版）
    private val CLICKBAIT_KEYWORDS = listOf(
        "震惊", "惊呆了", "太厉害了", "绝了", "离谱", "疯了",
        "价值几万", "价值百万", "价值千万", "一定要看", "必看",
        "看哭了", "泪目", "破防了", "DNA动了", "YYDS",
        "封神", "炸裂", "神作", "预定年度", "史诗级",
        "99%的人不知道", "你一定不知道", "居然是这样",
        "原来是这样", "真相了", "曝光", "揭秘", "独家"
    )

    override suspend fun onEnable() {
        filteredCount.set(0)
        loadConfigSuspend()
        com.android.purebilibili.core.store.ContentFilterRules.setAdFilteringEnabled(true)
        Logger.d(TAG, " 去广告增强v2.0已启用")
        Logger.d(TAG, " 拉黑UP主: ${config.blockedUpNames.size}个, 屏蔽关键词: ${config.blockedKeywords.size}个")
    }

    override suspend fun onDisable() {
        com.android.purebilibili.core.store.ContentFilterRules.setAdFilteringEnabled(false)
        videoTagFilter.cancelPending()
        Logger.d(TAG, "🔴 去广告增强已禁用，本次过滤了 ${filteredCount.getAndSet(0)} 条内容")
    }

    override fun shouldShowItem(item: VideoItem, feedKind: FeedKind): Boolean {
        //  每次过滤前确保配置是最新的
        reloadConfigAsync()

        val title = item.title
        val upName = item.owner.name
        val upMid = item.owner.mid
        val viewCount = item.stat.view

        // 1️⃣ 检查UP主拉黑列表（按名称） - 支持模糊匹配和简繁体
        val blockedName = findBlockedUpName(upName)
        if (blockedName != null) {
            filteredCount.incrementAndGet()
            recordFilteredItem(
                item = item,
                reasonType = AdFilterReasonType.BLOCKED_UP,
                matchedText = blockedName
            )
            Logger.d(TAG, "🚫 拉黑UP主[名称]: $upName - $title (列表: ${config.blockedUpNames})")
            return false
        }

        // 2️⃣ 检查UP主拉黑列表（按MID）
        if (config.blockedUpMids.contains(upMid)) {
            filteredCount.incrementAndGet()
            recordFilteredItem(
                item = item,
                reasonType = AdFilterReasonType.BLOCKED_UP,
                matchedText = upMid.toString()
            )
            Logger.d(TAG, "🚫 拉黑UP主[MID]: $upMid - $title")
            return false
        }

        // 3️⃣ 检测广告/推广关键词
        if (config.filterSponsored) {
            val keyword = AD_KEYWORDS.firstOrNull { title.contains(it, ignoreCase = true) }
            if (keyword != null) {
                filteredCount.incrementAndGet()
                recordFilteredItem(
                    item = item,
                    reasonType = AdFilterReasonType.SPONSORED,
                    matchedText = keyword
                )
                Logger.d(TAG, "🚫 过滤广告: $title (UP: $upName)")
                return false
            }
        }

        // 4️⃣ 检测标题党
        if (config.filterClickbait) {
            val keyword = CLICKBAIT_KEYWORDS.firstOrNull { title.contains(it, ignoreCase = true) }
            if (keyword != null) {
                filteredCount.incrementAndGet()
                recordFilteredItem(
                    item = item,
                    reasonType = AdFilterReasonType.CLICKBAIT,
                    matchedText = keyword
                )
                Logger.d(TAG, "🚫 过滤标题党: $title")
                return false
            }
        }


        // 6️⃣ 过滤低质量视频（播放量过低）
        if (config.filterLowQuality && viewCount > 0 && viewCount < config.minViewCount) {
            filteredCount.incrementAndGet()
            recordFilteredItem(
                item = item,
                reasonType = AdFilterReasonType.LOW_VIEW,
                matchedText = localizedString(R.string.w15_ad_matched_views_fmt, "${viewCount} 播放", viewCount)
            )
            Logger.d(TAG, "🚫 低播放量: $title (播放: $viewCount)")
            return false
        }

        return true
    }

    /**
     *  检查UP主名称是否在拉黑列表中
     * 支持：精确匹配、模糊匹配(contains)、简繁体转换
     */
    private fun isUpNameBlocked(upName: String): Boolean {
        return findBlockedUpName(upName) != null
    }

    private fun findBlockedUpName(upName: String): String? {
        val normalizedUpName = normalizeChineseChars(upName.lowercase())

        return config.blockedUpNames.firstOrNull { blockedName ->
            val normalizedBlocked = normalizeChineseChars(blockedName.lowercase())

            // 精确匹配（忽略大小写和简繁体）
            normalizedUpName == normalizedBlocked ||
            // 模糊匹配：UP名包含拉黑词
            normalizedUpName.contains(normalizedBlocked) ||
            // 模糊匹配：拉黑词包含UP名
            normalizedBlocked.contains(normalizedUpName)
        }
    }

    private fun recordFilteredItem(
        item: VideoItem,
        reasonType: AdFilterReasonType,
        matchedText: String
    ) {
        val reason = when (reasonType) {
            AdFilterReasonType.BLOCKED_UP -> ContentFilterReason.BLOCKED_USER
            AdFilterReasonType.SPONSORED -> ContentFilterReason.SPONSORED
            AdFilterReasonType.CLICKBAIT -> ContentFilterReason.CLICKBAIT
            AdFilterReasonType.CUSTOM_KEYWORD -> ContentFilterReason.AD_TITLE
            AdFilterReasonType.TAG_KEYWORD -> ContentFilterReason.TAG
            AdFilterReasonType.UP_TAG_WHITELIST -> ContentFilterReason.TAG
            AdFilterReasonType.UP_TAG_BLACKLIST -> ContentFilterReason.TAG
            AdFilterReasonType.LOW_VIEW -> ContentFilterReason.PLAY_COUNT
        }
        recordFilteredVideo(item, reason, matchedRule = matchedText)
        val record = buildAdFilterRecord(
            item = item,
            reasonType = reasonType,
            matchedText = matchedText
        )
        ioScope.launch {
            runCatching {
                AdFilterInsightStore.appendRecord(
                    PluginManager.getContext(),
                    enrichAdFilterRecordUpProfile(record)
                )
            }.onFailure { error ->
                Logger.w(TAG, "记录过滤历史失败: ${error.message}")
            }
        }
    }

    private suspend fun enrichAdFilterRecordUpProfile(record: AdFilterRecord): AdFilterRecord {
        if (record.upFaceUrl.isNotBlank() || record.upMid <= 0L) return record
        val profile = fetchAdFilterUpProfileByMid(
            mid = record.upMid,
            fallbackName = record.upName
        ) ?: return record
        return record.copy(
            upName = record.upName.ifBlank { profile.name },
            upFaceUrl = profile.faceUrl,
            upMid = record.upMid.takeIf { it > 0L } ?: profile.mid
        )
    }

    /**
     *  简繁体字符转换表
     * 常用字符的简体→繁体映射，方便双向比较
     */
    private val SIMPLIFIED_TO_TRADITIONAL = mapOf(
        '说' to '說', '话' to '話', '语' to '語', '请' to '請', '让' to '讓',
        '这' to '這', '那' to '那', '哪' to '哪', '谁' to '誰', '什' to '什',
        '时' to '時', '间' to '間', '门' to '門', '网' to '網', '电' to '電',
        '视' to '視', '频' to '頻', '机' to '機', '会' to '會', '员' to '員',
        '学' to '學', '习' to '習', '写' to '寫', '画' to '畫', '图' to '圖',
        '书' to '書', '读' to '讀', '听' to '聽', '看' to '看', '见' to '見',
        '现' to '現', '发' to '發', '开' to '開', '关' to '關', '头' to '頭',
        '脑' to '腦', '乐' to '樂', '欢' to '歡', '爱' to '愛', '国' to '國',
        '华' to '華', '东' to '東', '车' to '車', '马' to '馬', '鸟' to '鳥'
    )

    /**
     * 将字符串中的繁体字统一转换为简体字（用于比较）
     */
    private fun normalizeChineseChars(text: String): String {
        val traditionalToSimplified = SIMPLIFIED_TO_TRADITIONAL.entries.associate { it.value to it.key }
        return text.map { char ->
            traditionalToSimplified[char] ?: char
        }.joinToString("")
    }

    suspend fun blockUploader(name: String, mid: Long) {
        com.android.purebilibili.data.repository.BlockedUpRepository.getInstance(PluginManager.getContext())
            .blockUp(mid, name, "")
    }

    suspend fun unblockUploader(name: String, mid: Long) {
        com.android.purebilibili.data.repository.BlockedUpRepository.getInstance(PluginManager.getContext())
            .unblockUp(mid)
    }

    private suspend fun loadConfigSuspend() {
        val context = PluginManager.getContext()
        PluginStore.getConfigJson(context, id)?.let { config = Json.decodeFromString<AdFilterConfig>(it) }
        com.android.purebilibili.core.store.ContentFilterRules.migrateAdKeywords(context, config.blockedKeywords)
        val users = com.android.purebilibili.data.repository.BlockedUpRepository.getInstance(context)
        val existing = users.getAllBlockedUps().first().mapTo(hashSetOf()) { it.mid }
        config.blockedUpMids.forEach { mid ->
            if (mid > 0L && mid !in existing) users.blockUp(mid, "UID:$mid", "")
        }
        if (config.blockedKeywords.isNotEmpty() || config.blockedUpMids.isNotEmpty()) {
            config = config.copy(blockedKeywords = emptyList(), blockedUpMids = emptyList())
            PluginStore.setConfigJson(context, id, Json.encodeToString(config))
        }
    }

    /**
     *  同步重载配置
     * 确保每次过滤使用最新的拉黑列表
     */
    private fun reloadConfigAsync() {
        val now = System.currentTimeMillis()
        if (now - lastConfigReloadMs < 1000L) return
        lastConfigReloadMs = now

        ioScope.launch {
            try {
                val context = PluginManager.getContext()
                val jsonStr = PluginStore.getConfigJson(context, id)
                if (jsonStr != null) {
                    val newConfig = Json.decodeFromString<AdFilterConfig>(jsonStr)
                    // 只有配置真的变了才更新
                    if (newConfig != config) {
                        val tagRulesChanged = newConfig.blockedTagKeywords != config.blockedTagKeywords
                        config = newConfig
                        configVersion++
                        if (tagRulesChanged) {
                            videoTagFilter.cancelPending()
                        }
                        Logger.d(TAG, " 配置已重载 v$configVersion: 拉黑UP主=${config.blockedUpNames}")
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 静默失败，使用现有配置
            }
        }
    }

    @Composable
    override fun SettingsContent() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var filterSponsored by remember { mutableStateOf(config.filterSponsored) }
        var filterClickbait by remember { mutableStateOf(config.filterClickbait) }
        var filterLowQuality by remember { mutableStateOf(config.filterLowQuality) }
        var blockedUpNames by remember { mutableStateOf(config.blockedUpNames) }
        var blockedTagKeywords by remember { mutableStateOf(config.blockedTagKeywords) }
        var upTagRules by remember { mutableStateOf(config.upTagRules) }
        var strictUpTagWhitelist by remember { mutableStateOf(config.strictUpTagWhitelist) }
        var upListExpanded by remember { mutableStateOf(false) }
        var tagKeywordListExpanded by remember { mutableStateOf(false) }
        var upTagRuleListExpanded by remember { mutableStateOf(false) }
        var insightRecords by remember { mutableStateOf<List<AdFilterRecord>>(emptyList()) }
        var cachedUpProfiles by remember { mutableStateOf<List<AdFilterUpProfile>>(emptyList()) }

        // 输入对话框状态
        var showAddUpDialog by remember { mutableStateOf(false) }
        var showAddTagKeywordDialog by remember { mutableStateOf(false) }
        var showAddUpTagRuleDialog by remember { mutableStateOf(false) }
        var editingUpTagRule by remember { mutableStateOf<UpTagRule?>(null) }
        var upTagPresetName by remember { mutableStateOf("") }
        var inputText by remember { mutableStateOf("") }
        var upTagTargetInput by remember { mutableStateOf("") }
        var upTagTagsInput by remember { mutableStateOf("") }
        var upTagWhitelistMode by remember { mutableStateOf(false) }
        fun persistConfig(updatedConfig: AdFilterConfig) {
            config = updatedConfig
            scope.launch { PluginStore.setConfigJson(context, id, Json.encodeToString(updatedConfig)) }
        }

        // 打开规则编辑器：rule 非空是编辑已有规则，否则新增；presetMid/presetName 供 UP 主页入口带入身份。
        fun openUpTagRuleEditor(rule: UpTagRule?, presetMid: Long = 0L, presetName: String = "") {
            editingUpTagRule = rule
            upTagTargetInput = when {
                rule != null && rule.mid > 0L -> rule.mid.toString()
                rule != null -> rule.upName
                presetMid > 0L -> presetMid.toString()
                else -> ""
            }
            upTagTagsInput = rule?.tags?.joinToString(", ").orEmpty()
            upTagWhitelistMode = rule?.mode == UpTagRuleMode.WHITELIST
            upTagPresetName = rule?.displayName ?: presetName.trim()
            showAddUpTagRuleDialog = true
        }

        // 加载配置
        LaunchedEffect(Unit) {
            loadConfigSuspend()
            filterSponsored = config.filterSponsored
            filterClickbait = config.filterClickbait
            filterLowQuality = config.filterLowQuality
            blockedUpNames = config.blockedUpNames
            blockedTagKeywords = config.blockedTagKeywords
            upTagRules = config.upTagRules
            strictUpTagWhitelist = config.strictUpTagWhitelist
            insightRecords = AdFilterInsightStore.readRecords(context)
            cachedUpProfiles = AdFilterInsightStore.readUpProfiles(context)
            cachedUpProfiles = refreshMissingAdFilterUpProfiles(
                context = context,
                records = insightRecords,
                blockedUpNames = blockedUpNames,
                cachedUpProfiles = cachedUpProfiles
            )
            // 从 UP 主页「推流管理」进来的：直接打开该 UP 的规则编辑（已有规则就进编辑态）。
            AdFilterUpTagShortcut.consume()?.let { request ->
                openUpTagRuleEditor(
                    rule = upTagRules.firstOrNull { it.mid == request.mid && it.mid > 0L },
                    presetMid = request.mid,
                    presetName = request.upName,
                )
            }
        }
        val insightSummary = remember(insightRecords, blockedUpNames, cachedUpProfiles) {
            resolveAdFilterInsightSummary(
                records = insightRecords,
                blockedUpNames = blockedUpNames,
                cachedUpProfiles = cachedUpProfiles
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            // ========== 过滤开关 ==========

            // 商业合作过滤
            AppSwitchPreference(
                icon = Icons.Outlined.Close,
                title = stringResource(R.string.w15_ad_filter_promo),
                subtitle = stringResource(R.string.w15_ad_filter_promo_sub),
                checked = filterSponsored,
                onCheckedChange = { newValue ->
                    filterSponsored = newValue
                    config = config.copy(filterSponsored = newValue)
                    scope.launch { PluginStore.setConfigJson(context, id, Json.encodeToString(config)) }
                },
                iconTint = AppContentColors.error()
            )

            AppHorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(0.5f))

            // 标题党过滤
            AppSwitchPreference(
                icon = Icons.Outlined.Star,
                title = stringResource(R.string.w15_ad_filter_clickbait),
                subtitle = stringResource(R.string.w15_ad_filter_clickbait_sub),
                checked = filterClickbait,
                onCheckedChange = { newValue ->
                    filterClickbait = newValue
                    config = config.copy(filterClickbait = newValue)
                    scope.launch { PluginStore.setConfigJson(context, id, Json.encodeToString(config)) }
                },
                iconTint = MaterialTheme.colorScheme.tertiary
            )

            AppHorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(0.5f))

            // 低质量过滤
            AppSwitchPreference(
                icon = Icons.Outlined.Close,
                title = stringResource(R.string.w15_ad_filter_low_view),
                subtitle = stringResource(R.string.w15_ad_filter_low_view_sub),
                checked = filterLowQuality,
                onCheckedChange = { newValue ->
                    filterLowQuality = newValue
                    config = config.copy(filterLowQuality = newValue)
                    scope.launch { PluginStore.setConfigJson(context, id, Json.encodeToString(config)) }
                },
                iconTint = AppContentColors.secondaryText()
            )

            Spacer(modifier = Modifier.height(16.dp))

            AdFilterInsightPanel(summary = insightSummary)

            Spacer(modifier = Modifier.height(16.dp))

            AdFilterCustomListSection(
                title = stringResource(R.string.w15_ad_up_blocklist),
                items = blockedUpNames,
                blockedUpProfiles = insightSummary.blockedUpProfiles,
                emptyText = stringResource(R.string.w15_ad_no_blocked_ups),
                expanded = upListExpanded,
                icon = Icons.Outlined.Person,
                itemIconTint = AppContentColors.error(),
                addButtonText = stringResource(R.string.w15_ad_add_blocked_up),
                onExpandedChange = { upListExpanded = it },
                onAddClick = { showAddUpDialog = true },
                onRemove = { name ->
                    blockedUpNames = removeAdFilterCustomListItem(blockedUpNames, name)
                    persistConfig(config.copy(blockedUpNames = blockedUpNames))
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            SharedContentFilterPreferences()

            AdFilterCustomListSection(
                title = stringResource(R.string.w15_ad_tag_blocklist),
                items = blockedTagKeywords,
                emptyText = stringResource(R.string.w15_ad_no_blocked_tags),
                expanded = tagKeywordListExpanded,
                icon = Icons.Outlined.Tag,
                itemIconTint = AppContentColors.error(),
                addButtonText = stringResource(R.string.w15_ad_add_blocked_tag),
                onExpandedChange = { tagKeywordListExpanded = it },
                onAddClick = { showAddTagKeywordDialog = true },
                onRemove = { keyword ->
                    blockedTagKeywords = removeAdFilterCustomListItem(blockedTagKeywords, keyword)
                    persistConfig(config.copy(blockedTagKeywords = blockedTagKeywords))
                },
            )
            AppText(
                text = stringResource(R.string.w15_ad_tag_note),
                style = MaterialTheme.typography.bodySmall,
                color = AppContentColors.secondaryText(),
            )

            Spacer(modifier = Modifier.height(16.dp))

            AdFilterUpTagRuleSection(
                rules = upTagRules,
                emptyText = stringResource(R.string.w15_ad_no_up_tag_rules),
                addButtonText = stringResource(R.string.w15_ad_add_up_tag_rule),
                expanded = upTagRuleListExpanded,
                onExpandedChange = { upTagRuleListExpanded = it },
                onAddClick = { openUpTagRuleEditor(null) },
                onEdit = { rule -> openUpTagRuleEditor(rule) },
                onRemove = { rule ->
                    upTagRules = upTagRules - rule
                    persistConfig(config.copy(upTagRules = upTagRules))
                },
            )
            AppText(
                text = stringResource(R.string.w15_ad_up_tag_note),
                style = MaterialTheme.typography.bodySmall,
                color = AppContentColors.secondaryText(),
            )
            AppSwitchPreference(
                icon = Icons.Outlined.Check,
                title = stringResource(R.string.w15_ad_up_tag_strict),
                subtitle = stringResource(R.string.w15_ad_up_tag_strict_sub),
                checked = strictUpTagWhitelist,
                onCheckedChange = { newValue ->
                    strictUpTagWhitelist = newValue
                    persistConfig(config.copy(strictUpTagWhitelist = newValue))
                },
                iconTint = AppContentColors.secondaryText()
            )
        }

        // ========== 对话框 ==========

        // 添加UP主对话框
        if (showAddUpDialog) {
            AppAlertDialog(
                onDismissRequest = { showAddUpDialog = false; inputText = "" },
                title = { AppText(stringResource(R.string.w15_ad_add_blocked_up)) },
                text = {
                    AppOutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        label = { AppText(stringResource(R.string.w15_ad_up_name_label)) },
                        placeholder = { AppText(stringResource(R.string.w15_ad_up_name_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    AppDialogAction(
                        onClick = {
                            if (inputText.isNotBlank()) {
                                blockedUpNames = blockedUpNames + inputText.trim()
                                persistConfig(config.copy(blockedUpNames = blockedUpNames))
                                scope.launch {
                                    cachedUpProfiles = refreshMissingAdFilterUpProfiles(
                                        context = context,
                                        records = insightRecords,
                                        blockedUpNames = blockedUpNames,
                                        cachedUpProfiles = cachedUpProfiles
                                    )
                                }
                            }
                            showAddUpDialog = false
                            inputText = ""
                        }
                    ) { AppText(stringResource(R.string.w15_add)) }
                },
                dismissButton = {
                    AppDialogAction(onClick = { showAddUpDialog = false; inputText = "" }) { AppText(stringResource(R.string.w15_cancel)) }
                }
            )
        }

        // 标签词编辑不影响统一管理的标题屏蔽词。
        if (showAddTagKeywordDialog) {
            fun dismissKeywordDialog() {
                showAddTagKeywordDialog = false
                inputText = ""
            }
            AppAlertDialog(
                onDismissRequest = ::dismissKeywordDialog,
                title = { AppText(stringResource(R.string.w15_ad_add_blocked_tag)) },
                text = {
                    AppOutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        label = { AppText(stringResource(R.string.w15_ad_tag_kw_label)) },
                        placeholder = { AppText(stringResource(R.string.w15_ad_tag_kw_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    AppDialogAction(
                        onClick = {
                            if (inputText.isNotBlank()) {
                                val keyword = inputText.trim()
                                if (blockedTagKeywords.none { it.equals(keyword, ignoreCase = true) }) {
                                    blockedTagKeywords = blockedTagKeywords + keyword
                                    persistConfig(config.copy(blockedTagKeywords = blockedTagKeywords))
                                }
                            }
                            dismissKeywordDialog()
                        }
                    ) { AppText(stringResource(R.string.w15_add)) }
                },
                dismissButton = {
                    AppDialogAction(onClick = ::dismissKeywordDialog) { AppText(stringResource(R.string.w15_cancel)) }
                }
            )
        }

        // 按 UP 主标签规则：一次配一个 UP 主 + 一组标签 + 白/黑名单模式；编辑已有规则时锁定 UP 身份。
        if (showAddUpTagRuleDialog) {
            val editingRule = editingUpTagRule
            fun dismissUpTagRuleDialog() {
                showAddUpTagRuleDialog = false
                editingUpTagRule = null
                upTagPresetName = ""
                upTagTargetInput = ""
                upTagTagsInput = ""
                upTagWhitelistMode = false
            }
            fun saveUpTagRule() {
                val target = upTagTargetInput.trim()
                val tags = parseUpTagKeywords(upTagTagsInput)
                if (target.isNotEmpty() && tags.isNotEmpty()) {
                    val mid = target.toLongOrNull()?.takeIf { it > 0L } ?: 0L
                    val newRule = UpTagRule(
                        mid = mid,
                        upName = if (mid > 0L) "" else target,
                        mode = if (upTagWhitelistMode) UpTagRuleMode.WHITELIST else UpTagRuleMode.BLACKLIST,
                        tags = tags,
                    )
                    upTagRules = upsertUpTagRule(upTagRules, newRule, replacing = editingRule)
                    persistConfig(config.copy(upTagRules = upTagRules))
                }
                dismissUpTagRuleDialog()
            }
            AppAlertDialog(
                onDismissRequest = ::dismissUpTagRuleDialog,
                title = {
                    AppText(
                        stringResource(
                            if (editingRule != null) {
                                R.string.w15_ad_edit_up_tag_rule
                            } else {
                                R.string.w15_ad_add_up_tag_rule
                            }
                        )
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (editingRule != null) {
                            AppText(
                                text = editingRule.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppContentColors.primaryText()
                            )
                            AppText(
                                text = if (editingRule.mid > 0L) {
                                    "UID ${editingRule.mid}"
                                } else {
                                    stringResource(R.string.w15_ad_up_tag_match_by_name)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = AppContentColors.secondaryText()
                            )
                        } else {
                            AppOutlinedTextField(
                                value = upTagTargetInput,
                                onValueChange = { upTagTargetInput = it },
                                label = { AppText(stringResource(R.string.w15_ad_up_tag_target_label)) },
                                placeholder = { AppText(stringResource(R.string.w15_ad_up_tag_target_hint)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (upTagPresetName.isNotBlank()) {
                                AppText(
                                    text = upTagPresetName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AppContentColors.secondaryText()
                                )
                            }
                        }
                        AppOutlinedTextField(
                            value = upTagTagsInput,
                            onValueChange = { upTagTagsInput = it },
                            label = { AppText(stringResource(R.string.w15_ad_up_tag_tags_label)) },
                            placeholder = { AppText(stringResource(R.string.w15_ad_up_tag_tags_hint)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        AppText(
                            text = stringResource(R.string.w15_ad_up_tag_mode_title),
                            style = MaterialTheme.typography.bodySmall,
                            color = AppContentColors.secondaryText()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppFilterChip(
                                selected = !upTagWhitelistMode,
                                onClick = { upTagWhitelistMode = false },
                                label = { AppText(stringResource(R.string.w15_ad_up_tag_mode_blacklist)) }
                            )
                            AppFilterChip(
                                selected = upTagWhitelistMode,
                                onClick = { upTagWhitelistMode = true },
                                label = { AppText(stringResource(R.string.w15_ad_up_tag_mode_whitelist)) }
                            )
                        }
                    }
                },
                confirmButton = {
                    AppTextButton(onClick = ::saveUpTagRule) {
                        AppText(stringResource(if (editingRule != null) R.string.w15_save else R.string.w15_add))
                    }
                },
                dismissButton = {
                    AppTextButton(onClick = ::dismissUpTagRuleDialog) { AppText(stringResource(R.string.w15_cancel)) }
                }
            )
        }
    }
}

/** 标签输入按逗号、顿号、空白拆开，去重并保持顺序。 */
internal fun parseUpTagKeywords(text: String): List<String> =
    text.split(',', '，', '、', ' ', '\n', '\t')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy { it.lowercase() }

/**
 * 写入一条 UP 主标签规则。
 *
 * [replacing] 非空表示编辑已有规则：先按原身份移除该条，再按新身份插入，
 * 这样改名或改 UID 都不会留下旧条目；同身份重复保存则原地替换，保持列表顺序。
 */
internal fun upsertUpTagRule(
    rules: List<UpTagRule>,
    newRule: UpTagRule,
    replacing: UpTagRule? = null,
): List<UpTagRule> {
    val base = if (replacing == null || replacing.sameUpTagTarget(newRule)) {
        rules
    } else {
        rules.filterNot { it.sameUpTagTarget(replacing) }
    }
    val index = base.indexOfFirst { it.sameUpTagTarget(newRule) }
    return if (index >= 0) {
        base.toMutableList().apply { set(index, newRule) }
    } else {
        base + newRule
    }
}

private fun UpTagRule.sameUpTagTarget(other: UpTagRule): Boolean =
    mid == other.mid && displayName == other.displayName

private suspend fun refreshMissingAdFilterUpProfiles(
    context: Context,
    records: List<AdFilterRecord>,
    blockedUpNames: List<String>,
    cachedUpProfiles: List<AdFilterUpProfile>
): List<AdFilterUpProfile> = withContext(Dispatchers.IO) {
    val knownProfiles = resolveAdFilterKnownUpProfiles(
        records = records,
        cachedUpProfiles = cachedUpProfiles
    )
    val recordCandidates = records
        .sortedByDescending { it.timestampMs }
        .filter { record ->
            record.upName.isNotBlank() &&
                resolveAdFilterRecordUpFaceUrl(record, knownProfiles).isBlank()
        }
        .map { record -> record.upName to record.upMid }
    val blockedCandidates = blockedUpNames.map { name -> name to 0L }
    val missingCandidates = (recordCandidates + blockedCandidates)
        .distinctBy { (name, mid) ->
            if (mid > 0L) "mid:$mid" else "name:${name.lowercase()}"
        }
        .filter { (name, mid) ->
            findAdFilterProfileForRefresh(knownProfiles, name, mid)?.faceUrl.isNullOrBlank()
        }
        .take(AD_FILTER_PROFILE_REFRESH_LIMIT)

    val refreshedProfiles = missingCandidates.mapNotNull { (name, mid) ->
        when {
            mid > 0L -> fetchAdFilterUpProfileByMid(mid = mid, fallbackName = name)
            else -> fetchAdFilterUpProfileByName(name)
        }
    }
    if (refreshedProfiles.isNotEmpty()) {
        AdFilterInsightStore.upsertUpProfiles(context, refreshedProfiles)
    }
    AdFilterInsightStore.readUpProfiles(context)
}

private suspend fun fetchAdFilterUpProfileByMid(
    mid: Long,
    fallbackName: String
): AdFilterUpProfile? {
    if (mid <= 0L) return null
    val response = runCatching {
        NetworkModule.api.getUserCard(mid = mid, photo = true)
    }.getOrNull()
    val card = response?.data?.card
    if (response?.code != 0 || card == null) return null
    val name = card.name.ifBlank { fallbackName }
    if (name.isBlank() && card.face.isBlank()) return null
    return AdFilterUpProfile(
        name = name,
        faceUrl = card.face,
        mid = card.mid.toLongOrNull() ?: mid,
        updatedAtMs = System.currentTimeMillis()
    )
}

private suspend fun fetchAdFilterUpProfileByName(name: String): AdFilterUpProfile? {
    val trimmedName = name.trim()
    if (trimmedName.isBlank()) return null
    val result = SearchRepository.searchUp(keyword = trimmedName, page = 1).getOrNull()?.first.orEmpty()
    val matched = result.firstOrNull { it.uname.equals(trimmedName, ignoreCase = true) }
        ?: result.firstOrNull { item ->
            item.uname.contains(trimmedName, ignoreCase = true) ||
                trimmedName.contains(item.uname, ignoreCase = true)
        }
        ?: return null
    val searchProfile = AdFilterUpProfile(
        name = matched.uname.ifBlank { trimmedName },
        faceUrl = matched.upic,
        mid = matched.mid,
        updatedAtMs = System.currentTimeMillis()
    )
    if (searchProfile.faceUrl.isNotBlank() || searchProfile.mid <= 0L) {
        return searchProfile
    }
    return fetchAdFilterUpProfileByMid(
        mid = searchProfile.mid,
        fallbackName = searchProfile.name
    ) ?: searchProfile
}

private fun findAdFilterProfileForRefresh(
    profiles: List<AdFilterUpProfile>,
    name: String,
    mid: Long
): AdFilterUpProfile? {
    return profiles.firstOrNull { profile ->
        mid > 0L && profile.mid == mid
    } ?: profiles.firstOrNull { profile ->
        profile.name.equals(name, ignoreCase = true)
    }
}

@Composable
private fun AdFilterInsightPanel(summary: AdFilterInsightSummary) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.container(ContainerLevel.Card))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AppText(
                    text = stringResource(R.string.w15_ad_filter_effect),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = AppContentColors.primaryText()
                )
                AppText(
                    text = stringResource(R.string.w15_ad_recent_hidden_desc),
                    style = MaterialTheme.typography.labelMedium,
                    color = AppContentColors.secondaryText()
                )
            }
            AppSurface(
                shape = AppShapes.container(ContainerLevel.Pill),
                color = AppContentColors.accent().copy(alpha = 0.12f)
            ) {
                AppText(
                    text = stringResource(R.string.w15_count_records_fmt, summary.totalFilteredCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = AppContentColors.accent(),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdFilterStatTile(
                title = stringResource(R.string.w15_ad_reason_blocked_up),
                value = "${summary.blockedUpCount}",
                modifier = Modifier.weight(1f)
            )
            AdFilterStatTile(
                title = stringResource(R.string.w15_ad_reason_sponsored),
                value = "${summary.sponsoredRecords.size}",
                modifier = Modifier.weight(1f)
            )
            AdFilterStatTile(
                title = stringResource(R.string.w15_ad_reason_clickbait),
                value = "${summary.clickbaitRecords.size}",
                modifier = Modifier.weight(1f)
            )
            AdFilterStatTile(
                title = stringResource(R.string.w15_ad_low_view_short),
                value = "${summary.lowViewRecords.size}",
                modifier = Modifier.weight(1f)
            )
        }

        AdFilterRecordSection(
            title = stringResource(R.string.w15_ad_filter_promo),
            emptyText = stringResource(R.string.w15_ad_empty_promo),
            records = summary.sponsoredRecords,
            upProfiles = summary.upProfiles
        )
        AdFilterRecordSection(
            title = stringResource(R.string.w15_ad_filter_clickbait),
            emptyText = stringResource(R.string.w15_ad_empty_clickbait),
            records = summary.clickbaitRecords,
            upProfiles = summary.upProfiles
        )
        AdFilterRecordSection(
            title = stringResource(R.string.w15_ad_filter_low_view),
            emptyText = stringResource(R.string.w15_ad_empty_low_view),
            records = summary.lowViewRecords,
            upProfiles = summary.upProfiles
        )
        AdFilterRecordSection(
            title = stringResource(R.string.w15_ad_custom_title_tag),
            emptyText = stringResource(R.string.w15_ad_empty_kw),
            records = summary.customKeywordRecords,
            upProfiles = summary.upProfiles
        )
    }
}

@Composable
private fun AdFilterStatTile(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(AppShapes.container(ContainerLevel.Card))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        AppText(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = AppContentColors.secondaryText(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        AppText(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = AppContentColors.primaryText(),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun AdFilterRecordSection(
    title: String,
    emptyText: String,
    records: List<AdFilterRecord>,
    upProfiles: List<AdFilterUpProfile>
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppText(
            text = title,
            style = com.android.purebilibili.core.ui.appSectionLabelTextStyle(),
            color = AppContentColors.accent(),
            fontWeight = FontWeight.SemiBold
        )
        if (records.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.container(ContainerLevel.Card))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.58f))
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                AppText(
                    text = emptyText,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppContentColors.secondaryText()
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                records.take(3).forEach { record ->
                    AdFilterRecordCard(
                        record = record,
                        upFaceUrl = resolveAdFilterRecordUpFaceUrl(record, upProfiles)
                    )
                }
            }
        }
    }
}

@Composable
private fun AdFilterRecordCard(
    record: AdFilterRecord,
    upFaceUrl: String
) {
    val lfmtContext = androidx.compose.ui.platform.LocalContext.current
    val context = LocalContext.current
    var showDetailDialog by remember(record.timestampMs, record.bvid, record.videoTitle) {
        mutableStateOf(false)
    }
    if (showDetailDialog) {
        AdFilterRecordDetailDialog(
            record = record,
            onDismiss = { showDetailDialog = false }
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.container(ContainerLevel.Card))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
            .appCombinedClickable(
                onClick = {},
                onLongClick = { showDetailDialog = true }
            )
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PageAwareAsyncImage(
            model = ImageRequest.Builder(context)
                .data(FormatUtils.fixImageUrl(record.videoCoverUrl))
                .crossfade(true)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(92.dp)
                .aspectRatio(16f / 9f)
                .clip(AppShapes.container(ContainerLevel.Chip))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            AppText(
                text = record.videoTitle.ifBlank { stringResource(R.string.w15_unknown_video) },
                style = MaterialTheme.typography.bodyMedium,
                color = AppContentColors.primaryText(),
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PageAwareAsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(FormatUtils.fixImageUrl(upFaceUrl))
                        .crossfade(true)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
                AppText(
                    text = record.upName.ifBlank { stringResource(R.string.w15_unknown_up) },
                    style = MaterialTheme.typography.labelMedium,
                    color = AppContentColors.secondaryText(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AdFilterChip(text = record.reasonLabel)
                if (record.matchedText.isNotBlank()) {
                    AdFilterChip(text = record.matchedText)
                }
            }
            AppText(
                text = stringResource(R.string.w15_ad_views_fmt, com.android.purebilibili.core.util.LocalizedFormatUtils.formatStat(lfmtContext, record.viewCount.toLong())),
                style = MaterialTheme.typography.labelSmall,
                color = AppContentColors.secondaryText()
            )
        }
    }
}

@Composable
private fun AdFilterRecordDetailDialog(
    record: AdFilterRecord,
    onDismiss: () -> Unit
) {
    val lfmtContext = androidx.compose.ui.platform.LocalContext.current
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(R.string.w15_ad_detail_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AdFilterDetailLine(stringResource(R.string.w15_video), record.videoTitle.ifBlank { stringResource(R.string.w15_unknown_video) })
                AdFilterDetailLine(stringResource(R.string.w15_up_spaced), record.upName.ifBlank { stringResource(R.string.w15_unknown_up) })
                AdFilterDetailLine(stringResource(R.string.w15_ad_filter_type), record.reasonLabel)
                if (record.matchedText.isNotBlank()) {
                    AdFilterDetailLine(stringResource(R.string.w15_ad_matched_text), record.matchedText)
                }
                AdFilterDetailLine(stringResource(R.string.w15_ad_view_count), com.android.purebilibili.core.util.LocalizedFormatUtils.formatStat(lfmtContext, record.viewCount.toLong()))
                AdFilterDetailLine(stringResource(R.string.w15_ad_filter_time), formatAdFilterEventTime(record.timestampMs))
                if (record.bvid.isNotBlank()) {
                    AdFilterDetailLine("BVID", record.bvid)
                }
            }
        },
        confirmButton = {
            AppDialogAction(onClick = onDismiss) {
                AppText(stringResource(R.string.w15_got_it))
            }
        }
    )
}

@Composable
private fun AdFilterDetailLine(
    label: String,
    value: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AppText(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = AppContentColors.secondaryText()
        )
        AppText(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = AppContentColors.primaryText()
        )
    }
}

@Composable
private fun AdFilterChip(text: String) {
    AppSurface(
        shape = AppShapes.container(ContainerLevel.Pill),
        color = AppContentColors.accent().copy(alpha = 0.1f)
    ) {
        AppText(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = AppContentColors.accent(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun AdFilterListItemAvatar(
    icon: ImageVector,
    tint: Color,
    faceUrl: String
) {
    val context = LocalContext.current
    if (faceUrl.isNotBlank()) {
        PageAwareAsyncImage(
            model = ImageRequest.Builder(context)
                .data(FormatUtils.fixImageUrl(faceUrl))
                .crossfade(true)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
    } else {
        AppIcon(
            icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun AdFilterCustomListSection(
    title: String,
    items: List<String>,
    blockedUpProfiles: List<AdFilterBlockedUpProfile> = emptyList(),
    emptyText: String,
    expanded: Boolean,
    icon: ImageVector,
    itemIconTint: Color,
    addButtonText: String,
    onExpandedChange: (Boolean) -> Unit,
    onAddClick: () -> Unit,
    onRemove: (String) -> Unit
) {
    val summary = remember(items, emptyText) {
        resolveAdFilterCustomListSummary(items = items, emptyText = emptyText)
    }
    val visibleItems = remember(items, expanded) {
        resolveAdFilterCustomListVisibleItems(items = items, expanded = expanded)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppShapes.container(ContainerLevel.Field))
                .clickable { onExpandedChange(!expanded) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppText(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = AppContentColors.accent(),
                modifier = Modifier.weight(1f)
            )
            AppSurface(
                shape = AppShapes.container(ContainerLevel.Pill),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.68f)
            ) {
                AppText(
                    text = summary.countText,
                    style = MaterialTheme.typography.labelMedium,
                    color = AppContentColors.secondaryText(),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            AppIcon(
                imageVector = if (expanded) {
                    Icons.Outlined.KeyboardArrowUp
                } else {
                    Icons.Outlined.KeyboardArrowDown
                },
                contentDescription = stringResource(if (expanded) R.string.w15_collapse_title_fmt else R.string.w15_expand_title_fmt, title),
                tint = AppContentColors.secondaryText().copy(alpha = 0.68f),
                modifier = Modifier
                    .padding(start = 6.dp)
                    .size(18.dp)
            )
        }

        AppText(
            text = summary.previewText,
            style = MaterialTheme.typography.bodySmall,
            color = AppContentColors.secondaryText(),
            modifier = Modifier.padding(bottom = if (summary.hiddenCountText == null) 0.dp else 2.dp)
        )

        if (!expanded) {
            summary.hiddenCountText?.let { hiddenCountText ->
                AppText(
                    text = hiddenCountText,
                    style = MaterialTheme.typography.labelSmall,
                    color = AppContentColors.accent().copy(alpha = 0.72f)
                )
            }
        }

        if (expanded && visibleItems.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                visibleItems.forEach { item ->
                    val blockedUpProfile = blockedUpProfiles.firstOrNull { it.name == item }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AdFilterListItemAvatar(
                            icon = icon,
                            tint = itemIconTint,
                            faceUrl = blockedUpProfile?.faceUrl.orEmpty()
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            AppText(
                                text = item,
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppContentColors.primaryText(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (blockedUpProfile != null && blockedUpProfile.filteredCount > 0) {
                                AppText(
                                    text = stringResource(R.string.w15_ad_filtered_count_fmt, blockedUpProfile.filteredCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AppContentColors.secondaryText()
                                )
                            }
                        }
                        AppIconButton(
                            onClick = { onRemove(item) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            AppIcon(
                                Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.w15_remove_item_fmt, item),
                                tint = AppContentColors.secondaryText(),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        AppOutlinedButton(
            onClick = onAddClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            AppIcon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            AppText(addButtonText)
        }
    }
}

/**
 * 按 UP 主标签规则的列表区块：标题 + 数量 + 预览，展开后逐条显示「UP 主 · 模式：标签」。
 */
@Composable
private fun AdFilterUpTagRuleSection(
    rules: List<UpTagRule>,
    emptyText: String,
    addButtonText: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onAddClick: () -> Unit,
    onEdit: (UpTagRule) -> Unit,
    onRemove: (UpTagRule) -> Unit,
) {
    val summary = remember(rules, emptyText) {
        val preview = if (rules.isEmpty()) {
            emptyText
        } else {
            rules.take(AD_FILTER_CUSTOM_LIST_PREVIEW_LIMIT).joinToString("、") { rule ->
                localizedString(
                    R.string.w15_ad_up_tag_rule_summary_fmt,
                    "${rule.displayName} · ${rule.mode.label()}：${rule.tags.joinToString("/")}",
                    rule.displayName,
                    rule.mode.label(),
                    rule.tags.joinToString("/"),
                )
            }
        }
        val hiddenCount = (rules.size - AD_FILTER_CUSTOM_LIST_PREVIEW_LIMIT).coerceAtLeast(0)
        AdFilterCustomListSummary(
            countText = localizedString(R.string.w15_ad_count_items_fmt, "${rules.size} 个", rules.size),
            previewText = preview,
            hiddenCountText = if (hiddenCount > 0) {
                localizedString(R.string.w15_ad_hidden_more_fmt, "还有 $hiddenCount 个，展开查看全部", hiddenCount)
            } else {
                null
            }
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppShapes.container(ContainerLevel.Field))
                .clickable { onExpandedChange(!expanded) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppText(
                text = stringResource(R.string.w15_ad_up_tag_rules),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = AppContentColors.accent(),
                modifier = Modifier.weight(1f)
            )
            AppSurface(
                shape = AppShapes.container(ContainerLevel.Pill),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.68f)
            ) {
                AppText(
                    text = summary.countText,
                    style = MaterialTheme.typography.labelMedium,
                    color = AppContentColors.secondaryText(),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            AppIcon(
                imageVector = if (expanded) {
                    Icons.Outlined.KeyboardArrowUp
                } else {
                    Icons.Outlined.KeyboardArrowDown
                },
                contentDescription = stringResource(
                    if (expanded) R.string.w15_collapse_title_fmt else R.string.w15_expand_title_fmt,
                    stringResource(R.string.w15_ad_up_tag_rules)
                ),
                tint = AppContentColors.secondaryText().copy(alpha = 0.68f),
                modifier = Modifier
                    .padding(start = 6.dp)
                    .size(18.dp)
            )
        }

        AppText(
            text = summary.previewText,
            style = MaterialTheme.typography.bodySmall,
            color = AppContentColors.secondaryText(),
            modifier = Modifier.padding(bottom = if (summary.hiddenCountText == null) 0.dp else 2.dp)
        )

        if (!expanded) {
            summary.hiddenCountText?.let { hiddenCountText ->
                AppText(
                    text = hiddenCountText,
                    style = MaterialTheme.typography.labelSmall,
                    color = AppContentColors.accent().copy(alpha = 0.72f)
                )
            }
        }

        if (expanded && rules.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                rules.forEach { rule ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppShapes.container(ContainerLevel.Pill))
                            .clickable { onEdit(rule) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AdFilterListItemAvatar(
                            icon = Icons.Outlined.Person,
                            tint = AppContentColors.accent(),
                            faceUrl = "",
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            AppText(
                                text = rule.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppContentColors.primaryText(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            AppText(
                                text = localizedString(
                                    R.string.w15_ad_up_tag_rule_detail_fmt,
                                    "${rule.mode.label()}：${rule.tags.joinToString("、")}",
                                    rule.mode.label(),
                                    rule.tags.joinToString("、"),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = AppContentColors.secondaryText(),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        AppIconButton(
                            onClick = { onRemove(rule) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            AppIcon(
                                Icons.Outlined.Close,
                                contentDescription = localizedString(
                                    R.string.w15_remove_item_fmt,
                                    "移除 ${rule.displayName}",
                                    rule.displayName
                                ),
                                tint = AppContentColors.secondaryText(),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        AppOutlinedButton(
            onClick = onAddClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            AppIcon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            AppText(addButtonText)
        }
    }
}

private fun UpTagRuleMode.label(): String = localizedString(
    if (this == UpTagRuleMode.WHITELIST) {
        R.string.w15_ad_up_tag_mode_whitelist
    } else {
        R.string.w15_ad_up_tag_mode_blacklist
    },
    if (this == UpTagRuleMode.WHITELIST) "白名单" else "黑名单"
)

@Serializable
enum class UpTagRuleMode {
    WHITELIST,
    BLACKLIST,
}

/**
 * 单个 UP 主的标签规则。
 * [mid] 为 0 表示按昵称匹配（用户只输了昵称、没解析到 UID 的情况）。
 */
@Serializable
data class UpTagRule(
    val mid: Long = 0L,
    val upName: String = "",
    val mode: UpTagRuleMode = UpTagRuleMode.BLACKLIST,
    val tags: List<String> = emptyList(),
) {
    val displayName: String get() = upName.ifBlank { "UID:$mid" }
}

/**
 * 去广告配置 v2.0
 */
@Serializable
data class AdFilterConfig(
    // 基础过滤开关
    val filterSponsored: Boolean = true,    // 过滤广告推广
    val filterClickbait: Boolean = true,    // 过滤标题党
    val filterLowQuality: Boolean = false,  // 过滤低质量
    val minViewCount: Int = 1000,           // 最低播放量

    // UP主拉黑
    val blockedUpNames: List<String> = emptyList(),  // 拉黑UP主名称
    val blockedUpMids: List<Long> = emptyList(),     // 拉黑UP主MID

    // 自定义关键词
    val blockedKeywords: List<String> = emptyList(),  // 标题屏蔽词
    val blockedTagKeywords: List<String> = emptyList(),

    // 按 UP 主的标签白/黑名单
    val upTagRules: List<UpTagRule> = emptyList(),
    // 严格模式：白名单下连“成功拉到标签但标签为空”的视频也隐藏
    val strictUpTagWhitelist: Boolean = false,
)

private fun formatAdFilterEventTime(timestampMs: Long): String {
    return Instant.ofEpochMilli(timestampMs)
        .atZone(ZoneId.systemDefault())
        .format(AD_FILTER_EVENT_TIME_FORMATTER)
}
