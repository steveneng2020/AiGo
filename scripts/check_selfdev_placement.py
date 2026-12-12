#!/usr/bin/env python3
"""检查自研代码是否「独立成块」，防止混进上游高频活跃文件。

默认检查保持原有门禁：对上游近 90 天活跃、且本地相对 upstream/main
改动超过阈值的文件，只允许基线豁免或在本次提交信息中写
``SelfDev-Placement:``。本地新增文件仍不判，因为新增文件已经是独立成块。

``--audit`` 是只读审计视图，不改变默认门禁。它按固定的上游引用和时间
起点列出整个工作树相对该引用的 tracked diff，而不是只看 HEAD 最近一次
提交；即使上游低频或本地改动很小的文件也会出现在视图中。为得到可复现
结果，可以把 ``--upstream-ref`` 固定为提交哈希，并显式传 ``--since``。
未显式传 ``--since`` 时，审计模式以固定上游引用的提交日期向前推 90 天，
不会读取当前日期。

文件基线只用于豁免，不用于隐藏审计结果。基线中的每项必须有 ``plan`` 和
``classification``；``audit_only`` 中的记录是经过审查的基线外差异，但
绝不构成豁免。
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from dataclasses import dataclass
from datetime import date, timedelta
from pathlib import Path
from typing import Any, Iterable

ROOT = Path(__file__).resolve().parent.parent
BASELINE = ROOT / "scripts" / "selfdev_placement_baseline.json"

DEFAULT_UPSTREAM_REF = "upstream/main"
ACTIVE_WINDOW_DAYS = 90
ACTIVE_THRESHOLD = 10  # 上游 90 天内改动次数
CHANGED_LINES_THRESHOLD = 30  # 本地相对上游的改动行数

CLASSIFICATIONS = {
    "reasonable_wiring": "合理接线",
    "needs_split": "需拆分",
    "upstream_difference": "上游差异",
}


@dataclass(frozen=True)
class DiffStat:
    """一个 tracked diff 路径的 numstat。

    Git 对二进制文件用 ``-`` 表示增删行，所以 added/deleted 保留 None；
    changed_lines 只用于门禁的文本行阈值，二进制文件会得到 0，但仍会在
    全量审计视图中显示。
    """

    path: str
    added: int | None
    deleted: int | None

    @property
    def changed_lines(self) -> int:
        return (self.added or 0) + (self.deleted or 0)


def git(*args: str) -> str:
    """运行 git 并返回 stdout；失败时不要把空结果误当成审计通过。"""

    result = subprocess.run(
        ["git", *args],
        capture_output=True,
        text=True,
        cwd=ROOT,
    )
    if result.returncode != 0:
        detail = (result.stderr or result.stdout).strip()
        raise RuntimeError(f"git {' '.join(args)} 失败：{detail}")
    return result.stdout


def files_in_upstream(path: str, upstream_ref: str = DEFAULT_UPSTREAM_REF) -> bool:
    """文件在上游是否存在（不存在 = 本地新增，是独立成块，不判）。"""

    result = subprocess.run(
        ["git", "cat-file", "-e", f"{upstream_ref}:{path}"],
        capture_output=True,
        text=True,
        cwd=ROOT,
    )
    return result.returncode == 0


def _parse_numstat_value(value: str) -> int | None:
    return None if value == "-" else int(value)


def diff_stats(upstream_ref: str = DEFAULT_UPSTREAM_REF) -> list[DiffStat]:
    """返回引用与工作树之间的全部 tracked diff，按路径稳定排序。"""

    out = git("diff", "--no-renames", "--numstat", "-z", upstream_ref)
    stats: dict[str, DiffStat] = {}
    for record in out.split("\0"):
        if not record:
            continue
        parts = record.split("\t", 2)
        if len(parts) != 3:
            continue
        added_text, deleted_text, path = parts
        try:
            stat = DiffStat(
                path=path,
                added=_parse_numstat_value(added_text),
                deleted=_parse_numstat_value(deleted_text),
            )
        except ValueError:
            # 非标准 numstat 行不应让整次审计静默丢失其它路径。
            continue
        previous = stats.get(path)
        if previous is None:
            stats[path] = stat
        else:
            # --no-renames 下通常不会重复；遇到子模块或特殊 diff 时仍合并，
            # 以免同一文件在视图中出现两行。
            added = None if previous.added is None or stat.added is None else previous.added + stat.added
            deleted = None if previous.deleted is None or stat.deleted is None else previous.deleted + stat.deleted
            stats[path] = DiffStat(path=path, added=added, deleted=deleted)
    return [stats[path] for path in sorted(stats)]


def upstream_active_counts(since: str, upstream_ref: str = DEFAULT_UPSTREAM_REF) -> dict[str, int]:
    """上游从 since 起每个文件被提交改动的次数。"""

    counts: dict[str, int] = {}
    out = git(
        "log",
        "--name-only",
        "--pretty=format:",
        f"--since={since}",
        upstream_ref,
    )
    for line in out.splitlines():
        path = line.strip()
        if path:
            counts[path] = counts.get(path, 0) + 1
    return counts


def local_changed_lines(upstream_ref: str = DEFAULT_UPSTREAM_REF) -> dict[str, int]:
    """本地相对上游每个文本文件的改动行数（保留旧门禁语义）。"""

    return {
        stat.path: stat.changed_lines
        for stat in diff_stats(upstream_ref)
        if stat.changed_lines
    }


def upstream_paths(upstream_ref: str = DEFAULT_UPSTREAM_REF) -> set[str]:
    """读取引用中的全部路径，供全量视图一次性判断本地新增文件。"""

    out = git("ls-tree", "-r", "-z", "--name-only", upstream_ref)
    return {path for path in out.split("\0") if path}


def load_baseline_document() -> dict[str, Any]:
    if not BASELINE.is_file():
        return {}
    data = json.loads(BASELINE.read_text(encoding="utf-8"))
    return data if isinstance(data, dict) else {"files": data}


def load_baseline() -> dict[str, dict[str, Any]]:
    """读取 37 项（或当前文件中的）真正豁免；audit_only 不在此返回。"""

    data = load_baseline_document()
    entries = data.get("files", [])
    if not isinstance(entries, list):
        return {}
    return {
        entry["path"]: entry
        for entry in entries
        if isinstance(entry, dict) and isinstance(entry.get("path"), str)
    }


def load_audit_only() -> dict[str, dict[str, Any]]:
    """读取仅供审计标注的基线外差异，不把它们变成豁免。"""

    data = load_baseline_document()
    entries = data.get("audit_only", [])
    if not isinstance(entries, list):
        return {}
    return {
        entry["path"]: entry
        for entry in entries
        if isinstance(entry, dict) and isinstance(entry.get("path"), str)
    }


def _validate_iso_date(value: str) -> str:
    try:
        date.fromisoformat(value)
    except ValueError as exc:
        raise ValueError(f"日期必须是 YYYY-MM-DD：{value}") from exc
    return value


def reference_date(upstream_ref: str) -> date:
    value = git("show", "-s", "--format=%cs", upstream_ref).strip()
    try:
        return date.fromisoformat(value)
    except ValueError as exc:
        raise ValueError(f"无法读取 {upstream_ref} 的提交日期：{value!r}") from exc


def resolve_audit_since(upstream_ref: str, requested: str | None) -> str:
    """审计模式的稳定起点；不使用运行当天日期。"""

    if requested:
        return _validate_iso_date(requested)
    return (reference_date(upstream_ref) - timedelta(days=ACTIVE_WINDOW_DAYS)).isoformat()


def _classification(entry: dict[str, Any] | None) -> str | None:
    if not entry:
        return None
    value = entry.get("classification")
    return value if isinstance(value, str) and value in CLASSIFICATIONS else None


def _gate_label(
    *,
    entry: dict[str, Any] | None,
    stat: DiffStat | None,
    active_count: int,
    upstream_present: bool,
) -> str:
    if entry is not None:
        return "baseline"
    if stat is None:
        return "baseline_only"
    if not upstream_present:
        return "local_new"
    if active_count >= ACTIVE_THRESHOLD and stat.changed_lines > CHANGED_LINES_THRESHOLD:
        return "baseline_external"
    if active_count < ACTIVE_THRESHOLD:
        return "low_frequency"
    return "small_diff"


def build_audit_rows(
    *,
    since: str,
    upstream_ref: str = DEFAULT_UPSTREAM_REF,
    baseline: dict[str, dict[str, Any]] | None = None,
    audit_only: dict[str, dict[str, Any]] | None = None,
    stats: Iterable[DiffStat] | None = None,
    active: dict[str, int] | None = None,
    present: set[str] | None = None,
) -> list[dict[str, Any]]:
    """构造可重复的全量审计行。

    ``stats``/``active``/``present`` 可注入测试夹具，真实调用默认从 git 读取。
    基线之外的高频大差异仍标为 ``baseline_external``，绝不会因为出现在
    audit_only 中而变成 ``baseline``。
    """

    baseline = baseline or {}
    audit_only = audit_only or {}
    stat_list = list(stats) if stats is not None else diff_stats(upstream_ref)
    active = active if active is not None else upstream_active_counts(since, upstream_ref)
    present = present if present is not None else upstream_paths(upstream_ref)

    by_path = {stat.path: stat for stat in stat_list}
    paths = set(by_path) | set(baseline)
    rows: list[dict[str, Any]] = []
    for path in sorted(paths):
        stat = by_path.get(path)
        entry = baseline.get(path)
        reviewed = audit_only.get(path)
        active_count = active.get(path, 0)
        upstream_present = path in present
        gate = _gate_label(
            entry=entry,
            stat=stat,
            active_count=active_count,
            upstream_present=upstream_present,
        )
        row: dict[str, Any] = {
            "path": path,
            "in_diff": stat is not None,
            "added": stat.added if stat is not None else None,
            "deleted": stat.deleted if stat is not None else None,
            "changed_lines": stat.changed_lines if stat is not None else 0,
            "upstream_active_commits": active_count,
            "upstream_present": upstream_present,
            "frequency": "high" if active_count >= ACTIVE_THRESHOLD else "low",
            "over_changed_lines_threshold": bool(
                stat is not None and stat.changed_lines > CHANGED_LINES_THRESHOLD
            ),
            "baseline": entry is not None,
            "gate": gate,
            "classification": _classification(entry) or _classification(reviewed),
        }
        rows.append(row)
    return rows


def _audit_summary(rows: list[dict[str, Any]]) -> dict[str, int]:
    return {
        "total_paths": len(rows),
        "in_diff": sum(1 for row in rows if row["in_diff"]),
        "baseline": sum(1 for row in rows if row["gate"] == "baseline"),
        "baseline_only": sum(1 for row in rows if row["gate"] == "baseline_only"),
        "baseline_external": sum(1 for row in rows if row["gate"] == "baseline_external"),
        "low_frequency": sum(1 for row in rows if row["gate"] == "low_frequency"),
        "small_diff": sum(1 for row in rows if row["gate"] == "small_diff"),
        "local_new": sum(1 for row in rows if row["gate"] == "local_new"),
    }


def render_audit_text(
    rows: list[dict[str, Any]],
    *,
    upstream_ref: str,
    since: str,
) -> str:
    """渲染稳定的纯文本/Markdown 审计表。"""

    summary = _audit_summary(rows)
    lines = [
        "自研成块全量差异审计",
        f"上游引用: {upstream_ref}",
        f"上游活跃窗口起点: {since}（固定引用日期向前 {ACTIVE_WINDOW_DAYS} 天）",
        "范围: 工作树相对上游引用的全部 tracked diff；不是只看 HEAD 最近提交",
        (
            "汇总: "
            f"全部 {summary['total_paths']}，差异 {summary['in_diff']}，"
            f"基线 {summary['baseline']}，基线外高频大差异 {summary['baseline_external']}，"
            f"低频 {summary['low_frequency']}，小差异 {summary['small_diff']}，"
            f"本地新增 {summary['local_new']}"
        ),
        "",
        "| 上游90天 | 改动行 | 基线 | 频率/判定 | 分类 | 文件 |",
        "|---:|---:|:---:|:---|:---|:---|",
    ]
    for row in rows:
        classification = CLASSIFICATIONS.get(row["classification"], row["classification"] or "未分类")
        if row["gate"] == "baseline_external":
            decision = "基线外（本次提交仍须标记）"
        elif row["gate"] == "baseline":
            decision = "豁免基线"
        elif row["gate"] == "baseline_only":
            decision = "基线但当前无差异"
        elif row["gate"] == "local_new":
            decision = "本地新增"
        elif row["gate"] == "low_frequency":
            decision = "低频"
        else:
            decision = "未达行数阈值"
        lines.append(
            f"| {row['upstream_active_commits']} | {row['changed_lines']} | "
            f"{'是' if row['baseline'] else '否'} | {decision} | {classification} | "
            f"{row['path']} |"
        )
    return "\n".join(lines) + "\n"


def render_audit_json(rows: list[dict[str, Any]], *, upstream_ref: str, since: str) -> str:
    payload = {
        "upstream_ref": upstream_ref,
        "since": since,
        "active_window_days": ACTIVE_WINDOW_DAYS,
        "active_threshold": ACTIVE_THRESHOLD,
        "changed_lines_threshold": CHANGED_LINES_THRESHOLD,
        "summary": _audit_summary(rows),
        "rows": rows,
    }
    return json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n"


def _baseline_problems(baseline: dict[str, dict[str, Any]]) -> list[str]:
    problems: list[str] = []
    for path, entry in sorted(baseline.items()):
        if not entry.get("plan"):
            problems.append(f"{path}：基线条目缺 plan 字段")
        classification = entry.get("classification")
        if classification not in CLASSIFICATIONS:
            problems.append(
                f"{path}：基线条目缺有效 classification（可选：{', '.join(CLASSIFICATIONS)}）"
            )
    if len(baseline) > 37:
        problems.append(f"基线豁免数量为 {len(baseline)}，不得超过现有 37 项")
    return problems


def _audit_only_problems(
    baseline: dict[str, dict[str, Any]], audit_only: dict[str, dict[str, Any]]
) -> list[str]:
    problems: list[str] = []
    for path, entry in sorted(audit_only.items()):
        if path in baseline:
            problems.append(f"{path}：不能同时出现在 files 豁免与 audit_only")
        if not entry.get("plan"):
            problems.append(f"{path}：audit_only 条目缺 plan 字段")
        if entry.get("classification") not in CLASSIFICATIONS:
            problems.append(f"{path}：audit_only 条目缺有效 classification")
    return problems


def _default_since() -> str:
    """默认门禁继续按运行当天计算 90 天窗口。"""

    return (date.today() - timedelta(days=ACTIVE_WINDOW_DAYS)).isoformat()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--commit", help="检查指定提交（默认 HEAD）的提交信息")
    parser.add_argument("--list", action="store_true", help="列出当前全部超标文件（含豁免）")
    parser.add_argument(
        "--audit",
        "--full-audit",
        dest="audit",
        action="store_true",
        help="输出整个 tracked diff 的可重复审计视图（含低频文件）",
    )
    parser.add_argument(
        "--format",
        dest="output_format",
        choices=("text", "json"),
        default="text",
        help="--audit 输出格式，默认 text",
    )
    parser.add_argument(
        "--since",
        help="--audit 的上游活跃窗口起点（YYYY-MM-DD）；不传则由固定上游引用日期推导",
    )
    parser.add_argument(
        "--upstream-ref",
        "--ref",
        dest="upstream_ref",
        default=DEFAULT_UPSTREAM_REF,
        help=f"比较的上游引用（默认 {DEFAULT_UPSTREAM_REF}；审计时可传提交哈希）",
    )
    args = parser.parse_args(argv)

    if args.audit and args.list:
        parser.error("--audit 与 --list 不能同时使用")

    baseline = load_baseline()
    audit_only = load_audit_only()

    if args.audit:
        try:
            since = resolve_audit_since(args.upstream_ref, args.since)
            rows = build_audit_rows(
                since=since,
                upstream_ref=args.upstream_ref,
                baseline=baseline,
                audit_only=audit_only,
            )
        except (RuntimeError, ValueError) as exc:
            print(f"[ERROR] 无法生成全量审计：{exc}", file=sys.stderr)
            return 2
        if args.output_format == "json":
            print(render_audit_json(rows, upstream_ref=args.upstream_ref, since=since), end="")
        else:
            print(render_audit_text(rows, upstream_ref=args.upstream_ref, since=since), end="")
        return 0

    since = _default_since()
    try:
        active = upstream_active_counts(since, args.upstream_ref)
        changed = local_changed_lines(args.upstream_ref)
    except RuntimeError as exc:
        print(f"[ERROR] 无法读取上游差异：{exc}", file=sys.stderr)
        return 2

    violations: list[str] = []  # 基线外、本提交新命中的
    baseline_problems = _baseline_problems(baseline)
    baseline_problems.extend(_audit_only_problems(baseline, audit_only))

    for path, n_changed in sorted(changed.items()):
        n_active = active.get(path, 0)
        if n_active < ACTIVE_THRESHOLD or n_changed <= CHANGED_LINES_THRESHOLD:
            continue
        if not files_in_upstream(path, args.upstream_ref):
            continue  # 本地新增文件 = 独立成块
        entry = baseline.get(path)
        if entry is not None:
            continue
        # 基线外：只有「本提交改了这个文件」才要求提交信息标记，
        # 否则历史遗留会在每次门禁都响（基线就是给历史遗留的）。
        commit = args.commit or "HEAD"
        try:
            touched = git("log", "-1", "--name-only", "--pretty=format:", commit)
            msg = git("log", "-1", "--pretty=%B", commit)
        except RuntimeError as exc:
            print(f"[ERROR] 无法读取提交信息：{exc}", file=sys.stderr)
            return 2
        if path in touched.splitlines() and "SelfDev-Placement:" not in msg:
            violations.append(
                f"{path}：上游 90 天改 {n_active} 次、本地改 {n_changed} 行，"
                "提交信息缺 SelfDev-Placement 标记"
            )

    if args.list:
        print(f"上游活跃阈值: {ACTIVE_THRESHOLD} 次/90天  改动阈值: {CHANGED_LINES_THRESHOLD} 行")
        print(f"{'上游次数':>6} {'本地行数':>6}  豁免  文件")
        for path, n_changed in sorted(changed.items(), key=lambda x: -active.get(x[0], 0)):
            n_active = active.get(path, 0)
            if n_active < ACTIVE_THRESHOLD or n_changed <= CHANGED_LINES_THRESHOLD:
                continue
            mark = "基线" if path in baseline else "新命中"
            print(f"{n_active:>6} {n_changed:>6}  {mark}  {path}")
        return 0

    problems = violations + baseline_problems
    if problems:
        print("[FAIL] 自研代码混入上游高频活跃文件：")
        for problem in problems:
            print(f"  - {problem}")
        print()
        print("消除方式（二选一）：")
        print("  1. 把自研代码迁到独立文件（推荐，参照 HandoffDialogs.kt）")
        print("  2. 提交信息加一行：SelfDev-Placement: <原因与迁出计划>")
        return 1

    print(
        f"[PASS] 自研成块检查通过（豁免基线 {len(baseline)} 项，均含迁出计划和分类；"
        "本提交无新增混入）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
