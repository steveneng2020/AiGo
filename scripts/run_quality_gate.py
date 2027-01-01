#!/usr/bin/env python3
"""统一门禁入口：静态检查、发版前置检查、可选编译与单测。

设计取向是 **fail-closed**：任何一项检查没跑起来（脚本缺失、依赖缺失、解析失败）
都按失败处理，不允许「跳过即通过」。唯一允许的例外是**显式不适用**——
脚本自己打印 `[PASS] ... 不适用` 并在注释里说明为什么，那种情况视为通过。

用法：
    python3 scripts/run_quality_gate.py                 # 静态检查（默认）
    python3 scripts/run_quality_gate.py --compile       # 追加冒烟编译
    python3 scripts/run_quality_gate.py --tests         # 追加单元测试
    python3 scripts/run_quality_gate.py --artifact      # 要求已归档与本 tree 匹配的 APK
    python3 scripts/run_quality_gate.py --tree <sha>    # 校验指定快照而非工作区

退出码：0 全通过；1 有失败项。

## 与 AiMax 同名脚本的差异

本项目的门禁集合是按 AiCode 的实际结构裁剪过的，不是照抄：

- **保留**（与品牌无关、前提都成立）：secrets / changelog 日期 / changelog 格式 /
  changelog 声明与来源 / 重复机制 / 迁移 / workflow YAML / 文档交叉引用 / README 双语一致。
- **重写**：`check_changelog_ready` 的版本标题正则原来不认 `-rc1` 这类预发布后缀，已扩宽。
- **适配**：`check_release_metadata` 与 `check_pushed_apk` 的 APK 名与包名改成本项目的
  `AiGo-*` 与 `com.aigo`。
- **去掉了 AiMax 特有的三项**，原因是前提在本项目不存在，硬搬会变成永久红灯：
  - `check_ui_tokens`：整套规则围绕 `PanelTokens` / `PanelIcons`，那是 AiMax 用量面板的
    产物，本项目没有这两个文件。
  - `check_lessons_learned`：逐条断言 AiMax 自己的历史事故（如「文档里不许写 AiMax 没有 X」）。
  - `check_doc_mirror`：比对宿主 `~/workspace/docs` 下的异地备份副本，本仓库没有这套副本目录。
- **新增**：`check_plugin_contracts.py`，对账插件宿主的进程侧方法表、页面桥与清单——
  这是 AiCode 独有的强耦合面（比 AiMax 多出的 `PluginHostApiDispatcher` 体系），
  漏改会在运行期抛 `METHOD_UNKNOWN`，比 UI 令牌更值得门禁。
"""
from __future__ import annotations

import argparse
import re
import os
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEPS = ROOT / ".venv-gate" / "lib"

REQUIRED = [
    "scripts/check_secrets.py",
    "scripts/check_changelog_date.py",
    "scripts/check_changelog_ready.py",
    "scripts/check_changelog_claims.py",
    "scripts/check_changelog_growth.py",
    "scripts/test_check_changelog_growth.py",
    "scripts/check_changelog_coverage.py",
    "scripts/check_changelog_ledger.py",
    "scripts/changelog_record.py",
    "scripts/changelog_ledger.jsonl",
    "scripts/changelog_coverage_baseline.json",
    "scripts/changelog_coverage_waivers.json",
    "scripts/test_check_changelog_coverage.py",
    "scripts/test_changelog_ledger.py",
    "scripts/check_changelog_release_vcs.py",
    "scripts/check_release_metadata.py",
    "scripts/check_duplicate_mechanism.py",
    "scripts/check_migrations.py",
    "scripts/check_doc_xref.py",
    "scripts/check_readme_parity.py",
    "scripts/check_workflows.py",
    "scripts/check_selfdev_placement.py",
    "scripts/check_development_rules.py",
    "scripts/check_plugin_contracts.py",
    "scripts/check_upstream_links.py",
    "scripts/check_stale_build_artifacts.py",
    "scripts/check_merge_residue.py",
    "scripts/check_manifest_staleness.py",
    "scripts/check_migration_doc_fresh.py",
    "scripts/verify_manifest.py",
    "scripts/check_upstream_ancestry.py",
    "scripts/check_upstream_merge_plan.py",
    "scripts/test_check_upstream_merge_plan.py",
    "scripts/test_check_default_arg_wiring.py",
    "scripts/test_check_changelog_release_vcs.py",
    "scripts/check_upstream_reuse.py",
    "scripts/check_upstream_feature_gaps.py",
    "scripts/check_long_task_supervision.py",
    "scripts/check_doc_apk_refs.py",
    "scripts/check_dev_apk_changelog.py",
    "scripts/check_archive_inventory.py",
    "scripts/archive_inventory_exemptions.json",
    "scripts/check_update_check_regression.py",
    "scripts/test_check_release_metadata.py",
    "scripts/long_task_heartbeat.py",
    "scripts/check_self_developed_wiring.py",
    "scripts/check_default_arg_wiring.py",
    "scripts/check_lost_string_refs.py",
    "scripts/check_skills_registry.py",
    "scripts/check_feature_docs.py",
    "scripts/check_docs_facts.py",
    "scripts/parse-changelog.py",
    "scripts/snapshot_tree.py",
]


