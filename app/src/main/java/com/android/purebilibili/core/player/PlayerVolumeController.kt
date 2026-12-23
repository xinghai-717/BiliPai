package com.android.purebilibili.core.player

import android.content.Context
import androidx.media3.common.Player
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.WeakHashMap

/**
 * 应用内音量（0f..1f），与系统媒体音量互相独立。
 *
 * - 播放器只接收这里给出的增益，系统媒体流保持用户自己的设置；
 * - 手势 / 键盘 / 设置页改动都写回同一份偏好（[PlayerAppVolumeStore]），重启后沿用；
 * - 播放器级临时静音（赞助片段、切页静音、一键静音等）走 [setMuted] / [toggleMuted]，
 *   恢复时再走 [applyPreferredVolume]。
 */
object PlayerVolumeController {

    private val _isMuted = MutableStateFlow(false)

    /** 播放器级临时静音状态，独立于应用内音量偏好。 */
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    val isMutedSync: Boolean
        get() = _isMuted.value

    /** 键盘与按钮每次调整的步长。 */
    const val STEP = 0.05f

    private val activePlayers =
        Collections.newSetFromMap(WeakHashMap<Player, Boolean>())

    @Volatile
    private var lastNonZeroVolume: Float = 0.5f

    /** 进程启动时预热缓存，之后手势等同步路径不必再读磁盘。 */
    fun prime(context: Context) {
        PlayerAppVolumeStore.prime(context)
    }

    /** 读取当前生效音量：临时静音时为 0，否则为用户的应用内音量。 */
    fun preferredVolumeSync(): Float =
        if (_isMuted.value) 0f else PlayerAppVolumeStore.volumeSync()

    /** 新建/接管播放器时套用当前生效音量。 */
    fun applyPreferredVolume(player: Player) {
        activePlayers.add(player)
        player.volume = preferredVolumeSync()
    }

    /** 立即改变应用内音量（不影响系统音量），并异步落盘。 */
    fun setVolume(context: Context, volume: Float) {
        val target = volume.coerceIn(0f, 1f)
        if (target > 0.001f) {
            // 用户主动把音量调起来时解除临时静音，避免滑块动了却没声音。
            _isMuted.value = false
        } else {
            val current = PlayerAppVolumeStore.volumeSync()
            if (current > 0.001f) lastNonZeroVolume = current
        }
        PlayerAppVolumeStore.setVolume(context, target)
        // 已经处于临时静音的播放器保持 0，避免把赞助片段 / 切页静音顶开。
        activePlayers.forEach { player ->
            if (_isMuted.value) {
                player.volume = 0f
            } else if (player.volume > 0f) {
                player.volume = target
            }
        }
    }

    /** 按步长增减，返回调整后的音量。 */
    fun adjustVolume(context: Context, delta: Float): Float {
        val next = (preferredVolumeSync() + delta).coerceIn(0f, 1f)
        setVolume(context, next)
        return next
    }

    /** 结束临时静音片段（如空降助手）时尊重用户主动静音状态，避免误恢复声音。 */
    fun resolveRestoredVolume(originalVolume: Float): Float =
        minOf(originalVolume.coerceIn(0f, 1f), preferredVolumeSync())

    /** 静音 / 取消静音，返回切换后的音量。 */
    fun toggleMute(context: Context): Float {
        val muted = toggleMuted()
        return if (muted) 0f else preferredVolumeSync()
    }

    fun setMuted(muted: Boolean, player: Player? = null) {
        applyMuted(muted)
        player?.let(::applyPreferredVolume)
    }

    fun toggleMuted(player: Player? = null): Boolean {
        val next = !_isMuted.value
        applyMuted(next)
        player?.let(::applyPreferredVolume)
        return next
    }

    private fun applyMuted(muted: Boolean) {
        if (muted) {
            val current = PlayerAppVolumeStore.volumeSync()
            if (current > 0.001f) lastNonZeroVolume = current
        }
        _isMuted.value = muted
        activePlayers.forEach { player ->
            player.volume = if (muted) 0f else PlayerAppVolumeStore.volumeSync()
        }
    }
}
