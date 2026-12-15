#!/usr/bin/env python3
"""校验自研技能市场注册表：schema、许可证白名单、固定 commit、SHA-256 与压缩包可安装性。

默认只做离线结构校验（门禁使用）；`--fetch` 会下载每个归档核对 SHA-256 并确认含 SKILL.md（每周工作流使用）。
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import re
import sys
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REGISTRY = ROOT / "skills-registry.json"
ASSET = ROOT / "app/src/main/assets/skills-market/registry.json"
ALLOWED_LICENSES = {"MIT", "Apache-2.0", "BSD-2-Clause", "BSD-3-Clause", "ISC", "CC0-1.0"}
SHA1_RE = re.compile(r"^[0-9a-f]{40}$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
MAX_ARCHIVE_BYTES = 32 * 1024 * 1024


def fail(msg: str) -> None:
    print(f"[FAIL] {msg}")


def fetch(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "aigo-skill-registry-check"})
    with urllib.request.urlopen(req, timeout=120) as resp:
        data = resp.read(MAX_ARCHIVE_BYTES + 1)
        if len(data) > MAX_ARCHIVE_BYTES:
            raise ValueError("archive exceeds 32 MiB")
        return data


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--fetch", action="store_true", help="下载归档并核对 SHA-256/SKILL.md")
    args = ap.parse_args()

    problems: list[str] = []
    if not REGISTRY.is_file():
        print("[FAIL] 缺少 skills-registry.json")
        return 1
    if not ASSET.is_file():
        print("[FAIL] 缺少 app/src/main/assets/skills-market/registry.json")
        return 1
    if REGISTRY.read_bytes() != ASSET.read_bytes():
        problems.append("skills-registry.json 与内置 asset 不一致，请重新复制")
    try:
        doc = json.loads(REGISTRY.read_text(encoding="utf-8"))
    except Exception as exc:
        print(f"[FAIL] 注册表不是合法 JSON: {exc}")
        return 1

    entries = doc.get("skills")
    if not isinstance(entries, list) or not entries:
        problems.append("skills 必须是非空数组")
        entries = []

    seen: set[str] = set()
    for i, entry in enumerate(entries):
        prefix = f"skills[{i}]"
        if not isinstance(entry, dict):
            problems.append(f"{prefix} 不是对象")
            continue
        for field in ("id", "name", "description", "author", "license", "sourceRepo", "commit", "downloadUrl", "sha256"):
            if not isinstance(entry.get(field), str) or not entry[field].strip():
                problems.append(f"{prefix}.{field} 不能为空")
        eid = str(entry.get("id", ""))
        if eid in seen:
            problems.append(f"{prefix}.id 重复: {eid}")
        seen.add(eid)
        lic = entry.get("license", "")
        if lic not in ALLOWED_LICENSES:
            problems.append(f"{prefix} 许可证不在白名单: {lic!r}")
        commit = str(entry.get("commit", ""))
        if not SHA1_RE.match(commit):
            problems.append(f"{prefix}.commit 必须是 40 位小写 hex")
        url = str(entry.get("downloadUrl", ""))
        if not url.startswith("https://github.com/"):
            problems.append(f"{prefix}.downloadUrl 必须指向 HTTPS GitHub 归档")
        elif not url.endswith(f"/archive/{commit}.zip"):
            problems.append(f"{prefix}.downloadUrl 必须固定到 commit 对应的 archive/{commit}.zip")
        sha = str(entry.get("sha256", ""))
        if not SHA256_RE.match(sha):
            problems.append(f"{prefix}.sha256 必须是 64 位小写 hex")
        skills = entry.get("skills")
        if not isinstance(skills, list) or not skills:
            problems.append(f"{prefix}.skills 必须是非空数组")
        size = entry.get("sizeBytes", 0)
        if not isinstance(size, int) or size <= 0 or size > MAX_ARCHIVE_BYTES:
            problems.append(f"{prefix}.sizeBytes 超出 1..32MiB")
        stars = entry.get("stars", 0)
        if not isinstance(stars, int) or stars < 0:
            problems.append(f"{prefix}.stars 必须是非负整数")
        if "icon" in entry and not isinstance(entry.get("icon"), str):
            problems.append(f"{prefix}.icon 必须是字符串")
        if "updatedAt" in entry and not isinstance(entry.get("updatedAt"), str):
            problems.append(f"{prefix}.updatedAt 必须是字符串")
        if args.fetch and not problems:
            try:
                data = fetch(url)
                actual = hashlib.sha256(data).hexdigest()
                if actual != sha:
                    problems.append(f"{prefix} SHA-256 不匹配: 期望 {sha[:12]}… 实际 {actual[:12]}…")
                with zipfile.ZipFile(io.BytesIO(data)) as z:
                    names = [n for n in z.namelist() if n.endswith("SKILL.md") or n.endswith("CLAUDE.md")]
                    if not names:
                        problems.append(f"{prefix} 归档内没有 SKILL.md")
            except Exception as exc:
                problems.append(f"{prefix} 归档检查失败: {exc}")

    if problems:
        print("[FAIL] 技能市场注册表校验失败：")
        for p in problems:
            print(f"  - {p}")
        return 1
    mode = "结构 + 归档 SHA-256" if args.fetch else "结构"
    print(f"[PASS] 技能市场注册表校验通过（{len(entries)} 项，{mode}）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
