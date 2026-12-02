"""合并上游时的本地定制修复：把「用户主动离开」标记补回 MainActivity。

上游每次改动 MainActivity 都可能与本地 startup-recovery 修复冲突。本脚本以合并后的
文件（默认用上游版本覆盖）为基础，幂等补两处调用：

- onUserLeaveHint() 中，在 miniPlayerManager.markUserLeaveHint() 之前
- onDestroy() 结尾 super.onDestroy() 之前

只依赖这两处固定锚点，符号不存在时直接失败，避免静默产出坏代码。
"""

from __future__ import annotations

import sys

PATH = "app/src/main/java/com/android/purebilibili/MainActivity.kt"
MARK_LEAVE = "        StartupRecovery.markUserLeave(this)\n"
MARK_FINISH = "        if (isFinishing) StartupRecovery.markUserLeave(this)\n"


def main() -> int:
    src = open(PATH, encoding="utf-8").read()

    if "import com.android.purebilibili.app.StartupRecovery" not in src:
        print("ERROR: StartupRecovery import missing", file=sys.stderr)
        return 1

    if MARK_LEAVE not in src:
        try:
            start = src.index("override fun onUserLeaveHint()")
            anchor = src.index("        miniPlayerManager.markUserLeaveHint()", start)
        except ValueError:
            print("ERROR: onUserLeaveHint anchor missing", file=sys.stderr)
            return 1
        src = src[:anchor] + MARK_LEAVE + src[anchor:]
        print("patched: onUserLeaveHint")

    if MARK_FINISH not in src:
        try:
            decl = src.index("override fun onDestroy()")
            anchor = src.index("        super.onDestroy()\n    }\n", decl)
        except ValueError:
            print("ERROR: onDestroy anchor missing", file=sys.stderr)
            return 1
        src = src[:anchor] + MARK_FINISH + src[anchor:]
        print("patched: onDestroy")

    if src.count("StartupRecovery.markUserLeave(this)") != 2:
        print("ERROR: unexpected marker count", file=sys.stderr)
        return 1

    open(PATH, "w", encoding="utf-8", newline="").write(src)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
