#!/usr/bin/env python3
"""Parse and structurally validate every GitHub Actions workflow; missing PyYAML fails closed."""
from __future__ import annotations
import glob
import sys
from pathlib import Path

try:
    import yaml
except Exception as exc:
    print(f"[FAIL] PyYAML required for workflow validation: {exc}")
    raise SystemExit(1)

problems=[]
files=sorted(glob.glob(".github/workflows/*.yml"))
if not files:
    problems.append("no workflow YAML files found")
for path in files:
    try:
        with open(path,encoding="utf-8") as stream:
            doc=yaml.safe_load(stream)
    except Exception as exc:
        problems.append(f"{path}: invalid YAML: {exc}")
        continue
    if not isinstance(doc,dict) or not isinstance(doc.get("jobs"),dict):
        problems.append(f"{path}: missing jobs mapping")
        continue
    for job_name,job in doc["jobs"].items():
        ids=[step.get("id") for step in (job or {}).get("steps",[]) if isinstance(step,dict) and step.get("id")]
        duplicates=sorted({item for item in ids if ids.count(item)>1})
        if duplicates:
            problems.append(f"{path}:{job_name}: duplicate step IDs {duplicates}")

    # 产出可安装 APK 的 workflow 必须调用统一门禁（2026-12-08 审计 D 的 P1-5/P1-9）。
    # 原先 beta.yml 用正式签名出包却零检查，发出去的包从未被任何门禁看过。
    # 若确实需要跳过（如纯 CI 基础镜像构建），在文件里写 `# gate:skip <理由>` 显式豁免。
    try:
        raw = open(path, encoding="utf-8").read()
    except OSError:
        raw = ""
    produces_apk = ("assemble" in raw and "apk" in raw.lower()) or "bundleRelease" in raw
    if produces_apk and "run_quality_gate.py" not in raw and "gate:skip" not in raw:
        problems.append(
            f"{path}: 产出 APK 但未调用 run_quality_gate.py"
            "（加一步调用，或在文件里写 `# gate:skip <理由>` 显式豁免）"
        )

if problems:
    print("[FAIL] workflow validation:")
    for item in problems: print("  -",item)
    raise SystemExit(1)
print(f"[PASS] {len(files)} workflow files parse; job step IDs are unique")
