#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

MODE="${1:-all}"
if [[ $# -gt 0 ]]; then
  shift
fi

# 模块边界用「任务 + 类名」显式写清楚；all 模式把三组检查合并成一次 Gradle 调用，
# 只付一次配置阶段和一次 Kotlin 编译，lint 也只跑一遍（ciChecks=all）。
DETECTOR_TESTS=(
  'com.android.purebilibili.lint.StyleDetectorTest'
  'com.android.purebilibili.lint.PerformanceDetectorTest'
  'com.android.purebilibili.lint.OversizedComposableDetectorTest'
  'com.android.purebilibili.lint.ModelStabilityDetectorTest'
)
APP_CORRECTNESS_TESTS=(
  'com.android.purebilibili.feature.settings.AppUpdateCheckerTest'
  'com.android.purebilibili.feature.settings.AppBuildVerificationPolicyTest'
  'com.android.purebilibili.core.store.SerializedSettingsCacheWriterTest'
  'com.android.purebilibili.core.store.AppNavigationSettingsMappingPolicyTest.gestureRotationAndTranslationPreferencesAreIndependent'
  'com.android.purebilibili.core.store.AppNavigationSettingsMappingPolicyTest.populatedPreferences_mapToNavigationSettingsCorrectly'
  'com.android.purebilibili.core.store.ThemeSelectionMigrationPolicyTest'
)
APP_PERFORMANCE_TESTS=(
  'com.android.purebilibili.core.ui.transition.BlurRenderEffectCacheTest'
  'com.android.purebilibili.core.ui.performance.AppDisplayModePreferenceTest'
  'com.android.purebilibili.core.ui.performance.RuntimeVisualGuardTrackerTest'
)
# 播放链路的行为策略（心跳节拍、上报门槛）也纳入回归，避免上报逻辑悄悄退化。
APP_PLAYBACK_TESTS=(
  'com.android.purebilibili.feature.video.playback.policy.PlaybackAncillaryTaskPolicyTest'
)
DESIGN_SYSTEM_TESTS=(
  'com.android.purebilibili.core.ui.adaptive.RuntimeVisualGuardPolicyTest'
  'com.android.purebilibili.core.ui.adaptive.RuntimeVisualGuardSignalPolicyTest'
)

GRADLE_TASKS=()

add_filters() {
  local name
  for name in "$@"; do
    GRADLE_TASKS+=('--tests' "$name")
  done
}

case "$MODE" in
all)
    GRADLE_TASKS+=(:ci-lint:test)
    add_filters "${DETECTOR_TESTS[@]}"
    GRADLE_TASKS+=(:app:testDebugUnitTest)
    add_filters "${APP_CORRECTNESS_TESTS[@]}" "${APP_PERFORMANCE_TESTS[@]}" "${APP_PLAYBACK_TESTS[@]}"
    GRADLE_TASKS+=(:design-system:testDebugUnitTest)
    add_filters "${DESIGN_SYSTEM_TESTS[@]}"
    # 一次 lint 同时覆盖 performance（fatal）与 style（warning）两组规则。
    GRADLE_TASKS+=(:app:lintDebug -Pbili.ciChecks=all)
    ;;
  correctness)
    GRADLE_TASKS+=(:app:testDebugUnitTest)
    add_filters "${APP_CORRECTNESS_TESTS[@]}"
    ;;
  style)
    GRADLE_TASKS+=(:ci-lint:test)
    add_filters 'com.android.purebilibili.lint.StyleDetectorTest'
    GRADLE_TASKS+=(:app:lintDebug -Pbili.ciChecks=style)
    ;;
  performance)
    GRADLE_TASKS+=(:ci-lint:test)
    add_filters \
      'com.android.purebilibili.lint.PerformanceDetectorTest' \
      'com.android.purebilibili.lint.OversizedComposableDetectorTest' \
      'com.android.purebilibili.lint.ModelStabilityDetectorTest'
    GRADLE_TASKS+=(:app:testDebugUnitTest)
    add_filters "${APP_PERFORMANCE_TESTS[@]}"
    GRADLE_TASKS+=(:design-system:testDebugUnitTest)
    add_filters "${DESIGN_SYSTEM_TESTS[@]}"
    GRADLE_TASKS+=(:app:lintDebug -Pbili.ciChecks=performance)
    ;;
  *)
    echo "Usage: bash scripts/ci_quality.sh {all|correctness|style|performance} [Gradle options...]" >&2
    exit 2
    ;;
esac

# Keep independent reports without hiding compilation, checker or behavior failures.
# CI 可通过 CI_GRADLE_MAX_WORKERS 覆盖 worker 数（默认沿用 gradle.properties）。
MAX_WORKERS_ARGS=()
if [[ -n "${CI_GRADLE_MAX_WORKERS:-}" ]]; then
  MAX_WORKERS_ARGS=(--max-workers "$CI_GRADLE_MAX_WORKERS")
fi

GRADLE_CMD=(
  bash ./gradlew
  ${MAX_WORKERS_ARGS[@]+"${MAX_WORKERS_ARGS[@]}"}
  "${GRADLE_TASKS[@]}"
  --continue --no-daemon --console=plain "$@"
)

if [[ "${CI_QUALITY_PRINT_ONLY:-}" = "1" ]]; then
  printf '%q ' "${GRADLE_CMD[@]}"
  printf '\n'
  exit 0
fi

"${GRADLE_CMD[@]}"
