package com.android.purebilibili.core.player

import android.content.Context
import com.android.purebilibili.core.store.player.PlayerSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 本 fork 的应用内音量持久化（0f..1f），与系统媒体音量互相独立。
 *
 * 上游把音量模型改回「系统媒体流是唯一来源 + 播放器级临时静音」，
 * 并加了单测禁止 [PlayerVolumeController] 直接引用设置存储，
 * 因此这里把 fork 的应用内音量偏好单独托管，由控制器转调。
 */
internal object PlayerAppVolumeStore {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var persistJob: Job? = null

    @Volatile
    private var cachedVolume: Float? = null

    @Volatile
    private var appContext: Context? = null

    /** 未预热且没有上下文时保持 1f，等价于「不做衰减」。 */
    fun volumeSync(): Float {
        cachedVolume?.let { return it }
        val context = appContext ?: return 1f
        val stored = PlayerSettingsStore.getPreferredPlayerVolumeSync(context).coerceIn(0f, 1f)
        cachedVolume = stored
        return stored
    }

    fun prime(context: Context) {
        val app = context.applicationContext
        appContext = app
        cachedVolume = PlayerSettingsStore.getPreferredPlayerVolumeSync(app).coerceIn(0f, 1f)
    }

    /** 立即写入内存值并异步落盘（拖动时每帧调用，落盘 120ms 防抖）。 */
    fun setVolume(context: Context?, volume: Float) {
        val target = volume.coerceIn(0f, 1f)
        cachedVolume = target
        val app = context?.applicationContext ?: appContext ?: return
        appContext = app
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(120)
            PlayerSettingsStore.setPreferredPlayerVolume(app, target)
        }
    }
}
