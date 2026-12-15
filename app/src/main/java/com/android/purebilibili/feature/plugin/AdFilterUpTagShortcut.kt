package com.android.purebilibili.feature.plugin

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * UP 主页「推流管理」跳转到「去广告增强」插件时的跨页请求。
 *
 * 导航 key 只带插件 id，UP 身份用这个进程内单例暂存：插件设置页组合时消费一次并清空，
 * 所以从插件页返回再进入不会重复弹窗。
 */
object AdFilterUpTagShortcut {

    data class Request(val mid: Long, val upName: String = "")

    private val _pending = MutableStateFlow<Request?>(null)

    val pending: StateFlow<Request?> = _pending.asStateFlow()

    fun request(mid: Long, upName: String = "") {
        if (mid <= 0L) return
        _pending.value = Request(mid = mid, upName = upName.trim())
    }

    fun consume(): Request? {
        val current = _pending.value ?: return null
        _pending.value = null
        return current
    }
}
