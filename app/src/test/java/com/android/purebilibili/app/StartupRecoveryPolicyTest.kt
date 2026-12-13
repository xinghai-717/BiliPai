package com.android.purebilibili.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StartupRecoveryPolicyTest {
    private fun decide(
        attempts: Int,
        pending: Boolean = true,
        userLeft: Boolean = false,
        latched: Boolean = false,
        sameBuild: Boolean = true,
        elapsed: Long = 1_000L,
        crashed: Boolean = true,
    ) = resolveStartupRecovery(
        previousAttempts = attempts,
        previousAttemptPending = pending,
        previousUserLeft = userLeft,
        recoveryLatched = latched,
        sameBuild = sameBuild,
        previousAttemptAt = 1_000L,
        now = 1_000L + elapsed,
        previousAttemptCrashed = crashed,
    )

    @Test
    fun backgroundKillWithoutCrashEvidenceNeverCountsAsStartupFailure() {
        // 系统杀后台（低内存、省电策略、划掉最近任务）不会留下崩溃快照，不能累计失败次数。
        assertEquals(StartupRecoveryDecision(0, false), decide(1, crashed = false))
        assertEquals(StartupRecoveryDecision(0, false), decide(2, crashed = false))
        assertEquals(
            StartupRecoveryDecision(0, false),
            decide(2, pending = false, crashed = false),
        )
    }

    @Test
    fun latchedRecoveryUnlocksOnceThereIsNoCrashEvidence() {
        // 旧版本可能已经把设备锁死；升级后没有崩溃证据就应当自动放行。
        assertFalse(decide(2, latched = true, crashed = false).recover)
        assertTrue(decide(2, latched = true, crashed = true).recover)
    }

    @Test
    fun twoInterruptedLaunchesEnterRecoveryOnThirdLaunch() {
        assertFalse(decide(0, pending = false).recover)
        assertEquals(StartupRecoveryDecision(1, false), decide(1))
        assertEquals(StartupRecoveryDecision(2, true), decide(2))
    }

    @Test
    fun userInitiatedLeaveNeverCountsAsStartupFailure() {
        // 打开后立刻从最近任务划掉:进程被 force-stop,onStop 来不及回写 pending,
        // 只有 onUserLeaveHint 的标记能证明这是用户主动退出,不能累计失败次数。
        assertEquals(StartupRecoveryDecision(0, false), decide(1, userLeft = true))
        assertEquals(StartupRecoveryDecision(0, false), decide(2, userLeft = true))
        // 但已经锁存过的恢复状态不会被"划后台"自动解除。
        assertTrue(decide(2, userLeft = true, latched = true).recover)
    }

    @Test
    fun healthyOrNormallyBackgroundedLaunchDoesNotAccumulateFailures() {
        assertEquals(StartupRecoveryDecision(0, false), decide(2, pending = false))
    }

    @Test
    fun staleMarkersClockRollbackAndNewBuildDoNotTriggerRecovery() {
        assertFalse(decide(2, elapsed = STARTUP_RECOVERY_WINDOW_MS + 1).recover)
        assertFalse(decide(2, elapsed = -1).recover)
        assertFalse(decide(2, latched = true, sameBuild = false).recover)
    }

    @Test
    fun closingRecoveryDoesNotResumeBrokenStartupAutomatically() {
        assertTrue(decide(2, pending = false, latched = true, elapsed = Long.MAX_VALUE / 2).recover)
    }

    @Test
    fun failedExplicitRetryReturnsToRecoveryWithoutDiscardingEvidence() {
        assertTrue(decide(
            STARTUP_RECOVERY_THRESHOLD,
            latched = true,
            elapsed = STARTUP_RECOVERY_WINDOW_MS + 1,
        ).recover)
    }

    @Test
    fun markerRoundTripPreservesFieldsAndRejectsCorruptPayloads() {
        val marker = StartupRecoveryMarker(
            buildKey = "645/release/abc123|extra",
            attempts = 2,
            pending = true,
            recovery = false,
            userLeft = true,
            attemptAt = 1_700_000_000_000L,
        )
        val encoded = encodeStartupRecoveryMarker(marker).toString(Charsets.UTF_8)
        assertEquals(marker, decodeStartupRecoveryMarker(encoded))
        assertNull(decodeStartupRecoveryMarker(null))
        assertNull(decodeStartupRecoveryMarker(""))
        // 旧 v1 标记（无 userLeft 字段）在升级后直接丢弃，按首次启动处理。
        assertNull(decodeStartupRecoveryMarker("v1|2|1|0|1700000000000|645/release/abc123"))
        assertNull(decodeStartupRecoveryMarker("v3|1|1|0|0|100|build"))
        assertNull(decodeStartupRecoveryMarker("v2|bad|1|0|0|100|build"))
        assertNull(decodeStartupRecoveryMarker("v2|1|2|0|0|100|build"))
        assertNull(decodeStartupRecoveryMarker("v2|1|1|0|0|100"))
    }
}
