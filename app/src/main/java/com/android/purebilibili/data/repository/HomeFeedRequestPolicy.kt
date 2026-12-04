package com.android.purebilibili.data.repository

import com.android.purebilibili.core.network.AppSignUtils
import com.android.purebilibili.core.network.policy.HD_SIGNED_HOME_FEED_MOBI_APP
import com.android.purebilibili.core.store.HomeFeedCardStyle
import com.android.purebilibili.core.store.TokenManager
import com.android.purebilibili.data.model.response.VideoItem
import com.android.purebilibili.feature.home.HomeFeedMergePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

internal enum class HomeFeedSource { WEB, MOBILE }

@Serializable
internal data class HomeStartupFeedKey(
    val mainAccountMid: Long?,
    val recommendationScope: String,
    val source: String,
    val anonymousWeb: Boolean,
    val mobileCoverColumn: Int? = null,
)

/** 来源随本次结果一起缓存、消费，不通过全局状态跨请求传递。 */
internal data class HomeFeedPage(
    val videos: List<VideoItem>,
    val sources: Set<HomeFeedSource>,
    val notice: String? = null,
    val startupFeedKey: HomeStartupFeedKey? = null,
)

/** 首次进入 / 冷启动。 */
internal const val HOME_FEED_FLUSH_DEFAULT = 5
/** 下拉刷新。 */
internal const val HOME_FEED_FLUSH_PULL_DOWN = 6
/** 上滑加载更多。 */
internal const val HOME_FEED_FLUSH_PULL_UP = 8

internal fun usesWideMobileRecommendationCovers(style: HomeFeedCardStyle): Boolean =
    style != HomeFeedCardStyle.OFFICIAL

// The mobile feed selects the cover asset independently of the client's grid column count.
internal fun mobileFeedCoverColumn(wideMobileCovers: Boolean): Int =
    if (wideMobileCovers) 1 else 2

internal fun buildSignedHomeHdCredentialFeedParams(
    pageIndex: Int,
    accessToken: String?,
    timestampSec: Long = AppSignUtils.getTimestamp(),
    wideMobileCovers: Boolean = true,
): Map<String, String> {
    val params = buildMap {
        put("build", "8430300")
        put("c_locale", "zh_CN")
        put("channel", "master")
        put("column", mobileFeedCoverColumn(wideMobileCovers).toString())
        put("device", "phone")
        put("device_name", "android")
        put("device_type", "0")
        put("disable_rcmd", "0")
        put("flush", "8")
        put("fnval", "976")
        put("fnver", "0")
        put("force_host", "2")
        put("fourk", "1")
        put("guidance", "1")
        put("https_url_req", "1")
        put("idx", pageIndex.toString())
        put("mobi_app", HD_SIGNED_HOME_FEED_MOBI_APP)
        put("network", "wifi")
        put("platform", "android")
        put("player_net", "1")
        put("pull", (pageIndex == 0).toString())
        put("qn", "32")
        put("recsys_mode", "0")
        put("s_locale", "zh_CN")
        put("splash_id", "")
        put("statistics", """{"appId":1,"platform":3,"version":"8.43.0","abtest":""}""")
        put("ts", timestampSec.toString())
        put("voice_balance", "0")
        if (accessToken != null) put("access_key", accessToken)
    }
    return AppSignUtils.signForAndroidHdLogin(params)
        .mapValues { (_, value) -> AppSignUtils.percentEncode(value) }
}

/** 手机端请求保留独立参数；签名必须使用颁发当前凭证的密钥。 */
internal fun buildSignedHomePhoneFeedParams(
    idx: Int,
    accessToken: String,
    platform: String,
    /** 请求场景：5=首次进入，6=下拉刷新，8=上滑加载更多。 */
    flush: Int = HOME_FEED_FLUSH_DEFAULT,
    timestampSec: Long = AppSignUtils.getTimestamp(),
    wideMobileCovers: Boolean = true,
): Map<String, String> {
    require(accessToken.isNotBlank()) { "缺少移动端登录凭证" }
    require(platform == TokenManager.ACCESS_TOKEN_PLATFORM_TV ||
        platform == TokenManager.ACCESS_TOKEN_PLATFORM_ANDROID) { "当前授权不支持手机端推荐" }
    val android = platform == TokenManager.ACCESS_TOKEN_PLATFORM_ANDROID
    val params = mapOf(
        "idx" to idx.toString(),
        "pull" to if (flush == HOME_FEED_FLUSH_PULL_UP) "false" else "true",
        "column" to mobileFeedCoverColumn(wideMobileCovers).toString(),
        "flush" to flush.toString(),
        "autoplay_card" to "11",
        "access_key" to accessToken,
        "appkey" to if (android) AppSignUtils.ANDROID_APP_KEY else AppSignUtils.TV_APP_KEY,
        "ts" to timestampSec.toString(),
        "mobi_app" to "android",
        "device" to "android",
        "build" to "8130300",
    )
    return if (android) AppSignUtils.signForAndroidApi(params) else AppSignUtils.signForTvLogin(params)
}

