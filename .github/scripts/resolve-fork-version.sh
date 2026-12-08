#!/usr/bin/env bash
# 推导本 fork 的版本号，并写入 $GITHUB_OUTPUT（name / code / tag）。
# 规则：versionName = <上游版本>-bilipai.<N>，versionCode = 上游 build × 100 + N。
#
# 用法：resolve-fork-version.sh <tag 或分支名或空> <显式 versionName 或空> <显式 versionCode 或空>
# 必须在仓库根目录执行（要读 app/build.gradle.kts 里的上游基线）。
#
# 三种输入：
#   1. v0.12.2-bilipai.3 —— 从 tag 直接取版本号（tag 推送、upstream-sync 的 dispatch）。
#   2. v0.12.2          —— 上游原版 tag，用上游版本号。
#   3. 空 / main / 分支名 —— 手动 dispatch 没填版本时，自动分配下一个 fork 序号，
#      并从仓库已有 tag 推断，避免静默退回上游基线（曾经因此把 0.12.2 当成新版本发出去）。
set -euo pipefail

TAG="${1:-}"
NAME="${2:-}"
CODE="${3:-}"

BASE_NAME="$(grep -m1 -E '^[[:space:]]*versionName = ' app/build.gradle.kts | grep -oE '"[^"]+"' | tail -n 1 | tr -d '"')"
BASE_CODE="$(grep -m1 -E '^[[:space:]]*versionCode = ' app/build.gradle.kts | grep -oE '[0-9]+' | tail -n 1)"
BASE_NAME="${BASE_NAME%%-bilipai.*}"
if [ -n "${BASE_CODE}" ] && [ "${BASE_CODE}" -gt 9999 ]; then
  BASE_CODE=$(( BASE_CODE / 100 ))
fi

if [[ "${TAG}" =~ ^v(.+)-bilipai\.([0-9]+)$ ]]; then
  # 形如 v0.12.2-bilipai.3：版本号直接来自 tag。
  FORK_BASE="${BASH_REMATCH[1]}"
  FORK_N="${BASH_REMATCH[2]}"
  if [ "${FORK_BASE}" != "${BASE_NAME}" ]; then
    echo "::warning::tag 基线 ${FORK_BASE} 与 build.gradle.kts 基线 ${BASE_NAME} 不一致，versionCode 仍按当前基线计算"
  fi
  if [ -z "${NAME}" ]; then NAME="${FORK_BASE}-bilipai.${FORK_N}"; fi
  if [ -z "${CODE}" ]; then CODE=$(( BASE_CODE * 100 + 10#${FORK_N} )); fi
elif [[ "${TAG}" =~ ^v(.+)$ ]]; then
  # 上游原版 tag：沿用上游版本号，不加 fork 后缀。
  UPSTREAM_BASE="${BASH_REMATCH[1]}"
  if [ -z "${NAME}" ]; then NAME="${UPSTREAM_BASE}"; fi
  if [ -z "${CODE}" ]; then CODE="${BASE_CODE}"; fi
else
  # 没有 tag（手动 dispatch 点了默认值）：自动接在当前基线后面。
  if [ -z "${NAME}" ]; then
    NEXT_N=1
    if command -v git >/dev/null 2>&1; then
      while IFS= read -r existing; do
        [[ -z "${existing}" ]] && continue
        n="${existing##*-bilipai.}"
        if [[ "${n}" =~ ^[0-9]+$ ]] && (( 10#${n} >= NEXT_N )); then
          NEXT_N=$(( 10#${n} + 1 ))
        fi
      done < <(git tag --list "v${BASE_NAME}-bilipai.*")
    fi
    echo "::warning::未提供 tag 或版本号，自动使用 ${BASE_NAME}-bilipai.${NEXT_N}"
    NAME="${BASE_NAME}-bilipai.${NEXT_N}"
  fi
  if [ -z "${CODE}" ]; then
    if [[ "${NAME}" =~ ^.+-bilipai\.([0-9]+)$ ]]; then
      CODE=$(( BASE_CODE * 100 + 10#${BASH_REMATCH[1]} ))
    else
      CODE="${BASE_CODE}"
    fi
  fi
fi

if [ -z "${NAME}" ] || [ -z "${CODE}" ]; then
  echo "::error::无法解析版本号 name='${NAME}' code='${CODE}'"
  exit 1
fi

# 发布用的 tag：显式 v* 原样使用，自动推导出来的则补上 v 前缀。
if [[ "${TAG}" == v* ]]; then
  TAG_OUT="${TAG}"
else
  TAG_OUT="v${NAME}"
fi

echo "name=${NAME}" >> "${GITHUB_OUTPUT}"
echo "code=${CODE}" >> "${GITHUB_OUTPUT}"
echo "tag=${TAG_OUT}" >> "${GITHUB_OUTPUT}"
echo "版本：${NAME} (${CODE})，tag=${TAG_OUT}"
