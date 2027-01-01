#!/usr/bin/env python3
"""登记一个耗时任务的开始，并强制要求写明监督子代理 ID。

用法一（登记，正式流程）：
    python3 scripts/long_task_begin.py \
        --kind gradle --label "release vc1490" \
        --supervise-task-id 20d4f9e4-868b-40ac-8fa9-6aaef6b504a2

用法二（自检，不确定某命令该不该派时）：
    python3 scripts/long_task_begin.py --check "sh gradlew :app:assembleUniversalRelease"
    # 输出「需要派监督者」或「不需要派」，并给依据

为什么要求 --supervise-task-id 必填：
    用户 2026-12-07 明确要求「长流程必须派子代理盯进度」。我连续 3 次只跑了
    notify=true 就以为够了，导致构建结束后 20 多分钟无人上报。把「派监督者」
    做成登记时的必填参数，忘了派就登记不了，也就跑不起来。
"""
from __future__ import annotations

import argparse
import json
import re
import sys
import time
from datetime import datetime, timezone, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
STATE_DIR = ROOT / ".aicode" / "long-tasks"
CN = timezone(timedelta(hours=8))

# ── 长任务判定规则（与规范手册「子代理.md」第一节一致）────────────────────
# 1. 类别命中：这些模式的命令一律需要监督
LONG_PATTERNS = [
    (r"\bfast_release\.py\b", "本机 Universal Release 编译和打包"),
    (r"\bgradlew?\b.*\b(compile|assemble|test|bundle)\w*", "Gradle 构建/测试"),
    (r"\bgradlew?\b", "Gradle（任何调用都可能触发全量）"),
    (r"\bpip3?\s+install\b", "Python 依赖安装"),
    (r"\bnpm\s+(install|ci)\b", "npm 依赖安装"),
    (r"\bpip\s+download\b", "依赖下载"),
    (r"\bcur[l]\b.*(download|-O|--output)", "文件下载"),
    (r"\bwget\b", "文件下载"),
    (r"\bdocker\s+pull\b", "镜像拉取"),
    # 无进度反馈且实测超 30 秒
    (r"\bdu\s+(-sh|-s|-ch)\b.*app/build", "du 扫 build（实测 27s，零输出）"),
    (r"run_quality_gate\.py", "完整门禁（实测 69s，零输出）"),
    # 任务类：派子代理干的重活，还要再派一个监查
    (r"\btask\s+create\b.*(审计|审查|audit|重构|refactor|全仓|批量|逐个)", "任务类长任务（派子代理）"),
    (r"(审计|审查|audit).*(全项目|全仓|所有|逐文件|逐提交)", "任务类长任务（派子代理）"),
]

# 2. 已知秒级命令：明确不需要派
FAST_PATTERNS = [
    (r"^git\s+(ls-files|log|show|status|diff|grep|rev-parse|rev-list)\b", "git 查询类"),
    (r"verify_manifest\.py", "清单对账（0.18s）"),
    (r"check_merge_residue\.py", "冲突标记检查（4.3s）"),
    (r"check_upstream_reuse\.py", "上游复用检查（5.7s）"),
    (r"check_long_task_supervision\.py", "长任务监督检查（0.08s）"),
    (r"^find\s+", "find 遍历（3.2s）"),
    (r"^ls\b", "目录列举"),
]

# 3. 边界情形：不派监督者，但要留意
BORDERLINE_PATTERNS = [
    (r"check_migrations\.py", "迁移对账（实测 15.3s，内存吃紧时可能更久）"),
]


def classify(cmd: str) -> tuple[str, str]:
    """返回 (判定, 依据)。判定为 long / borderline / fast / unknown。"""
    c = cmd.strip()

    for pat, why in LONG_PATTERNS:
        if re.search(pat, c):
            return "long", why

    for pat, why in BORDERLINE_PATTERNS:
        if re.search(pat, c):
            return "borderline", why

    for pat, why in FAST_PATTERNS:
        if re.search(pat, c):
            return "fast", why

    return "unknown", "无法归类"


def do_check(cmd: str) -> int:
    verdict, why = classify(cmd)
    print(f"命令: {cmd}")
    print(f"判定: {verdict}    依据: {why}")
    print()
    if verdict == "long":
        if "任务类" in why:
            print("→ **需要**再派一个【监查子代理】盯它的产出文件")
            print("  登记时 --kind task，supervise_task_id 填监查子代理的 ID（不是被审计的那个）")
            print("  监查员只看产出文件的大小/mtime，不看子代理状态字段")
        else:
            print("→ **需要**派监督子代理，并跑 long_task_begin.py 登记 supervise_task_id")
            print("  启动方式：terminal start + notify=true")
            print("  同一轮回复内必须 task create，不要等「想起来了再派」")
        return 1  # 用非零提醒「这是长任务，别忘派」
    if verdict == "borderline":
        print("→ 不必派监督者，但不要在它前后紧挨着做别的重活。")
        return 0
    if verdict == "fast":
        print("→ 不需要派监督者（秒级命令，结果立刻可见）")
        return 0
    print("→ **无法判断，按长任务处理**：多派一次的成本是几百 token，")
    print("  漏派的成本是用户几十分钟的信息真空。")
    return 1


def do_begin(kind: str, label: str, sup: str, note: str) -> int:
    sup = sup.strip()
    if not sup:
        print("[失败] --supervise-task-id 不能为空：长任务必须先派子代理盯进度。", file=sys.stderr)
        return 1

    STATE_DIR.mkdir(parents=True, exist_ok=True)
    now = time.time()
    ts = datetime.fromtimestamp(now, CN).strftime("%Y%m%d-%H%M%S")
    slug = "".join(ch if ch.isalnum() else "-" for ch in label)[:40].strip("-")
    rec_id = f"{ts}-{slug}" if slug else ts
    path = STATE_DIR / f"{rec_id}.json"

    rec = {
        "id": rec_id,
        "kind": kind,
        "label": label,
        "supervise_task_id": sup,
        "status": "running",
        "begin_at": now,
        "begin_human": datetime.fromtimestamp(now, CN).strftime("%Y-%m-%d %H:%M:%S"),
        "note": note,
        "heartbeat_version": 2,
        "heartbeats": [],
    }
    path.write_text(json.dumps(rec, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[已登记] {rec_id}")
    print(f"  监督子代理: {sup}")
    print(f"  结束任务时请跑：python3 scripts/long_task_end.py --id {rec_id} --status success|failed")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", metavar="COMMAND", help="只判定该命令是否需要派监督者，不登记")
    ap.add_argument(
        "--kind", default="gradle",
        help="任务类型：gradle / npm / test（命令类）或 task（派子代理的任务类）",
    )
    ap.add_argument("--label", default="", help="人可读标签，如 release vc1490")
    ap.add_argument("--supervise-task-id", default="", help="盯着这个任务的子代理 ID（登记时必填）")
    ap.add_argument("--note", default="")
    args = ap.parse_args()

    if args.check:
        return do_check(args.check)

    if not args.label:
        print("[失败] 登记时必须提供 --label", file=sys.stderr)
        return 1
    return do_begin(args.kind, args.label, args.supervise_task_id, args.note)


if __name__ == "__main__":
    sys.exit(main())
