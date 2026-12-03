#!/bin/sh
# 安装门禁脚本的 Python 依赖到项目本地目录 .venv-gate/lib。
#
# 为什么不用 python3 -m venv：
#   Alpine 的 python3 打包时去掉了 venv 的 ensurepip 部分，`python3 -m venv` 建出来的
#   目录里没有可用的 pip，`--without-pip` 又装不了包。所以直接 pip --target 到本地目录，
#   由 run_quality_gate.py 通过 PYTHONPATH 注入。
#
# 为什么装到项目目录而不是系统：
#   一是不污染系统 Python（PEP 668 的 externally-managed 会直接拒绝装），
#   二是换机器 / 重装容器后跟着仓库重新装一次即可，不依赖全局状态。
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
TARGET="$ROOT/.venv-gate/lib"
REQ="$ROOT/scripts/requirements-gate.txt"

[ -f "$REQ" ] || { echo "缺少 $REQ" >&2; exit 1; }

PIP=""
for cand in pip3 pip; do
  command -v "$cand" >/dev/null 2>&1 && { PIP=$cand; break; }
done
if [ -z "$PIP" ]; then
  echo "找不到 pip。请先安装 pip 后重试：" >&2
  echo "  apk add py3-pip        # Alpine" >&2
  echo "  apt-get install python3-pip   # Debian/Ubuntu" >&2
  exit 1
fi

mkdir -p "$TARGET"
"$PIP" install --quiet --upgrade --target "$TARGET" -r "$REQ"

echo "依赖已安装到 $TARGET"
echo
echo "让门禁找到它们（三选一）："
echo "  1) 直接用统一入口：python3 scripts/run_quality_gate.py   # 会自动注入"
echo "  2) 单独跑某个 checker：PYTHONPATH=.venv-gate/lib python3 scripts/check_workflows.py"
echo "  3) 写进 shell 环境：export PYTHONPATH=\"\$PWD/.venv-gate/lib\""
