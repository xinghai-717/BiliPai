package com.android.purebilibili.core.network.policy

private const val APP_FEED_HOST = "app.bilibili.com"
private const val APP_FEED_PATH = "/x/v2/feed/index"

/** 使用 HD 签名的手机推荐请求标识。 */
const val HD_SIGNED_HOME_FEED_MOBI_APP = "android_hd"

/** 仅给对应的首页推荐请求注入这套客户端与账号请求头。 */
fun isHdSignedHomeFeedRequest(
    host: String,
    encodedPath: String,
    mobiApp: String?
): Boolean {
    return host == APP_FEED_HOST &&
        encodedPath == APP_FEED_PATH &&
        mobiApp == HD_SIGNED_HOME_FEED_MOBI_APP
}

/** 使用手机 App（android）签名的推荐请求标识。 */
const val PHONE_SIGNED_HOME_FEED_MOBI_APP = "android"

/** 手机 App 身份的首页推荐请求：与 HD 身份共用请求头，仅 app-key 不同。 */
fun isPhoneSignedHomeFeedRequest(
    host: String,
    encodedPath: String,
    mobiApp: String?
): Boolean {
    return host == APP_FEED_HOST &&
        encodedPath == APP_FEED_PATH &&
        mobiApp == PHONE_SIGNED_HOME_FEED_MOBI_APP
}
