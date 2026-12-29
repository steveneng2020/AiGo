#!/bin/sh
# 启用仓库自带 git 钩子与门禁依赖。新克隆后跑一次即可。
#
# 为什么钩子要进 git 而不是放在 .git/hooks：
#   放 .git/hooks 里的钩子不同步、不可审查、换机器就丢，且谁都看不见它们存在。
#   进 .githooks 后，钩子的改动同样走 commit / review，也能被 CI 校验是否还在。
#
# 【为什么本机不能直接执行 .githooks】
#   工作区位于 Android FUSE 共享存储：文件固定 660、挂载带 noexec，chmod 返回 0
#   但权限位不变，Git 会打印 "hook was ignored because it's not set as executable"
#   并跳过全部钩子。脚本会实测可执行性；不可执行时自动在应用私有目录（支持 exec）
#   生成 wrapper，wrapper 用 /bin/sh 读取仓库里的 .githooks 源脚本。
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
SRC_DIR="$ROOT/.githooks"
HOOK_NAMES="commit-msg pre-commit pre-push"

quote_double() {
    printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g; s/\$/\\$/g; s/`/\\`/g'
}

probe_exec() {
    dir="$1"
    [ -d "$dir" ] || return 1
    probe="$dir/.exec-probe-$$"
    printf '#!/bin/sh\nexit 0\n' > "$probe" 2>/dev/null || return 1
    chmod 755 "$probe" 2>/dev/null || chmod +x "$probe" 2>/dev/null || true
    if [ -x "$probe" ] && "$probe" >/dev/null 2>&1; then
        rm -f "$probe" 2>/dev/null || true
        return 0
    fi
    rm -f "$probe" 2>/dev/null || true
    return 1
}

# 先尝试传统模式：给 .githooks/* 加执行位并实测执行。
for hook in "$SRC_DIR"/*; do
    [ -f "$hook" ] || continue
    chmod 755 "$hook" 2>/dev/null || chmod +x "$hook" 2>/dev/null || true
done

direct_ok=1
for name in $HOOK_NAMES; do
    [ -x "$SRC_DIR/$name" ] || direct_ok=0
done
if [ "$direct_ok" = 1 ] && probe_exec "$SRC_DIR"; then
    git config core.hooksPath .githooks
    echo "已启用 .githooks（直接执行模式）"
else
    if [ -n "${AIGO_HOOK_WRAPPER_DIR:-}" ]; then
        wrapper_base="$AIGO_HOOK_WRAPPER_DIR"
    else
        wrapper_base="${HOME:-/root}/.aicode/git-hooks"
    fi
    if command -v sha256sum >/dev/null 2>&1; then
        repo_key=$(printf '%s' "$ROOT" | sha256sum | cut -c1-12)
    elif command -v cksum >/dev/null 2>&1; then
        repo_key=$(printf '%s' "$ROOT" | cksum | awk '{print $1}')
    else
        repo_key=$(basename "$ROOT")
    fi
    wrapper_dir="$wrapper_base/$repo_key"

    if mkdir -p "$wrapper_dir" 2>/dev/null && probe_exec "$wrapper_dir"; then
        for name in $HOOK_NAMES; do
            source="$SRC_DIR/$name"
            wrapper="$wrapper_dir/$name"
            escaped=$(quote_double "$source")
            printf '#!/bin/sh\nexec /bin/sh "%s" "$@"\n' "$escaped" > "$wrapper"
            chmod 755 "$wrapper" 2>/dev/null || chmod +x "$wrapper" 2>/dev/null || true
            if [ ! -x "$wrapper" ]; then
                echo "[FAIL] 无法让 wrapper 可执行: $wrapper" >&2
                exit 1
            fi
        done
        git config core.hooksPath "$wrapper_dir"
        echo "FUSE/noexec 环境：已启用 wrapper 模式"
        echo "  core.hooksPath=$wrapper_dir"
        echo "  源钩子仍为 $SRC_DIR"
        echo "  恢复直接模式：git config core.hooksPath .githooks"
    else
        message="
[失败] .githooks 与私有 wrapper 目录都无法执行，git 会忽略全部钩子。
  仓库: $SRC_DIR
  wrapper 目标: $wrapper_dir
  本机工作区可能在 FUSE/noexec 挂载上，chmod 不改权限位。
  处理：换支持 exec 的文件系统重新检出，或改用 CI/手动门禁：
    PYTHONPATH=.venv-gate/lib python3 scripts/run_quality_gate.py
"
        printf '%s\n' "$message" >&2
        if [ "${AIGO_ALLOW_NO_HOOKS:-0}" = "1" ]; then
            echo >&2 "[警告] 已按 AIGO_ALLOW_NO_HOOKS=1 跳过：钩子不可用，门禁必须手动执行。"
            git config core.hooksPath .githooks
        else
            exit 1
        fi
    fi
fi

echo
echo "安装门禁 Python 依赖..."
sh scripts/install-gate-deps.sh

echo
echo "复核钩子状态..."
python3 scripts/check_git_hooks.py || {
    echo >&2
    echo >&2 "[注意] 钩子仍不可用。门禁必须手动执行："
    echo >&2 "       PYTHONPATH=.venv-gate/lib python3 scripts/run_quality_gate.py" >&2
    exit 1
}

echo
echo "完成。现在："
echo "  - 提交时自动校验 commit 信息格式（Conventional Commits）与快速静态门禁"
echo "  - 推送时自动跑完整门禁（静态 + 编译 + 单测）"
echo "  - 赶时间可 AIGO_GATE_FAST=1 git push，但 CI 仍会补查"
