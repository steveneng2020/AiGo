#!/bin/sh
# 启用仓库自带 git 钩子与门禁依赖。新克隆后跑一次即可。
#
# 为什么钩子要进 git 而不是放在 .git/hooks：
#   放 .git/hooks 里的钩子不同步、不可审查、换机器就丢，且谁都看不见它们存在。
#   进 .githooks 后，钩子的改动同样走 commit / review，也能被 CI 校验是否还在。
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

git config core.hooksPath .githooks
chmod +x .githooks/* 2>/dev/null || true
echo "已启用 .githooks（core.hooksPath=.githooks）"
ls -1 .githooks | sed 's/^/  - /'

echo
echo "安装门禁 Python 依赖..."
sh scripts/install-gate-deps.sh

echo
echo "完成。现在："
echo "  - 提交时自动校验 commit 信息格式（Conventional Commits）与快速静态门禁"
echo "  - 推送时自动跑完整门禁（静态 + 编译 + 单测）"
echo "  - 赶时间可 AIGO_GATE_FAST=1 git push，但 CI 仍会补查"
