#!/bin/sh
# 启用仓库自带 git 钩子与门禁依赖。新克隆后跑一次即可。
#
# 为什么钩子要进 git 而不是放在 .git/hooks：
#   放 .git/hooks 里的钩子不同步、不可审查、换机器就丢，且谁都看不见它们存在。
#   进 .githooks 后，钩子的改动同样走 commit / review，也能被 CI 校验是否还在。
#
# 【为什么 chmod +x 在这里不可靠】
#   2026-12-07 审计发现：本机根文件系统是 erofs（ro 挂载），工作区在其之上，
#   `chmod +x` 返回 0 但 mode 位完全不变，`install -m 755` 也一样。git 于是打印
#   "hook was ignored because it's not set as executable" 并跳过全部钩子，
#   而脚本原本用 `|| true` 把失败吞掉，还照样打印「已启用」——谎报成功。
#   这里改为：chmod 后**实际校验**可执行位，校验不过就明确失败并给出原因，
#   绝不谎报。
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

git config core.hooksPath .githooks

# 逐个尝试加可执行位，并逐个实测是否真的生效。
# 注意：here-doc 里不能直接用反引号或 $(...)（会先被展开），所以下面用引号包裹的
# heredoc 并在提示文字里避免行内命令替换。
for hook in .githooks/*; do
    [ -f "$hook" ] || continue
    # BusyBox chmod 不保证支持 "+x"，两种写法都试，任一成功即可
    chmod 755 "$hook" 2>/dev/null || chmod +x "$hook" 2>/dev/null || true
done

not_executable=""
for hook in .githooks/*; do
    [ -f "$hook" ] || continue
    if [ ! -x "$hook" ]; then
        not_executable="$not_executable
  - $hook"
    fi
done

if [ -n "$not_executable" ]; then
    message="
[失败] 以下钩子加不上可执行位，git 会直接忽略它们：
$not_executable

  实测 chmod 返回 0 但 mode 位不变。常见原因：
    1. 工作区在只读文件系统上（本机根是 erofs ro 挂载）；
    2. 容器 / Android 的 FUSE 或 9p 挂载层不传递权限位。

  影响：git commit / git push 不会自动跑任何检查，门禁退化为「靠人记得手动跑」。

  可选对策（任选其一）：
    A. 把仓库放到支持权限位的文件系统（如 ext4 上的普通目录）重新检出；
    B. 不依赖 git 钩子，改用 CI 或提交前手动执行：
         python3 scripts/run_quality_gate.py
    C. 若确认这是本机限制、且接受「门禁靠自觉」，设置
         AIGO_ALLOW_NO_HOOKS=1 sh scripts/install-hooks.sh
       跳过本检查（会打印一次警告，不再阻塞）。
"
    printf '%s\n' "$message" >&2
    if [ "${AIGO_ALLOW_NO_HOOKS:-0}" = "1" ]; then
        echo >&2 "[警告] 已按 AIGO_ALLOW_NO_HOOKS=1 跳过：钩子不可用，门禁必须手动执行。"
    else
        exit 1
    fi
else
    echo "钩子可执行位校验通过。"
fi

echo "已启用 .githooks（core.hooksPath=.githooks）"
ls -1 .githooks | sed 's/^/  - /'

echo
echo "安装门禁 Python 依赖..."
sh scripts/install-gate-deps.sh

echo
echo "复核钩子与 core.filemode 状态..."
python3 scripts/check_git_hooks.py || {
    echo >&2
    echo >&2 "[注意] 钩子仍不可用（见上方说明）。门禁必须手动执行：" >&2
    echo >&2 "       PYTHONPATH=.venv-gate/lib python3 scripts/run_quality_gate.py" >&2
    exit 1
}

echo
echo "完成。现在："
echo "  - 提交时自动校验 commit 信息格式（Conventional Commits）与快速静态门禁"
echo "  - 推送时自动跑完整门禁（静态 + 编译 + 单测）"
echo "  - 赶时间可 AIGO_GATE_FAST=1 git push，但 CI 仍会补查"
