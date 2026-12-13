package com.android.purebilibili.app

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.android.purebilibili.BuildConfig
import com.android.purebilibili.core.util.Logger
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/** Only minimal platform APIs here: this path must survive failures in normal app setup. */
internal object StartupRecovery {
    private const val MARKER_FILE_NAME = "startup_recovery.marker"
    private const val MARKER_TMP_FILE_NAME = "startup_recovery.marker.tmp"
    // 文件时间戳与 marker 写入时间存在毫秒级抖动，留一点容差。
    private const val CRASH_EVIDENCE_SKEW_MS = 2_000L
    private val buildKey: String
        get() = "${BuildConfig.VERSION_CODE}/${BuildConfig.BUILD_TYPE}/${BuildConfig.BUILD_COMMIT_SHA}"

    var isRecoveryMode: Boolean = false
        private set
    private var observingStartup = false
    private val ioLock = Any()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val asyncWriter by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "BiliPai-StartupRecovery").apply { isDaemon = true }
        }
    }
    private var stableCallback: Runnable? = null

    fun beginLaunch(context: Context, crashSnapshotAt: Long = 0L) {
        val dir = context.noBackupFilesDir
        val previous = readMarker(dir)
        val now = System.currentTimeMillis()
        val previousAttemptAt = previous?.attemptAt ?: 0L
        // 只有"上一次启动期间"写下的崩溃快照才算这次启动失败；历史遗留的快照不能反复触发。
        val lastLaunchCrashed = crashSnapshotAt > 0L &&
            crashSnapshotAt >= previousAttemptAt - CRASH_EVIDENCE_SKEW_MS
        val decision = resolveStartupRecovery(
            previousAttempts = previous?.attempts ?: 0,
            previousAttemptPending = previous?.pending ?: false,
            previousUserLeft = previous?.userLeft ?: false,
            recoveryLatched = previous?.recovery ?: false,
            sameBuild = previous?.buildKey == buildKey,
            previousAttemptAt = previousAttemptAt,
            now = now,
            previousAttemptCrashed = lastLaunchCrashed,
        )
        isRecoveryMode = decision.recover
        observingStartup = !decision.recover
        // Write a tiny atomic marker file synchronously without SharedPreferences XML/fsync overhead.
        writeMarkerAtomic(
            dir = dir,
            marker = StartupRecoveryMarker(
                buildKey = buildKey,
                attempts = if (decision.recover) decision.failedAttempts else decision.failedAttempts + 1,
                pending = !decision.recover,
                recovery = decision.recover,
                userLeft = false,
                attemptAt = now,
            ),
        )
        Logger.recordStartupStage(if (decision.recover) "recovery_entered" else "application_start")
    }

    /**
     * 用户主动离开(Home/最近任务/划掉)。必须同步落盘：划掉后台会直接 force-stop，
     * 进程来不及走 onStop，只能靠这里留下"这次不是启动失败"的证据。
     */
    fun markUserLeave(context: Context) {
        if (isRecoveryMode) return
        val dir = context.noBackupFilesDir
        val previous = readMarker(dir)
        writeMarkerAtomic(
            dir = dir,
            marker = StartupRecoveryMarker(
                buildKey = previous?.buildKey ?: buildKey,
                attempts = previous?.attempts ?: 0,
                pending = previous?.pending ?: false,
                recovery = previous?.recovery ?: false,
                userLeft = true,
                attemptAt = previous?.attemptAt ?: System.currentTimeMillis(),
            ),
        )
    }

    fun prepareRetry(context: Context) {
        cancelStableCheck()
        // Keep the recovery latch on disk until success. Only this process leaves recovery;
        // an interrupted explicit retry must return to diagnostics even much later.
        writeMarkerAtomic(
            dir = context.noBackupFilesDir,
            marker = StartupRecoveryMarker(
                buildKey = buildKey,
                attempts = STARTUP_RECOVERY_THRESHOLD,
                pending = true,
                recovery = true,
                userLeft = false,
                attemptAt = System.currentTimeMillis(),
            ),
        )
        isRecoveryMode = false
        observingStartup = true
        Logger.recordStartupStage("recovery_retry")
    }

    fun onMainResumed(activity: Activity) {
        if (!observingStartup || isRecoveryMode) return
        cancelStableCheck()
        Logger.recordStartupStage("main_resumed")
        // Run only after MainActivity has remained resumed long enough for deferred startup.
        stableCallback = Runnable {
            stableCallback = null
            if (!activity.isFinishing && !activity.isDestroyed) {
                completeObservation(activity, "startup_stable")
            }
        }.also { handler.postDelayed(it, STARTUP_STABLE_FOREGROUND_MS) }
    }

    fun onMainPaused(activity: Activity? = null) {
        cancelStableCheck()
        if (observingStartup && !isRecoveryMode && activity?.isFinishing == true) {
            completeObservation(activity, "startup_user_exit")
        }
    }

    fun onMainStopped(activity: Activity) {
        cancelStableCheck()
        if (observingStartup && !activity.isChangingConfigurations && !isRecoveryMode) {
            // Leaving the app normally must not count as another startup crash.
            completeObservation(activity, "startup_left_foreground")
        }
    }

    private fun completeObservation(context: Context, stage: String) {
        observingStartup = false
        val dir = context.noBackupFilesDir
        val cleared = StartupRecoveryMarker(
            buildKey = buildKey,
            attempts = 0,
            pending = false,
            recovery = false,
            userLeft = false,
            attemptAt = System.currentTimeMillis(),
        )
        asyncWriter.execute { writeMarkerAtomic(dir, cleared) }
        Logger.recordStartupStage(stage)
    }

    private fun readMarker(dir: File): StartupRecoveryMarker? = synchronized(ioLock) {
        val file = File(dir, MARKER_FILE_NAME)
        if (!file.isFile) return@synchronized null
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        decodeStartupRecoveryMarker(raw)
    }

    private fun writeMarkerAtomic(dir: File, marker: StartupRecoveryMarker) = synchronized(ioLock) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val payload = encodeStartupRecoveryMarker(marker)
            val tmp = File(dir, MARKER_TMP_FILE_NAME)
            val target = File(dir, MARKER_FILE_NAME)
            FileOutputStream(tmp).use { it.write(payload) }
            if (!tmp.renameTo(target)) {
                FileOutputStream(target).use { it.write(payload) }
                tmp.delete()
            }
        }
    }

    private fun cancelStableCheck() {
        stableCallback?.let(handler::removeCallbacks)
        stableCallback = null
    }
}
