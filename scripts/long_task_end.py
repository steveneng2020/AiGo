#!/usr/bin/env python3
"""登记耗时任务的结束，让 check_long_task_supervision.py 能判定闭环。

用法：
    python3 scripts/long_task_end.py --id <登记id> --status success --vc 1490
"""
from __future__ import annotations

import argparse
import json
import sys
import time
from datetime import datetime, timezone, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
STATE_DIR = ROOT / ".aicode" / "long-tasks"
CN = timezone(timedelta(hours=8))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--id", required=True, help="long_task_begin.py 输出的登记 id")
    ap.add_argument("--status", required=True, choices=["success", "failed", "cancelled"])
    ap.add_argument("--vc", help="产物的 versionCode（可选，便于日后追溯）")
    ap.add_argument("--sha256", help="产物 SHA-256（可选）")
    ap.add_argument("--note", default="")
    ap.add_argument("--at", type=float, default=None, help="补登记实际结束的 Unix 时间戳（可选）")
    args = ap.parse_args()

    path = STATE_DIR / f"{args.id}.json"
    if not path.is_file():
        print(f"[失败] 找不到登记文件：{path}", file=sys.stderr)
        print("  可用登记 id 列表：", file=sys.stderr)
        for p in sorted(STATE_DIR.glob("*.json"))[-10:]:
            print(f"    {p.stem}", file=sys.stderr)
        return 1

    rec = json.loads(path.read_text(encoding="utf-8"))
    now = args.at if args.at is not None else time.time()
    end_at = now
    duration = round(end_at - rec.get("begin_at", end_at), 1)
    if rec.get("heartbeat_version", 0) >= 2 and duration >= 180 and not rec.get("heartbeats"):
        print(
            "[失败] 长任务运行超过 3 分钟但没有监督心跳；请先跑 long_task_heartbeat.py --id ...",
            file=sys.stderr,
        )
        return 1
    rec.update({
        "status": args.status,
        "end_at": end_at,
        "end_human": datetime.fromtimestamp(end_at, CN).strftime("%Y-%m-%d %H:%M:%S"),
        "duration_seconds": duration,
    })
    if args.vc:
        rec["versionCode"] = args.vc
    if args.sha256:
        rec["sha256"] = args.sha256
    if args.note:
        rec["note"] = (rec.get("note") or "") + ("\n" if rec.get("note") else "") + args.note

    path.write_text(json.dumps(rec, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[已闭环] {args.id} -> {args.status}，耗时 {rec['duration_seconds']}s")
    return 0


if __name__ == "__main__":
    sys.exit(main())
