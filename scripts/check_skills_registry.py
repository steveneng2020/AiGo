#!/usr/bin/env python3
"""校验自研技能市场注册表：schema、许可证白名单、固定 commit、SHA-256 与压缩包可安装性。

默认只做离线结构校验（门禁使用）；`--fetch` 会下载每个归档核对 SHA-256 并确认含 SKILL.md（每周工作流使用）。
`--stats` 额外打印只读统计信息。
"""
from __future__ import annotations

import argparse
import datetime
import hashlib
import io
import json
import re
import sys
import urllib.request
import zipfile
from collections import Counter
from pathlib import Path

try:
    from skill_catalog_core import inspect_archive
except Exception:
    try:
        from scripts.skill_catalog_core import inspect_archive
    except Exception:
        inspect_archive = None

ROOT = Path(__file__).resolve().parent.parent
REGISTRY = ROOT / "skills-registry.json"
ASSET = ROOT / "app/src/main/assets/skills-market/registry.json"
BUNDLE_MODELS = (
    ROOT
    / "app/src/main/java/com/aicode/feature/settings/selfdev/skillmarket/SelfDevSkillMarketModels.kt"
)
ALLOWED_LICENSES = {"MIT", "Apache-2.0", "BSD-2-Clause", "BSD-3-Clause", "ISC", "CC0-1.0"}
SHA1_RE = re.compile(r"^[0-9a-f]{40}$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
ENTRY_ID_RE = re.compile(r"^[a-z0-9-]+$")
SEMVER_RE = re.compile(
    r"^\d+\.\d+\.\d+(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"
)
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
RESERVED_TAGS = {"全部", "推荐", "已安装", "有更新"}
BUNDLE_CALL_RE = re.compile(r"\bSelfDevSkillMarketBundle\s*\(")
MAX_ARCHIVE_BYTES = 32 * 1024 * 1024


def fail(msg: str) -> None:
    print(f"[FAIL] {msg}")


def is_int(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def is_iso_date(value: object) -> bool:
    if not isinstance(value, str) or not DATE_RE.match(value):
        return False
    try:
        datetime.date.fromisoformat(value)
    except ValueError:
        return False
    return True


def unsafe_zip_member(name: str) -> bool:
    if not name:
        return False
    if name.startswith(("/", "\\")):
        return True
    if re.match(r"^[A-Za-z]:", name):
        return True
    normalized = name.replace("\\", "/")
    return any(part == ".." for part in normalized.split("/"))


def extract_balanced(text: str, open_index: int) -> str | None:
    depth = 0
    in_string = False
    quote = ""
    escaped = False
    for i in range(open_index, len(text)):
        ch = text[i]
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == quote:
                in_string = False
            continue
        if ch in ('"', "'"):
            in_string = True
            quote = ch
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return text[open_index + 1 : i]
    return None


def parse_bundles() -> tuple[list[tuple[str, list[str] | None]], list[str]]:
    if not BUNDLE_MODELS.is_file():
        return [], [f"缺少场景包定义文件: {BUNDLE_MODELS.relative_to(ROOT)}"]
    text = BUNDLE_MODELS.read_text(encoding="utf-8")
    bundles: list[tuple[str, list[str] | None]] = []
    problems: list[str] = []
    for match in BUNDLE_CALL_RE.finditer(text):
        line_start = text.rfind("\n", 0, match.start()) + 1
        if re.search(r"\bclass\s+$", text[line_start : match.start()]):
            continue
        block = extract_balanced(text, match.end() - 1)
        if block is None:
            problems.append("SelfDevSkillMarketBundle(...) 括号不匹配，无法解析场景包")
            continue
        id_match = re.search(r'\bid\s*=\s*"([^"]*)"', block)
        bundle_id = id_match.group(1) if id_match else ""
        entry_match = re.search(r"\bentryIds\s*=\s*listOf\s*\(([^)]*)\)", block, re.S)
        entry_ids = re.findall(r'"([^"]*)"', entry_match.group(1)) if entry_match else None
        bundles.append((bundle_id, entry_ids))
    if not bundles and not problems:
        problems.append("未解析到任何 SelfDevSkillMarketBundle 定义")
    return bundles, problems


def fetch(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "aigo-skill-registry-check"})
    with urllib.request.urlopen(req, timeout=120) as resp:
        data = resp.read(MAX_ARCHIVE_BYTES + 1)
        if len(data) > MAX_ARCHIVE_BYTES:
            raise ValueError("archive exceeds 32 MiB")
        return data


def print_stats(entries: list, bundles: list[tuple[str, list[str] | None]]) -> None:
    print(f"[STATS] 注册表条目数: {len(entries)}")
    tag_counts: Counter[str] = Counter()
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        tags = entry.get("tags")
        if not isinstance(tags, list):
            continue
        for tag in {t for t in tags if isinstance(t, str)}:
            tag_counts[tag] += 1
    if tag_counts:
        ordered = sorted(tag_counts.items(), key=lambda kv: (-kv[1], kv[0]))
        print("[STATS] 标签频次: " + "，".join(f"{tag}={count}" for tag, count in ordered))
    else:
        print("[STATS] 标签频次: （无）")

    registry_ids = {
        str(entry.get("id", ""))
        for entry in entries
        if isinstance(entry, dict) and str(entry.get("id", "")).strip()
    }
    covered: set[str] = set()
    details: list[str] = []
    for bundle_id, entry_ids in bundles:
        ids = [eid for eid in (entry_ids or []) if isinstance(eid, str)]
        covered.update(eid for eid in ids if eid in registry_ids)
        unique_count = len(set(ids))
        shown = ", ".join(ids) if ids else "（空）"
        details.append(f"[STATS]   - {bundle_id or '(未命名)'}: {unique_count} 项 ({shown})")
    print(
        f"[STATS] 场景包: {len(bundles)} 个，覆盖条目 {len(covered)}/{len(registry_ids)}"
    )
    for detail in details:
        print(detail)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--fetch", action="store_true", help="下载归档并核对 SHA-256/SKILL.md")
    ap.add_argument("--security", action="store_true", help="下载归档并执行高危内容静态扫描（隐含 --fetch）")
    ap.add_argument("--stats", action="store_true", help="额外打印条目、标签与场景包统计")
    ap.add_argument("--registry", help="待校验的注册表路径（默认仓库根 skills-registry.json）")
    ap.add_argument("--asset", help="内置 asset 路径（默认 app/src/main/assets/skills-market/registry.json）")
    args = ap.parse_args()
    registry_path = Path(args.registry).resolve() if args.registry else REGISTRY
    if args.asset:
        asset_path: Path | None = Path(args.asset).resolve()
    elif args.registry:
        asset_path = None
    else:
        asset_path = ASSET
    fetch_enabled = args.fetch or args.security

    problems: list[str] = []
    if not registry_path.is_file():
        print(f"[FAIL] 缺少 {registry_path}")
        return 1
    if asset_path is not None:
        if not asset_path.is_file():
            print(f"[FAIL] 缺少 {asset_path}")
            return 1
        if registry_path.read_bytes() != asset_path.read_bytes():
            problems.append("skills-registry.json 与内置 asset 不一致，请重新复制")
    try:
        doc = json.loads(registry_path.read_text(encoding="utf-8"))
    except Exception as exc:
        print(f"[FAIL] 注册表不是合法 JSON: {exc}")
        return 1
    if not isinstance(doc, dict):
        print("[FAIL] 注册表顶层必须是对象")
        return 1

    top_version = doc.get("version")
    if "version" not in doc:
        problems.append("顶层 version 缺失")
    elif not is_int(top_version) or top_version <= 0:
        problems.append(f"顶层 version 必须是正整数: {top_version!r}")
    top_updated = doc.get("updatedAt")
    if "updatedAt" not in doc:
        problems.append("顶层 updatedAt 缺失")
    elif not is_iso_date(top_updated):
        problems.append(f"顶层 updatedAt 必须是合法 YYYY-MM-DD: {top_updated!r}")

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
        if eid and not ENTRY_ID_RE.match(eid):
            problems.append(f"{prefix}.id 只能包含小写字母、数字与连字符: {eid!r}")

        tags = entry.get("tags")
        if not isinstance(tags, list) or not tags:
            problems.append(f"{prefix}.tags 必须是非空字符串数组")
        else:
            seen_tags: set[str] = set()
            for tag in tags:
                if not isinstance(tag, str) or not tag.strip():
                    problems.append(f"{prefix}.tags 必须只包含非空字符串")
                    continue
                normalized_tag = tag.strip()
                if normalized_tag in RESERVED_TAGS:
                    problems.append(f"{prefix}.tags 不能使用 UI 保留筛选名: {tag!r}")
                if normalized_tag in seen_tags:
                    problems.append(f"{prefix}.tags 重复: {tag!r}")
                seen_tags.add(normalized_tag)

        ver = entry.get("version")
        if not isinstance(ver, str) or not SEMVER_RE.match(ver):
            problems.append(
                f"{prefix}.version 必须是 SemVer 风格（数字.数字.数字，可带 -prerelease/+build）: {ver!r}"
            )

        if "updatedAt" in entry and not is_iso_date(entry.get("updatedAt")):
            problems.append(f"{prefix}.updatedAt 必须是合法 YYYY-MM-DD: {entry.get('updatedAt')!r}")

        skills = entry.get("skills")
        if not isinstance(skills, list) or not skills:
            problems.append(f"{prefix}.skills 必须是非空数组")
        if "skillCount" in entry:
            skill_count = entry.get("skillCount")
            if not is_int(skill_count) or skill_count <= 0:
                problems.append(f"{prefix}.skillCount 必须是正整数: {skill_count!r}")
            elif isinstance(skills, list) and skill_count != len(skills):
                problems.append(
                    f"{prefix}.skillCount ({skill_count}) 与 skills 数量 ({len(skills)}) 不一致"
                )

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
        repo = str(entry.get("sourceRepo", "")).rstrip("/")
        if repo and url and not url.startswith(f"{repo}/archive/"):
            problems.append(f"{prefix}.downloadUrl 必须与 sourceRepo 对齐（应以 {repo}/archive/ 开头）")
        sha = str(entry.get("sha256", ""))
        if not SHA256_RE.match(sha):
            problems.append(f"{prefix}.sha256 必须是 64 位小写 hex")
        size = entry.get("sizeBytes", 0)
        if not is_int(size) or size <= 0 or size > MAX_ARCHIVE_BYTES:
            problems.append(f"{prefix}.sizeBytes 超出 1..32MiB")
        stars = entry.get("stars", 0)
        if not is_int(stars) or stars < 0:
            problems.append(f"{prefix}.stars 必须是非负整数")
        if "icon" in entry and not isinstance(entry.get("icon"), str):
            problems.append(f"{prefix}.icon 必须是字符串")
        if "updatedAt" in entry and not isinstance(entry.get("updatedAt"), str):
            problems.append(f"{prefix}.updatedAt 必须是字符串")

    registry_ids = {
        str(entry.get("id", ""))
        for entry in entries
        if isinstance(entry, dict) and str(entry.get("id", "")).strip()
    }
    bundles, bundle_problems = parse_bundles()
    problems.extend(bundle_problems)
    seen_bundle_ids: set[str] = set()
    for i, (bundle_id, entry_ids) in enumerate(bundles):
        prefix = f"bundle[{i}]"
        if not bundle_id.strip():
            problems.append(f"{prefix}.id 不能为空")
        elif bundle_id in seen_bundle_ids:
            problems.append(f"{prefix}.id 重复: {bundle_id}")
        seen_bundle_ids.add(bundle_id)
        if entry_ids is None:
            problems.append(f"{prefix}.entryIds 必须是 listOf(...) 非空列表")
            continue
        if not entry_ids:
            problems.append(f"{prefix}.entryIds 不能为空")
        seen_entry_ids: set[str] = set()
        for entry_id in entry_ids:
            if not entry_id.strip():
                problems.append(f"{prefix}.entryIds 包含空字符串")
                continue
            if entry_id in seen_entry_ids:
                problems.append(f"{prefix}.entryIds 重复: {entry_id}")
            seen_entry_ids.add(entry_id)
            if entry_id not in registry_ids:
                problems.append(f"{prefix}.entryIds 引用了不存在的注册表条目: {entry_id}")

    if fetch_enabled and not problems:
        for i, entry in enumerate(entries):
            prefix = f"skills[{i}]"
            eid = str(entry.get("id", "")) if isinstance(entry, dict) else prefix
            url = str(entry.get("downloadUrl", ""))
            sha = str(entry.get("sha256", ""))
            before = len(problems)
            try:
                data = fetch(url)
                actual = hashlib.sha256(data).hexdigest()
                if actual != sha:
                    problems.append(f"{prefix} SHA-256 不匹配: 期望 {sha[:12]}… 实际 {actual[:12]}…")
                with zipfile.ZipFile(io.BytesIO(data)) as z:
                    unsafe_names: list[str] = []
                    total_uncompressed = 0
                    names: list[str] = []
                    for info in z.infolist():
                        total_uncompressed += info.file_size
                        if unsafe_zip_member(info.filename):
                            unsafe_names.append(info.filename)
                        if info.filename.endswith("SKILL.md") or info.filename.endswith("CLAUDE.md"):
                            names.append(info.filename)
                    if unsafe_names:
                        more = f" 等 {len(unsafe_names)} 个" if len(unsafe_names) > 3 else ""
                        shown = ", ".join(repr(n) for n in unsafe_names[:3])
                        problems.append(f"{prefix} 归档包含不安全成员路径: {shown}{more}")
                    if total_uncompressed > MAX_ARCHIVE_BYTES:
                        problems.append(
                            f"{prefix} 归档解压后总大小超过 32MiB: {total_uncompressed} bytes"
                        )
                    if not names:
                        problems.append(f"{prefix} 归档内没有 SKILL.md 或 CLAUDE.md")
                if args.security:
                    if inspect_archive is None:
                        problems.append(f"{prefix} 安全扫描模块缺失，无法验证归档内容")
                    else:
                        inspection = inspect_archive(data, eid, scan_security=True)
                        for err in inspection.errors:
                            problems.append(f"{prefix} 安全校验失败: {err}")
                        for finding in inspection.security_findings[:5]:
                            problems.append(
                                f"{prefix} 归档存在高危模式 {finding['rule']}（{finding['path']}:{finding['line']}）"
                            )
                        if len(inspection.security_findings) > 5:
                            problems.append(
                                f"{prefix} 归档存在更多高危模式（共 {len(inspection.security_findings)} 处）"
                            )
            except Exception as exc:
                problems.append(f"{prefix} 归档检查失败: {exc}")
            status = "OK" if len(problems) == before else "FAIL"
            print(f"[FETCH] {eid}: {status}")

    if args.stats:
        print_stats(entries, bundles)

    if problems:
        print("[FAIL] 技能市场注册表校验失败：")
        for p in problems:
            print(f"  - {p}")
        return 1
    mode = "结构 + 归档 SHA-256 + 安全扫描" if args.security else ("结构 + 归档 SHA-256" if fetch_enabled else "结构")
    print(f"[PASS] 技能市场注册表校验通过（{len(entries)} 项，{mode}）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
