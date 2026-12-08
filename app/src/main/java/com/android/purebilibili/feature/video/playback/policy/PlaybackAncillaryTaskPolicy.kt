package com.android.purebilibili.feature.video.playback.policy

internal data class PlaybackHeartbeatSnapshot(
    val playedTimeSec: Long,
    val realPlayedTimeSec: Long
)

/**
 * 周期心搏节拍，对齐 PiliPlus（`lib/plugin/pl_player/controller.dart: makeHeartBeat`）：
 * 触发器每 2 秒检查一次，播放进度比上次上报领先 5 秒才发。
 *
 * 之前这里是 30 秒一次，同样看 10 分钟只能上报 20 次，推荐系统拿到的观看样本
 * 比 PiliPlus 少一个数量级。
 */
internal const val PLAYBACK_HEARTBEAT_TICK_MS = 2_000L
internal const val PLAYBACK_HEARTBEAT_PLAYING_DELTA_SEC = 5L

internal fun shouldSendPeriodicPlaybackHeartbeat(
    playedTimeSec: Long,
    lastReportedSnapshot: PlaybackHeartbeatSnapshot?
): Boolean {
    if (playedTimeSec <= 0L) return false
    // 尚未上报过时用 -1 打底：开头 5 秒内仍由 initial 心搏负责，避免重复发。
    val lastPlayedTimeSec = lastReportedSnapshot?.playedTimeSec ?: -1L
    return playedTimeSec - lastPlayedTimeSec >= PLAYBACK_HEARTBEAT_PLAYING_DELTA_SEC
}

internal fun shouldRefreshOnlineCount(
    showOnlineCountEnabled: Boolean,
    isInBackground: Boolean,
    currentBvid: String,
    currentCid: Long
): Boolean {
    return showOnlineCountEnabled &&
        !isInBackground &&
        currentBvid.isNotBlank() &&
        currentCid > 0L
}

internal fun shouldSendPlaybackHeartbeat(
    isPlaying: Boolean,
    isInBackground: Boolean,
    currentBvid: String,
    currentCid: Long
): Boolean {
    return isPlaying &&
        !isInBackground &&
        currentBvid.isNotBlank() &&
        currentCid > 0L
}

internal fun shouldSendInitialPlaybackHeartbeat(
    isActivelyPlaying: Boolean,
    isInBackground: Boolean,
    currentBvid: String,
    currentCid: Long
): Boolean {
    return isActivelyPlaying &&
        !isInBackground &&
        currentBvid.isNotBlank() &&
        currentCid > 0L
}

internal fun resolvePlaybackHeartbeatSessionStartTsSec(
    existingStartTsSec: Long,
    nowEpochSec: Long
): Long {
    return if (existingStartTsSec > 0L) {
        existingStartTsSec
    } else {
        nowEpochSec.coerceAtLeast(0L)
    }
}

internal fun resolvePlaybackHeartbeatSnapshot(
    currentPositionMs: Long,
    accumulatedPlayMs: Long,
    activePlayStartElapsedMs: Long?,
    nowElapsedMs: Long
): PlaybackHeartbeatSnapshot {
    val safeAccumulatedPlayMs = accumulatedPlayMs.coerceAtLeast(0L)
    val activePlayMs = if (activePlayStartElapsedMs != null && activePlayStartElapsedMs > 0L) {
        (nowElapsedMs - activePlayStartElapsedMs).coerceAtLeast(0L)
    } else {
        0L
    }

    return PlaybackHeartbeatSnapshot(
        playedTimeSec = currentPositionMs.coerceAtLeast(0L) / 1000L,
        realPlayedTimeSec = (safeAccumulatedPlayMs + activePlayMs) / 1000L
    )
}

internal fun shouldFlushPlaybackHeartbeatSnapshot(
    hasStartedPlayback: Boolean,
    currentBvid: String,
    currentCid: Long,
    snapshot: PlaybackHeartbeatSnapshot,
    lastReportedSnapshot: PlaybackHeartbeatSnapshot?
): Boolean {
    if (!hasStartedPlayback || currentBvid.isBlank() || currentCid <= 0L ||
        (snapshot.playedTimeSec <= 0L && lastReportedSnapshot == null)) {
        return false
    }

    return lastReportedSnapshot == null ||
        snapshot.playedTimeSec != lastReportedSnapshot.playedTimeSec ||
        snapshot.realPlayedTimeSec > lastReportedSnapshot.realPlayedTimeSec
}