/** 与官方手机 App 一致的请求参数；签名密钥仍须与颁发凭证的平台保持一致。 */
internal fun buildSignedHomeAppFeedParams(
    idx: Int,
    accessToken: String?,
    platform: String,
    /** 当前网格列数，服务端据此决定按几列排版和下发多少卡。 */
    columns: Int = 4,
    /** 请求场景：5=首次进入，6=下拉刷新，8=上滑加载更多。 */
    flush: Int = HOME_FEED_FLUSH_DEFAULT,
    timestampSec: Long = AppSignUtils.getTimestamp(),
): Map<String, String> {
    val appKey = when (platform) {
        TokenManager.ACCESS_TOKEN_PLATFORM_TV -> AppSignUtils.TV_APP_KEY
        TokenManager.ACCESS_TOKEN_PLATFORM_ANDROID -> AppSignUtils.ANDROID_APP_KEY
        else -> AppSignUtils.ANDROID_HD_APP_KEY
    }
    val params = buildMap {
        put("appkey", appKey)
        put("build", "8430300")
        put("c_locale", "zh_CN")
        put("channel", "master")
        put("column", columns.toString())
        put("device", "android")
        put("device_name", "android")
        put("device_type", "0")
        put("disable_rcmd", "0")
        put("flush", flush.toString())
        put("fnval", "976")
        put("fnver", "0")
        put("force_host", "2")
        put("fourk", "1")
        put("guidance", "1")
        put("https_url_req", "1")
        put("idx", idx.toString())
        put("mobi_app", "android")
        put("network", "wifi")
        put("platform", "android")
        put("player_net", "1")
        put("pull", if (idx == 0) "true" else "false")
        put("qn", "32")
        put("recsys_mode", "0")
        put("s_locale", "zh_CN")
        put("splash_id", "")
        put("statistics", """{"appId":1,"platform":3,"version":"8.43.0","abtest":""}""")
        put("ts", timestampSec.toString())
        put("voice_balance", "0")
        put("autoplay_card", "11")
        if (!accessToken.isNullOrBlank()) put("access_key", accessToken)
    }
    return when (platform) {
        TokenManager.ACCESS_TOKEN_PLATFORM_TV -> AppSignUtils.signForTvApi(params)
        TokenManager.ACCESS_TOKEN_PLATFORM_ANDROID -> AppSignUtils.signForAndroidEncodedApi(params)
        else -> AppSignUtils.signForAndroidHdLogin(params)
    }
}

/**
 * 与 PiliPlus 首页「App 端」逐字段一致的参数组合：
 * 走 HD 客户端（mobi_app=android_i），未登录时身份由 Cookie + buvid 头承担。
 *
 * 对齐依据（PiliPlus `lib/http/video.dart: rcmdVideoListApp`）：
 * - `flush` 恒为 8，首次进入也是 8（它并没有按动作切 5/6）；
 * - `pull` 只由 idx 决定：idx==0 为 true，其余 false。
 */
internal fun buildPiliPlusHomeAppFeedParams(
    idx: Int,
    wideMobileCovers: Boolean = true,
    flush: Int = HOME_FEED_FLUSH_PULL_UP,
    mobiApp: String = HD_SIGNED_HOME_FEED_MOBI_APP,
): Map<String, String> = buildMap {
    put("build", "8430300")
    put("c_locale", "zh_CN")
    put("channel", "master")
    put("column", mobileFeedCoverColumn(wideMobileCovers).toString())
    put("device", "phone")
    put("device_name", "android")
    put("device_type", "0")
    put("disable_rcmd", "0")
    put("flush", flush.toString())
    put("fnval", "976")
    put("fnver", "0")
    put("force_host", "2")
    put("fourk", "1")
    put("guidance", "1")
    put("https_url_req", "1")
    put("idx", idx.toString())
    put("mobi_app", mobiApp)
    put("network", "wifi")
    put("platform", "android")
    put("player_net", "1")
    put("pull", if (idx == 0) "true" else "false")
    put("qn", "32")
    put("recsys_mode", "0")
    put("s_locale", "zh_CN")
    put("splash_id", "")
    put("statistics", """{"appId":1,"platform":3,"version":"8.43.0","abtest":""}""")
    put("voice_balance", "0")
}

