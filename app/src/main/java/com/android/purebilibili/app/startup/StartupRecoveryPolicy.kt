package com.android.purebilibili.app

internal const val STARTUP_RECOVERY_THRESHOLD = 2
internal const val STARTUP_RECOVERY_WINDOW_MS = 5 * 60_000L
internal const val STARTUP_STABLE_FOREGROUND_MS = 2_500L

internal data class StartupRecoveryDecision(val failedAttempts: Int, val recover: Boolean)

/** An interrupted foreground startup is evidence of failure, not proof of a Java crash. */
internal fun resolveStartupRecovery(
    previousAttempts: Int,
    previousAttemptPending: Boolean,
    previousUserLeft: Boolean,
    recoveryLatched: Boolean,
    sameBuild: Boolean,
    previousAttemptAt: Long,
    now: Long,
): StartupRecoveryDecision {
    if (!sameBuild) return StartupRecoveryDecision(0, false)
    if (recoveryLatched) return StartupRecoveryDecision(STARTUP_RECOVERY_THRESHOLD, true)
    // 用户主动离开(Home/最近任务/划掉后台)会让进程被 force-stop,onStop 往往来不及回写;
    // 这种"被打断"不是启动失败,不能计入阈值,否则正常划后台就会把应用锁进恢复模式。
    if (previousUserLeft) return StartupRecoveryDecision(0, false)
    val recent = now >= previousAttemptAt && now - previousAttemptAt <= STARTUP_RECOVERY_WINDOW_MS
    val failures = if (previousAttemptPending && recent) {
        previousAttempts.coerceIn(0, STARTUP_RECOVERY_THRESHOLD)
    } else 0
    return StartupRecoveryDecision(failures, failures >= STARTUP_RECOVERY_THRESHOLD)
}
