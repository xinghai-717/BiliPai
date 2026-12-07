package com.android.purebilibili.feature.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * 关于页的贡献者名单来源：直接读取本 fork 仓库的公开 contributors 接口。
 *
 * 上游版本把名单写死在代码里、头像走本地资源，目的是不在关于页发请求；
 * 本 fork 改为按仓库实际贡献记录拉取，这样新增贡献者不需要改代码。
 * 请求失败（离线、限流、接口变更）时返回 null，调用方回退到内置名单。
 */
internal object AboutContributorsSource {

    const val REPO = "xinghai-717/BiliPai"

    /** 置顶展示的仓库所有者。 */
    const val OWNER_LOGIN = "xinghai-717"

    private const val API_URL = "https://api.github.com/repos/$REPO/contributors?per_page=100"

    fun fetch(maxCount: Int = 80): List<AboutDeveloper>? = runCatching {
        val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "BiliPai-Android")
        }
        try {
            if (connection.responseCode !in 200..299) {
                return@runCatching null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val array = Json.parseToJsonElement(body).jsonArray
            array.mapNotNull { element ->
                val obj = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
                val login = obj["login"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val type = obj["type"]?.jsonPrimitive?.contentOrNull
                if (type == "Bot" || login.endsWith("[bot]")) {
                    return@mapNotNull null
                }
                AboutDeveloper(
                    name = login,
                    githubLogin = login,
                    avatarUrl = obj["avatar_url"]?.jsonPrimitive?.contentOrNull,
                )
            }.take(maxCount)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