def _env() -> dict[str, str]:
    """让 checker 能找到装到 .venv-gate/lib 的第三方依赖（目前只有 PyYAML）。"""
    env = dict(os.environ)
    if DEPS.is_dir():
        existing = env.get("PYTHONPATH", "")
        env["PYTHONPATH"] = f"{DEPS}{os.pathsep}{existing}" if existing else str(DEPS)
    return env


def _run(command: list[str]) -> tuple[bool, str]:
    proc = subprocess.run(command, cwd=ROOT, text=True, capture_output=True, env=_env())
    output = (proc.stdout + proc.stderr).strip()
    return proc.returncode == 0, output


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tree", help="要校验的 git 快照；缺省时先对工作区做快照")
    parser.add_argument("--compile", action="store_true", help="追加冒烟编译")
    parser.add_argument("--tests", action="store_true", help="追加单元测试")
    parser.add_argument("--artifact", action="store_true", help="要求归档中有匹配本 tree 的 APK")
    parser.add_argument(
        "--defer-build-freshness", action="store_true",
        help="跳过构建产物新鲜度检查，由 release_pipeline 在打包后单独复核",
    )
    parser.add_argument("--archive", help="APK 归档目录，默认 ~/workspace/安装包（宿主映射为 /storage/emulated/0/Download/AiGo/AiGo开发/安装包）")
    parser.add_argument(
        "--list", action="store_true",
        help="列出全部门禁检查项（Markdown 表格）后退出。文档应引用本开关而非手写清单，"
             "避免「文档手写清单与代码脱节」这种双写问题（审计 D 的 P2-4）。",
    )
    args = parser.parse_args()

    missing = [p for p in REQUIRED if not (ROOT / p).is_file()]
    if missing:
        print("[FAIL] 必需的门禁脚本缺失，拒绝以「没检查」冒充「通过」：")
        for path in missing:
            print(f"  - {path}")
        return 1

    if not DEPS.is_dir():
        print("[FAIL] 门禁依赖未安装。先跑：sh scripts/install-gate-deps.sh")
        return 1

    tree = args.tree
    if tree is None:
        ok, out = _run([sys.executable, "scripts/snapshot_tree.py"])
        if not ok:
            print("[FAIL] 无法对工作区做快照：")
            print(out)
            return 1
        tree = out.splitlines()[-1].strip()
    else:
        ok, out = _run([sys.executable, "scripts/snapshot_tree.py"])
        if not ok:
            print("[FAIL] 无法对工作区做快照：")
            print(out)
            return 1
        snapshot = out.splitlines()[-1].strip()
        normalized = subprocess.run(
            ["git", "rev-parse", f"{tree}^{{tree}}"], cwd=ROOT, text=True, capture_output=True
        )
        resolved = normalized.stdout.strip() if normalized.returncode == 0 else tree
        if resolved != snapshot:
            print("[FAIL] --tree 指定的快照与当前工作树不一致；部分检查只读工作树/HEAD，拒绝假通过。")
            print(f"  指定 tree: {resolved}")
            print(f"  工作树快照: {snapshot}")
            return 1
        tree = snapshot

    checks: list[tuple[str, list[str]]] = [
        ("tracked secret scan", [sys.executable, "scripts/check_secrets.py", "--tree", tree]),
        ("release dates", [sys.executable, "scripts/check_changelog_date.py", "--tree", tree]),
        ("changelog format", [sys.executable, "scripts/check_changelog_ready.py", "--tree", tree]),
        ("changelog claims and provenance", [sys.executable, "scripts/check_changelog_claims.py", "--tree", tree]),
        ("changelog append-only growth", [sys.executable, "scripts/check_changelog_growth.py", "--tree", tree]),
        ("changelog coverage and commit declarations", [sys.executable, "scripts/check_changelog_coverage.py", "--tree", tree]),
        ("changelog ledger and feature reconciliation", [sys.executable, "scripts/check_changelog_ledger.py", "--tree", tree]),
        ("changelog release version codes", [sys.executable, "scripts/check_changelog_release_vcs.py", "--tree", tree]),
        # 传入归档目录，让 validate_archive 分支真正执行（2026-12-08 审计 D 的 P1-4）。
        # 不传时脚本会自己打印「未校验归档目录」，那一条永远 PASS，等于没查。
        # 目录不存在时脚本会报错（require=True），因为「空集上的 PASS」比不查更危险。
        (
            "release metadata",
            [
                sys.executable, "scripts/check_release_metadata.py",
                "--tree", tree,
                str(ROOT.parent / "安装包"),
            ],
        ),
        ("duplicate mechanisms", [sys.executable, "scripts/check_duplicate_mechanism.py", "--tree", tree]),
        ("database migrations", [sys.executable, "scripts/check_migrations.py"]),
        ("plugin contracts", [sys.executable, "scripts/check_plugin_contracts.py"]),
        ("build artifacts freshness", [sys.executable, "scripts/check_stale_build_artifacts.py"]),
        ("merge conflict residue", [sys.executable, "scripts/check_merge_residue.py"]),
        ("migration manifest staleness", [sys.executable, "scripts/check_manifest_staleness.py"]),
        ("migration manifest verify", [sys.executable, "scripts/verify_manifest.py"]),
        ("migration doc freshness", [sys.executable, "scripts/check_migration_doc_fresh.py"]),
        ("upstream fork ancestry", [sys.executable, "scripts/check_upstream_ancestry.py"]),
        ("upstream commit decisions", [sys.executable, "scripts/check_upstream_merge_plan.py"]),
        ("upstream merge plan tests", [sys.executable, "scripts/test_check_upstream_merge_plan.py"]),
        ("upstream reuse minimal-diff", [sys.executable, "scripts/check_upstream_reuse.py", "--limit", "20"]),
        # 已合入/已迁移的上游提交是否还有改动文件或新增字符串没落到当前树。
        ("upstream feature gaps", [sys.executable, "scripts/check_upstream_feature_gaps.py", "--tree", tree]),
        ("long task supervision", [sys.executable, "scripts/check_long_task_supervision.py", "--quiet"]),
        ("doc apk references", [sys.executable, "scripts/check_doc_apk_refs.py", "--quiet"]),
        (
            "dev apk changelog",
            [
                sys.executable, "scripts/check_dev_apk_changelog.py",
                str(ROOT.parent / "安装包"),
                "--tree", tree,
            ],
        ),
        (
            "archive inventory",
            [
                sys.executable, "scripts/check_archive_inventory.py",
                str(ROOT.parent / "安装包"),
                "--tree", tree,
            ],
        ),
        ("update check regression", [sys.executable, "scripts/check_update_check_regression.py"]),
        ("release metadata tests", [sys.executable, "scripts/test_check_release_metadata.py"]),
        ("self-developed wiring", [sys.executable, "scripts/check_self_developed_wiring.py", "--quiet"]),
        ("default-arg wiring contract", [sys.executable, "scripts/check_default_arg_wiring.py", "--quiet"]),
        ("default-arg wiring parser tests", [sys.executable, "scripts/test_check_default_arg_wiring.py"]),
        ("changelog release version-code tests", [sys.executable, "scripts/test_check_changelog_release_vcs.py"]),
        ("changelog growth tests", [sys.executable, "scripts/test_check_changelog_growth.py"]),
        ("changelog coverage tests", [sys.executable, "scripts/test_check_changelog_coverage.py"]),
        ("changelog ledger tests", [sys.executable, "scripts/test_changelog_ledger.py"]),
        # 字符串还在、引用没了 = 功能被回退（2026-12-12 插话三层排布被合并覆盖就是这样丢的）。
        ("lost string references", [sys.executable, "scripts/check_lost_string_refs.py"]),
        ("skills market registry", [sys.executable, "scripts/check_skills_registry.py"]),
        # 新增工具/运行模式必须登记并同步 README 与 docs-site，防文档与功能漂移。
        ("feature docs coverage", [sys.executable, "scripts/check_feature_docs.py"]),
        # 使用手册与实际设置菜单/侧栏/站内链接/数字事实对账，防文档漂移。
        ("docs facts", [sys.executable, "scripts/check_docs_facts.py"]),
        ("upstream links", [sys.executable, "scripts/check_upstream_links.py", "--tree", tree]),
        ("document cross references", [sys.executable, "scripts/check_doc_xref.py"]),
        ("README parity", [sys.executable, "scripts/check_readme_parity.py"]),
        ("workflow YAML", [sys.executable, "scripts/check_workflows.py"]),
        ("selfdev placement", [sys.executable, "scripts/check_selfdev_placement.py"]),
        ("development rules", [sys.executable, "scripts/check_development_rules.py"]),
        # 刻意不收 parse-changelog.py：它是数据输出工具（打 JSON 给别处消费），
        # 不产生判定结论，当门禁项本身就不对（2026-12-08 审计 D 的 P1-2）。
        # CHANGELOG 格式坏了会先被 check_changelog_ready / claims 拦住。
    ]

    if args.list:
        # 单一来源：文档引用本开关，不手写清单（审计 D 的 P2-4）。
        print(f"| # | 检查项 |")
        print(f"|:--|:--|")
        for i, (label, _) in enumerate(checks, 1):
            print(f"| {i} | {label} |")
        print()
        print(f"共 {len(checks)} 项。")
        return 0

    # 打印实际检查项数，避免文档里写「17 项」而代码里已是 18 项这种脱节。
    # 2026-12-07 审计发现：多处文档写 17 项，实际 18 项。
    print(f"\n[info] 本次共执行 {len(checks)} 项检查", flush=True)

    if args.artifact:
        checks.append((
            "candidate APK identity",
            [
                sys.executable,
                "scripts/check_pushed_apk.py",
                "--tree", tree,
                "--archive", args.archive or str(Path.home() / "workspace" / "安装包"),
            ],
        ))
    if args.defer_build_freshness:
        checks = [(label, command) for label, command in checks if label != "build artifacts freshness"]
        print("[info] build artifacts freshness 延后到流水线构建完成后复核", flush=True)

    failures = []
    # 32 项多为只读检查，串行约 2 分钟；并行跑完再按原顺序输出结果。
    workers = min(4, os.cpu_count() or 1, len(checks))
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futures = [pool.submit(_run, command) for _, command in checks]
        for (label, _), future in zip(checks, futures):
            print(f"\n== {label} ==", flush=True)
            ok, output = future.result()
            if output:
                print(output)
            if not ok:
                failures.append(label)
                continue
            # fail-closed：通过时也必须留下明确结论（2026-12-08 审计 D 的 P1-2）。
            # 没有这条时，checker 在 --quiet 下什么都不打印，读者无法区分
            # 「真的检查过且通过」与「脚本崩了但退出码侥幸是 0」。
            last = output.splitlines()[-1].strip() if output.strip() else ""
            if not re.match(r'^\[(PASS|SKIP[:：])', last):
                print(f"[FAIL] {label} 未输出明确结论（最后一行：{last or '空'}）")
                print("       按 fail-closed 处理：无法确认它检查过。")
                failures.append(f"{label}（无明确结论）")

    if args.compile:
        print("\n== smoke compile ==", flush=True)
        ok, output = _run(["sh", "gradlew", ":app:compileUniversalDebugKotlin"])
        if not ok:
            print(output[-4000:])
            failures.append("smoke compile")

    if args.tests:
        print("\n== unit tests ==", flush=True)
        ok, output = _run(["sh", "gradlew", ":app:testUniversalDebugUnitTest"])
        if not ok:
            print(output[-4000:])
            failures.append("unit tests")

    print()
    if failures:
        print("[FAIL] 以下检查未通过：")
        for label in failures:
            print(f"  - {label}")
        return 1
    print(f"[PASS] 全部门禁通过（tree={tree}）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
