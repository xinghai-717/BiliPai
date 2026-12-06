package com.android.purebilibili.core.player

import android.content.Context
import androidx.media3.common.Player
import com.android.purebilibili.core.store.player.PlayerSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.WeakHashMap

/**
 * 应用内音量（0f..1f），与系统媒体音量互相独立。
 *
 * - 播放器只接收这里给出的增益，系统媒体流保持用户自己的设置；
 * - 手势 / 键盘 / 设置页改动都写回同一份偏好，重启后沿用；
 * - 临时静音（赞助片段、切页静音等）仍然直接写 0f，恢复时再走 [applyPreferredVolume]。
 */
object PlayerVolumeController {

    /** 键盘与按钮每次调整的步长。 */
    const val STEP = 0.05f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val activePlayers =
        Collections.newSetFromMap(WeakHashMap<Player, Boolean>())

    private var persistJob: Job? = null

    @Volatile
    private var cachedVolume: Float? = null

    /** 上一次非零音量，供静音恢复使用。 */
    @Volatile
    private var lastNonZeroVolume: Float = 0.5f

    @Volatile
    private var appContext: Context? = null

    /** 进程启动时预热缓存，之后手势等同步路径不必再读磁盘。 */
    fun prime(context: Context) {
        val app = context.applicationContext
        appContext = app
        cachedVolume = PlayerSettingsStore.getPreferredPlayerVolumeSync(app).coerceIn(0f, 1f)
    }

    /** 读取当前应用音量；未预热时退回 1f。 */
    fun preferredVolumeSync(): Float {
        cachedVolume?.let { return it }
        val context = appContext ?: return 1f
        val stored = PlayerSettingsStore.getPreferredPlayerVolumeSync(context).coerceIn(0f, 1f)
        cachedVolume = stored
        return stored
    }

    /** 新建/接管播放器时套用当前应用音量。 */
    fun applyPreferredVolume(player: Player) {
        activePlayers.add(player)
        player.volume = preferredVolumeSync()
    }

    /** 立即改变应用内音量（不影响系统音量），并异步落盘。 */
    fun setVolume(context: Context, volume: Float) {
        val target = volume.coerceIn(0f, 1f)
        cachedVolume = target
        // 已经处于临时静音的播放器保持 0，避免把赞助片段 / 切页静音顶开。
        activePlayers.forEach { player ->
            if (player.volume > 0f) player.volume = target
        }
        // 拖动时每帧都会调用，落盘做 120ms 防抖，只写最后一次。
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(120)
            PlayerSettingsStore.setPreferredPlayerVolume(context.applicationContext, target)
        }
    }

    /** 按步长增减，返回调整后的音量。 */
    fun adjustVolume(context: Context, delta: Float): Float {
        val next = (preferredVolumeSync() + delta).coerceIn(0f, 1f)
        setVolume(context, next)
        return next
    }

    /** 静音 / 取消静音，返回切换后的音量。 */
    fun toggleMute(context: Context): Float {
        val current = preferredVolumeSync()
        return if (current > 0.001f) {
            lastNonZeroVolume = current
            setVolume(context, 0f)
            0f
        } else {
            val restore = lastNonZeroVolume.coerceAtLeast(0.2f)
            setVolume(context, restore)
            restore
        }
    }

    fun isMuted(): Boolean = preferredVolumeSync() <= 0.001f
}
