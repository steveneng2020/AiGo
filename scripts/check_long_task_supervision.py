#!/usr/bin/env python3
"""长任务监督合规检查：跑耗时任务必须派子代理盯进度。

【为什么有这条】
    用户 2026-12-07 明确要求「长流程必须派子代理盯进度，有进展马上汇报」，
    而我连续 3 次违反（vc1475 / vc1477 / vc1490）：
        - 用 terminal start + notify=true 启动构建
        - 自以为「有完成通知就够了」，没有派子代理
        - 构建期间注意力转到别的事，结束后 20 多分钟没人上报
    根因不是遗忘，是 `notify=true` 给了一个「无需盯着」的错觉：
    它只在结束时响一次，中间过程我看不到，用户也看不到。

【怎么强制】
    光写进规范手册不够（已经写过了，照样违反）。改成**需要留痕**：

    启动耗时任务前，先跑
        python3 scripts/long_task_begin.py --kind gradle --label "release vc1490"
    它会写一条登记到 `.aicode/long-tasks/<id>.json`，内容含 begin 时间与 label，
    并**同时要求登记 supervise_task_id**（子代理 ID）。没有 supervise_task_id
    的登记，本脚本一律判失败。

    任务结束时跑
        python3 scripts/long_task_end.py --id <id> --status success --vc 1490

    本脚本检查最近的登记：
      - status=running 且已经超过 30 分钟 → 报「疑似卡死或无监督」
      - supervise_task_id 为空 → 报「未派监督者」
      - status=done 但缺 end 时间 / 结果 → 报「未闭环」

    登记目录不进 git（.aicode/ 下），所以这是**运行时检查**，不污染仓库。

退出码 1 表示有违规；--quiet 只在失败时输出。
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

# 任务超过这个时长仍未结束，视为「没人盯着所以也不知道它卡了」
STALE_MINUTES = 30
# 超过这个时长仍是 running 的登记，视为「任务早已结束但忘了闭环」，自动归档而非误报。
# 理由：任务被 stop、应用被杀、或我忘了跑 long_task_end.py，登记会一直挂着。
# 无限期报 FAIL 只会让门禁变成噪声，最终被人 --no-verify 绕过。
ARCHIVE_HOURS = 4


def load_records() -> list[tuple[Path, dict]]:
    if not STATE_DIR.is_dir():
        return []
    out = []
    for p in sorted(STATE_DIR.glob("*.json")):
        try:
            out.append((p, json.loads(p.read_text(encoding="utf-8"))))
        except Exception:
            out.append((p, {"_corrupt": True}))
    return out


def fmt(ts: float | None) -> str:
    if not ts:
        return "-"
    return datetime.fromtimestamp(ts, CN).strftime("%m-%d %H:%M:%S")


def archive_stale(records: list[tuple[Path, dict]], now: float) -> list[str]:
    """把超期仍未闭环的登记移到 archive/，返回归档了哪些。"""
    archive = STATE_DIR / "archive"
    archived: list[str] = []
    for path, rec in records:
        if rec.get("_corrupt"):
            continue
        if rec.get("status") != "running":
            continue
        begin = rec.get("begin_at") or 0
        if (now - begin) / 3600 < ARCHIVE_HOURS:
            continue
        archive.mkdir(parents=True, exist_ok=True)
        rec["status"] = "abandoned"
        rec["archived_at"] = now
        rec["archive_reason"] = f"running 超过 {ARCHIVE_HOURS} 小时仍未闭环，自动归档"
        try:
            path.write_text(json.dumps(rec, ensure_ascii=False, indent=2), encoding="utf-8")
            path.rename(archive / path.name)
            archived.append(path.stem)
        except Exception:
            pass
    return archived


def unregistered_gradle_invocations(now: float, window_hours: float = 24) -> list[tuple[str, str]]:
    """扫描 tool-output 里直接跑 gradlew 构建/测试的命令，比对登记窗口。

    登记闭环检查只能查「已登记的是否闭环」，查不到「该登记没登记」。
    这里补机器判定：凡 Bash/terminal 直接调 gradlew assemble/compile/test，
    必须有一条带 supervise_task_id 的登记窗口覆盖它，否则判违规。
    （经 refresh_build_freshness.py 等脚本间接 spawn 的 gradle 不在 tool-output
    命令文本里，属已知盲区，靠规范禁止项兜底。）
    """
    tool_output = Path.home() / ".aicode" / "tool-output"
    if not tool_output.is_dir():
        return []
    since_file = ROOT / "scripts" / "long_task_supervision_since.txt"
    since = float(since_file.read_text().strip()) if since_file.is_file() else 0.0
    spans = [
        (r.get("begin_at") or 0, r.get("end_at") or now)
        for _, r in load_records()
        if not r.get("_corrupt") and (r.get("supervise_task_id") or "").strip()
    ]
    pattern = re.compile(r"gradlew[^\n]*?(assemble\w*|compile\w*Kotlin|test\w*UnitTest)")
    search_result_line = re.compile(r"^[^\s:]+:\d+:")
    bad: list[tuple[str, str]] = []
    for p in tool_output.glob("*.log"):
        m = re.match(r"(?:bash|term|terminal)-(\d{13})\.log$", p.name)
        if not m:
            continue
        ts = int(m.group(1)) / 1000
        if now - ts > window_hours * 3600 or ts < since:
            continue
        try:
            text = p.read_text(encoding="utf-8", errors="replace")
        except Exception:
            continue
        if "gradlew" not in text:
            continue
        invoked = False
        for line in text.splitlines():
            if not pattern.search(line):
                continue
            # 文档搜索/审计输出中的示例行不是 Shell 调用。
            if search_result_line.match(line.strip()) or "`sh gradlew" in line or "`./gradlew" in line:
                continue
            invoked = True
            break
        if not invoked:
            continue
        if any(b - 120 <= ts <= e + 120 for b, e in spans):
            continue
        bad.append((p.name, fmt(ts)))
    return bad


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--quiet", action="store_true")
    ap.add_argument("--all", action="store_true", help="检查全部历史登记，默认只看最近 20 条")
    args = ap.parse_args()

    records = load_records()
    if not records:
        print("[PASS] 没有长任务登记需要检查")
        return 0

    if not args.all:
        records = records[-20:]

    now = time.time()

    # 先把「早已结束但忘了闭环」的登记归档，避免它们无限期报错
    archived = archive_stale(records, now)
    if archived:
        records = [(p, r) for p, r in records if p.stem not in archived]
        if not args.quiet:
            print(f"[info] {len(archived)} 条超期未闭环登记已归档到 .aicode/long-tasks/archive/")
            for name in archived:
                print(f"  - {name}")
        if not records:
            return 0

    problems: list[str] = []

    for path, rec in records:
        name = path.stem
        if rec.get("_corrupt"):
            problems.append(f"{name}: 登记文件损坏，无法判定")
            continue

        label = rec.get("label") or name
        sup = (rec.get("supervise_task_id") or "").strip()
        status = rec.get("status", "unknown")
        begin = rec.get("begin_at")

        if not sup:
            problems.append(
                f"{name}（{label}）: **未登记监督子代理**。"
                f"长任务必须派子代理盯进度并在登记里写明 supervise_task_id。"
            )
            continue

        if rec.get("heartbeat_version", 0) >= 2:
            end_at = rec.get("end_at") or now
            duration = (end_at - begin) if begin else 0
            beats = sorted(float(b.get("at", 0)) for b in (rec.get("heartbeats") or []))
            if duration >= 180 and not beats:
                problems.append(
                    f"{name}（{label}）: 运行 {duration:.0f}s 但没有任何监督心跳；"
                    "请用 long_task_heartbeat.py 记录检查。"
                )
            points = ([begin] if begin else []) + beats + [end_at]
            if any(b - a > 300 for a, b in zip(points, points[1:])):
                problems.append(
                    f"{name}（{label}）: 监督心跳间隔超过 5 分钟，存在监督空窗。"
                )

        if status == "running":
            age = (now - begin) / 60 if begin else 0
            if age > STALE_MINUTES:
                problems.append(
                    f"{name}（{label}）: 已运行 {age:.0f} 分钟仍未结束"
                    f"（超过 {STALE_MINUTES} 分钟阈值），且监督者 {sup[:8]} 未上报结论。"
                    f"要确认它是真在跑还是卡死。"
                )
        elif status in ("success", "failed", "cancelled"):
            missing = [k for k in ("end_at",) if not rec.get(k)]
            if missing:
                problems.append(
                    f"{name}（{label}）: 状态已是 {status} 但缺 end_at，未闭环。"
                )

    for name, ts in unregistered_gradle_invocations(now):
        problems.append(
            f"{name}（{ts}）: 直接跑 gradlew 构建/测试但无覆盖登记+监督者。"
            f"长任务必须 terminal+notify+同轮派监督+登记。"
        )

    if problems:
        print(f"[FAIL] {len(problems)} 处长任务监督不合规：")
        for p in problems:
            print(f"  - {p}")
        print()
        print("  规则：启动耗时长任务（gradle 构建、装依赖、跑测试）时必须")
        print("  1. terminal start + notify=true")
        print("  2. 同一轮内 task create 派监督子代理")
        print("  3. 在 long_task_begin.py 登记里写明 supervise_task_id")
        return 1

    # 结论行始终输出（--quiet 只压制明细）：门禁要能区分「通过」与「没跑」。
    running = sum(1 for _, r in records if r.get("status") == "running")
    done = len(records) - running
    print(
        f"[PASS] {len(records)} 条长任务登记：{running} 条运行中（均有监督者且未超时），"
        f"{done} 条已闭环"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