/** 按凭证平台选择客户端身份：android → 手机 App，android_hd → HD，tv → TV。 */
internal fun buildSignedFeedParamsForIdentity(
    platform: String,
    idx: Int,
    accessToken: String?,
    wideMobileCovers: Boolean = true,
): Map<String, String> = when (platform) {
    TokenManager.ACCESS_TOKEN_PLATFORM_ANDROID -> buildSignedPiliPlusPhoneFeedParams(
        idx = idx,
        accessToken = accessToken,
        wideMobileCovers = wideMobileCovers,
    )
    else -> buildSignedPiliPlusHdFeedParams(
        idx = idx,
        accessToken = accessToken,
        wideMobileCovers = wideMobileCovers,
    )
}

/**
 * PiliPlus 首页 App 的字段集合 + access_key + 签名。
 *
 * 匿名请求与签名请求必须共用同一套字段，否则「池不同」这件事就有两个变量同时起作用
 * （字段集 / 客户端 surface），无法判断是哪一个造成的。这里只留 surface 一个变量。
 */
private fun piliPlusFeedFields(
    idx: Int,
    accessToken: String?,
    mobiApp: String,
    wideMobileCovers: Boolean,
    flush: Int,
    timestampSec: Long,
): Map<String, String> = buildMap {
    putAll(buildPiliPlusHomeAppFeedParams(idx, wideMobileCovers, flush))
    put("mobi_app", mobiApp)
    put("ts", timestampSec.toString())
    if (!accessToken.isNullOrBlank()) put("access_key", accessToken)
}

/** 手机 App（android）身份的签名推荐参数。 */
internal fun buildSignedPiliPlusPhoneFeedParams(
    idx: Int,
    accessToken: String?,
    wideMobileCovers: Boolean = true,
    flush: Int = HOME_FEED_FLUSH_PULL_UP,
    timestampSec: Long = AppSignUtils.getTimestamp(),
): Map<String, String> = AppSignUtils.signForAndroidEncodedApi(
    piliPlusFeedFields(
        idx, accessToken, "android", wideMobileCovers, flush, timestampSec,
    ),
).mapValues { (_, value) -> AppSignUtils.percentEncode(value) }

/** HD 客户端（android_i）身份的签名推荐参数。 */
internal fun buildSignedPiliPlusHdFeedParams(
    idx: Int,
    accessToken: String?,
    wideMobileCovers: Boolean = true,
    flush: Int = HOME_FEED_FLUSH_PULL_UP,
    timestampSec: Long = AppSignUtils.getTimestamp(),
): Map<String, String> = AppSignUtils.signForAndroidHdLogin(
    piliPlusFeedFields(
        idx, accessToken, HD_SIGNED_HOME_FEED_MOBI_APP, wideMobileCovers, flush, timestampSec,
    ),
).mapValues { (_, value) -> AppSignUtils.percentEncode(value) }

/** 当前身份被拒时的另一套身份（不带 access_key，纯客户端身份）重试参数。 */
internal fun buildFallbackIdentityFeedParams(
    platform: String,
    idx: Int,
    wideMobileCovers: Boolean = true,
): Map<String, String> = if (platform == TokenManager.ACCESS_TOKEN_PLATFORM_ANDROID) {
    buildSignedHomeHdCredentialFeedParams(
        pageIndex = idx,
        accessToken = null,
        wideMobileCovers = wideMobileCovers,
    )
} else {
    buildSignedHomeAppFeedParams(
        idx = idx,
        accessToken = null,
        platform = TokenManager.ACCESS_TOKEN_PLATFORM_ANDROID,
        columns = mobileFeedCoverColumn(wideMobileCovers),
        flush = HOME_FEED_FLUSH_PULL_UP,
    )
}

internal fun mergeHomeFeedResults(
    web: Result<List<VideoItem>>,
    mobile: Result<List<VideoItem>>,
): Result<HomeFeedPage> {
    listOf(web, mobile).forEach { result ->
        (result.exceptionOrNull() as? CancellationException)?.let { throw it }
    }
    val webVideos = web.getOrNull().orEmpty()
    val mobileVideos = mobile.getOrNull().orEmpty()
    if (webVideos.isEmpty() && mobileVideos.isEmpty()) {
        return Result.failure(web.exceptionOrNull() ?: mobile.exceptionOrNull()
            ?: IllegalStateException("获取合并推荐流失败"))
    }
    val sources = buildSet {
        if (webVideos.isNotEmpty()) add(HomeFeedSource.WEB)
        if (mobileVideos.isNotEmpty()) add(HomeFeedSource.MOBILE)
    }
    val fallbackMessage = when {
        mobileVideos.isEmpty() -> "手机端推荐不可用，当前仅使用网页端推荐"
        webVideos.isEmpty() -> "网页端推荐不可用，当前仅使用手机端推荐"
        else -> null
    }
    return Result.success(HomeFeedPage(
        HomeFeedMergePolicy.mergeFeeds(webVideos, mobileVideos), sources, fallbackMessage,
    ))
}
