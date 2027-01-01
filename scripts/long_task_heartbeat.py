#!/usr/bin/env python3
"""记录长任务监督心跳：证明运行期间有人持续检查，而不是派完子代理就消失。"""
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
    ap.add_argument("--note", default="", help="本次检查到的进度摘要")
    args = ap.parse_args()
    path = STATE_DIR / f"{args.id}.json"
    if not path.is_file():
        print(f"[失败] 找不到登记文件：{path}", file=sys.stderr)
        return 1
    rec = json.loads(path.read_text(encoding="utf-8"))
    now = time.time()
    beats = rec.setdefault("heartbeats", [])
    beats.append({
        "at": now,
        "at_human": datetime.fromtimestamp(now, CN).strftime("%Y-%m-%d %H:%M:%S"),
        "note": args.note,
    })
    path.write_text(json.dumps(rec, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[心跳] {args.id} 第 {len(beats)} 次：{args.note or '-'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
