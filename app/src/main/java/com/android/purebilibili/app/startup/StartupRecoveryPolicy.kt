package com.android.purebilibili.app

internal const val STARTUP_RECOVERY_THRESHOLD = 2
internal const val STARTUP_RECOVERY_WINDOW_MS = 5 * 60_000L
internal const val STARTUP_STABLE_FOREGROUND_MS = 2_500L
// v2: 增加 userLeft 字段（用户主动离开标记，force-stop 前唯一能落盘的证据）。
private const val MARKER_FORMAT_VERSION = "v2"

internal data class StartupRecoveryDecision(val failedAttempts: Int, val recover: Boolean)

internal data class StartupRecoveryMarker(
    val buildKey: String,
    val attempts: Int,
    val pending: Boolean,
    val recovery: Boolean,
    val userLeft: Boolean = false,
    val attemptAt: Long,
)

internal fun encodeStartupRecoveryMarker(marker: StartupRecoveryMarker): ByteArray {
    val sanitizedBuildKey = marker.buildKey.replace('\n', '_').replace('\r', '_')
    val pendingFlag = if (marker.pending) 1 else 0
    val recoveryFlag = if (marker.recovery) 1 else 0
    val userLeftFlag = if (marker.userLeft) 1 else 0
    return "$MARKER_FORMAT_VERSION|${marker.attempts}|$pendingFlag|$recoveryFlag|$userLeftFlag|${marker.attemptAt}|$sanitizedBuildKey\n"
        .toByteArray(Charsets.UTF_8)
}

internal fun decodeStartupRecoveryMarker(raw: String?): StartupRecoveryMarker? {
    val line = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val parts = line.split('|', limit = 7)
    if (parts.size != 7 || parts[0] != MARKER_FORMAT_VERSION) return null
    val attempts = parts[1].toIntOrNull() ?: return null
    val pending = when (parts[2]) {
        "1" -> true
        "0" -> false
        else -> return null
    }
    val recovery = when (parts[3]) {
        "1" -> true
        "0" -> false
        else -> return null
    }
    val userLeft = when (parts[4]) {
        "1" -> true
        "0" -> false
        else -> return null
    }
    val attemptAt = parts[5].toLongOrNull() ?: return null
    val buildKey = parts[6]
    return StartupRecoveryMarker(
        buildKey = buildKey,
        attempts = attempts,
        pending = pending,
        recovery = recovery,
        userLeft = userLeft,
        attemptAt = attemptAt,
    )
}

/**
 * 启动"没走完"本身不算失败：系统杀后台（低内存、省电策略、划掉最近任务）都会让进程
 * 在稳定期之前消失，国产 ROM 尤其激进，按旧逻辑连续两次就会把用户锁进恢复模式。
 *
 * 现在只有 [previousAttemptCrashed]（上次启动确实留下了崩溃快照）才累计失败次数、
 * 才维持恢复模式；没有崩溃证据的一律按正常启动处理，并顺手解除旧的锁存标记。
 */
internal fun resolveStartupRecovery(
    previousAttempts: Int,
    previousAttemptPending: Boolean,
    previousUserLeft: Boolean,
    recoveryLatched: Boolean,
    sameBuild: Boolean,
    previousAttemptAt: Long,
    now: Long,
    previousAttemptCrashed: Boolean = false,
): StartupRecoveryDecision {
    if (!sameBuild) return StartupRecoveryDecision(0, false)
    if (recoveryLatched) {
        // 旧版本可能已经把设备锁在恢复模式里；没有崩溃证据就自动解锁，并从 0 重新计数，
        // 避免解锁后第一次崩溃就又立刻锁死。
        return if (previousAttemptCrashed) {
            StartupRecoveryDecision(STARTUP_RECOVERY_THRESHOLD, true)
        } else {
            StartupRecoveryDecision(0, false)
        }
    }
    // 用户主动离开(Home/最近任务/划掉后台)会让进程被 force-stop,onStop 往往来不及回写;
    // 这种"被打断"不是启动失败,不能计入阈值,否则正常划后台就会把应用锁进恢复模式。
    if (previousUserLeft) return StartupRecoveryDecision(0, false)
    val recent = now >= previousAttemptAt && now - previousAttemptAt <= STARTUP_RECOVERY_WINDOW_MS
    val failures = if (previousAttemptPending && recent && previousAttemptCrashed) {
        previousAttempts.coerceIn(0, STARTUP_RECOVERY_THRESHOLD)
    } else 0
    return StartupRecoveryDecision(failures, failures >= STARTUP_RECOVERY_THRESHOLD)
}
