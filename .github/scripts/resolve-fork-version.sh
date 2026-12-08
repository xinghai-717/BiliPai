#!/usr/bin/env bash
# 从 tag（形如 v0.12.2-bilipai.1）推导本 fork 的版本号，并写入 $GITHUB_OUTPUT。
# 规则：versionName = <上游版本>-bilipai.<N>，versionCode = 上游 build × 100 + N。
#
# 用法：resolve-fork-version.sh <tag> <显式 versionName 或空> <显式 versionCode 或空>
# 必须在仓库根目录执行（要读 app/build.gradle.kts 里的上游基线）。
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
  FORK_BASE="${BASH_REMATCH[1]}"
  FORK_N="${BASH_REMATCH[2]}"
  if [ "${FORK_BASE}" != "${BASE_NAME}" ]; then
    echo "::warning::tag 基线 ${FORK_BASE} 与 build.gradle.kts 基线 ${BASE_NAME} 不一致，versionCode 仍按当前基线计算"
  fi
  if [ -z "${NAME}" ]; then NAME="${FORK_BASE}-bilipai.${FORK_N}"; fi
  if [ -z "${CODE}" ]; then CODE=$(( BASE_CODE * 100 + 10#${FORK_N} )); fi
fi

if [ -z "${NAME}" ]; then NAME="${BASE_NAME}"; fi
if [ -z "${CODE}" ]; then CODE="${BASE_CODE}"; fi

if [ -z "${NAME}" ] || [ -z "${CODE}" ]; then
  echo "::error::无法解析版本号 name='${NAME}' code='${CODE}'"
  exit 1
fi

echo "name=${NAME}" >> "${GITHUB_OUTPUT}"
echo "code=${CODE}" >> "${GITHUB_OUTPUT}"
echo "版本：${NAME} (${CODE})，tag=${TAG}"
