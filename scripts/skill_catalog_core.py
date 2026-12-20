#!/usr/bin/env python3
"""技能目录自动流水线的纯逻辑：归档检查、安全扫描、评分、配额、趋势与热门规则。"""
from __future__ import annotations

import copy
import datetime
import hashlib
import io
import json
import math
import os
import re
import tempfile
import zipfile
from dataclasses import dataclass, field
from pathlib import Path, PurePosixPath
from typing import Any, Iterable

ALLOWED_LICENSES = frozenset({"MIT", "Apache-2.0", "BSD-2-Clause", "BSD-3-Clause", "ISC", "CC0-1.0"})
RESERVED_TAGS = frozenset({"全部", "推荐", "已安装", "有更新"})
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
SHA1_RE = re.compile(r"^[0-9a-f]{40}$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
SEMVER_RE = re.compile(
    r"^\d+\.\d+\.\d+(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"
)
LICENSE_FILE_RE = re.compile(r"^(?:licen[cs]e|copying)(?:[._-].*)?$", re.I)
SCRIPT_SUFFIXES = {
    ".sh", ".bash", ".zsh", ".ksh", ".dash", ".fish", ".ps1",
    ".py", ".js", ".mjs", ".cjs", ".ts", ".tsx", ".rb", ".pl",
    ".php", ".bat", ".cmd", ".lua",
}
INSTRUCTION_NAMES = {"skill.md", "claude.md"}
MAX_LICENSE_BYTES = 262144

NEGATION_RE = re.compile(
    r"(不要|禁止|避免|不得|切勿|拒绝|不应|never|avoid|don't|do not|not recommended|unsafe|dangerous)",
    re.I,
)
SECURITY_RULES: list[tuple[str, re.Pattern[str]]] = [
    (
        "curl_wget_pipe_shell",
        re.compile(
            r"\b(?:curl|wget)\b[^\n|;]{0,600}(?<!\\)\|\s*(?:sudo\s+)?(?:env\s+)?(?:/usr/bin/|/bin/)?(?:ba|z|da|k)?sh\b",
            re.I,
        ),
    ),
    (
        "base64_pipe_shell",
        re.compile(
            r"\bbase64\b[^\n|;]{0,400}(?:-d|--decode)[^\n|;]{0,400}(?<!\\)\|\s*(?:sudo\s+)?(?:env\s+)?(?:/usr/bin/|/bin/)?(?:ba|z|da|k)?sh\b",
            re.I,
        ),
    ),
    (
        "base64_eval_shell",
        re.compile(
            r"\beval\b[^\n]{0,200}(?:\$\(|`)[^\n]{0,300}\bbase64\b[^\n]{0,200}(?:-d|--decode)",
            re.I,
        ),
    ),
    (
        "shadow_read",
        re.compile(
            r"(?:\b(?:cat|less|more|head|tail|grep|egrep|awk|sed|cp|scp|tar|read|open)\b[^\n]{0,180}/etc/shadow\b|"
            r"[\"']/etc/shadow[\"'][^\n]{0,120}\b(?:read|open|read_text|read_bytes)\b)",
            re.I,
        ),
    ),
    ("private_key", re.compile(r"-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----", re.I)),
    (
        "reverse_shell",
        re.compile(
            r"(?:/dev/tcp/\d{1,3}(?:\.\d{1,3}){3}/\d+|"
            r"\b(?:nc|ncat|netcat)\b[^\n]{0,120}\s-(?:e|c)\b[^\n]{0,100}(?:/bin/)?sh\b|"
            r"\bsocat\b[^\n]{0,120}\bexec:[^\n]{0,80}(?:/bin/)?sh\b)",
            re.I,
        ),
    ),
    ("fork_bomb", re.compile(r":\(\)\s*\{\s*:\s*\|\s*:\s*&\s*\}\s*;\s*:")),
]


def load_json(path: str | Path) -> Any:
    return json.loads(Path(path).read_text(encoding="utf-8"))


def load_policy(path: str | Path) -> dict[str, Any]:
    policy = load_json(path)
    if not isinstance(policy, dict):
        raise ValueError("policy root must be an object")
    return policy


def parse_iso_date(value: Any) -> datetime.date | None:
    if isinstance(value, datetime.datetime):
        return value.date()
    if isinstance(value, datetime.date):
        return value
    if not isinstance(value, str) or not DATE_RE.match(value):
        return None
    try:
        return datetime.date.fromisoformat(value)
    except ValueError:
        return None


def parse_iso_datetime_date(value: Any) -> datetime.date | None:
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        try:
            return datetime.datetime.fromtimestamp(value, tz=datetime.timezone.utc).date()
        except (OverflowError, OSError, ValueError):
            return None
    if not isinstance(value, str) or not value.strip():
        return None
    text = value.strip()
    if len(text) >= 10 and DATE_RE.match(text[:10]):
        return parse_iso_date(text[:10])
    try:
        return datetime.datetime.fromisoformat(text.replace("Z", "+00:00")).date()
    except ValueError:
        return None


def atomic_write_text(path: str | Path, text: str) -> None:
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=f".{target.name}.", suffix=".tmp", dir=str(target.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(text)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp_name, target)
    except Exception:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise


def atomic_write_json(path: str | Path, value: Any) -> None:
    text = json.dumps(value, ensure_ascii=False, indent=2) + "\n"
    atomic_write_text(path, text)


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def slugify(value: str, max_len: int = 72) -> str:
    slug = re.sub(r"[^a-z0-9]+", "-", value.lower()).strip("-")
    if not slug:
        slug = "skill"
    return slug[:max_len].strip("-") or "skill"


def make_repo_id(owner: str, repo: str) -> str:
    return slugify(f"{owner}-{repo}")


def normalize_repo_key(owner: str, repo: str) -> str:
    return f"{owner}/{repo}".lower()


def parse_github_repo_url(url: Any) -> tuple[str, str] | None:
    if not isinstance(url, str):
        return None
    text = url.strip()
    if not text:
        return None
    if text.startswith("git@github.com:"):
        text = "https://github.com/" + text.split(":", 1)[1]
    elif not re.match(r"^https?://", text, re.I):
        text = "https://" + text
    match = re.match(r"^https?://(?:www\.)?github\.com/([^/]+)/([^/#?]+)", text, re.I)
    if not match:
        return None
    owner = match.group(1).strip()
    repo = match.group(2).strip().removesuffix(".git").strip()
    if not owner or not repo:
        return None
    return owner, repo


def repo_key_from_entry(entry: dict[str, Any]) -> str | None:
    parsed = parse_github_repo_url(entry.get("sourceRepo"))
    if not parsed:
        return None
    return normalize_repo_key(*parsed)


def bump_patch_version(version: Any, default: str = "1.0.0") -> str:
    if not isinstance(version, str) or not SEMVER_RE.match(version):
        return default
    core = version.split("+", 1)[0].split("-", 1)[0]
    parts = core.split(".")
    if len(parts) != 3 or not all(part.isdigit() for part in parts):
        return default
    return f"{parts[0]}.{parts[1]}.{int(parts[2]) + 1}"


def unsafe_zip_member(name: str) -> bool:
    if not name:
        return False
    if "\x00" in name:
        return True
    if name.startswith(("/", "\\")) or re.match(r"^[A-Za-z]:", name):
        return True
    normalized = name.replace("\\", "/")
    return any(part == ".." for part in normalized.split("/"))


def is_valid_skill_name(name: str) -> bool:
    if not name or len(name) > 64 or name in (".", ".."):
        return False
    return not any(ch in '/\\:*?"<>|' or ord(ch) < 32 for ch in name)


def split_frontmatter(text: str) -> tuple[dict[str, str], str]:
    normalized = text.replace("\r\n", "\n")
    if not normalized.startswith("---\n"):
        return {}, normalized
    end = normalized.find("\n---", 4)
    if end < 0:
        return {}, normalized
    block = normalized[4:end]
    body = normalized[end + 4 :].lstrip("\n")
    data: dict[str, str] = {}
    lines = block.splitlines()
    index = 0
    while index < len(lines):
        raw_line = lines[index]
        index += 1
        if not raw_line.strip() or raw_line.lstrip().startswith("#"):
            continue
        if ":" not in raw_line:
            continue
        key, value = raw_line.split(":", 1)
        key = key.strip().lower()
        value = value.strip()
        if value in ("|", "|-", ">", ">-"):
            parts: list[str] = []
            while index < len(lines) and (
                not lines[index].strip() or lines[index].startswith((" ", "\t"))
            ):
                if lines[index].strip():
                    parts.append(lines[index].strip())
                index += 1
            value = " ".join(parts)
        if len(value) >= 2 and value[0] == value[-1] and value[0] in ("'", '"'):
            value = value[1:-1]
        if key and value:
            data.setdefault(key, value)
    return data, body


def extract_doc_description(text: str) -> tuple[dict[str, str], str]:
    frontmatter, body = split_frontmatter(text)
    description = frontmatter.get("description", "").strip()
    if not description:
        for line in body.splitlines():
            stripped = line.strip()
            if not stripped or stripped.startswith(("#", "-", "```", ">")):
                continue
            description = stripped
            break
    return frontmatter, description[:500]


def detect_license_text(text: str) -> str | None:
    if not text:
        return None
    sample = re.sub(r"\s+", " ", text[:200000]).lower()
    if "apache license" in sample and "version 2.0" in sample:
        return "Apache-2.0"
    if "cc0 1.0 universal" in sample or ("creative commons" in sample and "cc0" in sample):
        return "CC0-1.0"
    if "permission is hereby granted, free of charge" in sample and "the software is provided" in sample:
        return "MIT"
    if "mit license" in sample or "the mit license" in sample:
        return "MIT"
    if "redistribution and use in source and binary forms" in sample:
        if "neither the name" in sample or "endorse or promote" in sample:
            return "BSD-3-Clause"
        return "BSD-2-Clause"
    if "permission to use, copy, modify, and/or distribute this software for any purpose" in sample:
        return "ISC"
    if "isc license" in sample:
        return "ISC"
    return None


def scan_text_for_risks(path: str, text: str, is_doc: bool) -> list[dict[str, Any]]:
    findings: list[dict[str, Any]] = []
    for lineno, line in enumerate(text.splitlines(), 1):
        stripped = line.strip()
        if not stripped:
            continue
        if not is_doc and stripped.startswith("#"):
            continue
        if is_doc and NEGATION_RE.search(line):
            continue
        for rule_id, regex in SECURITY_RULES:
            if regex.search(line):
                findings.append(
                    {
                        "path": path,
                        "line": lineno,
                        "rule": rule_id,
                        "excerpt": stripped[:180],
                    }
                )
                break
    return findings


def _read_zip_member(zf: zipfile.ZipFile, info: zipfile.ZipInfo, limit: int) -> tuple[bytes, bool]:
    with zf.open(info, "r") as handle:
        data = handle.read(limit + 1)
    if len(data) > limit:
        return data[:limit], True
    return data, False


def _is_script_entry(info: zipfile.ZipInfo, rel_name: str, zf: zipfile.ZipFile, max_bytes: int) -> bool:
    suffix = PurePosixPath(rel_name).suffix.lower()
    if suffix in SCRIPT_SUFFIXES:
        return True
    if suffix == "" and not info.is_dir() and info.file_size <= max_bytes:
        try:
            data, _ = _read_zip_member(zf, info, 128)
        except Exception:
            return False
        return data.startswith(b"#!") and bool(re.search(rb"(?:sh|bash|python|node|perl|ruby)", data, re.I))
    return False


@dataclass
class ArchiveInspection:
    skills: list[str] = field(default_factory=list)
    skill_docs: list[tuple[str, str]] = field(default_factory=list)
    license: str | None = None
    license_files: list[str] = field(default_factory=list)
    security_findings: list[dict[str, Any]] = field(default_factory=list)
    total_uncompressed: int = 0
    entry_count: int = 0
    errors: list[str] = field(default_factory=list)
    primary_frontmatter: dict[str, str] = field(default_factory=dict)
    description: str = ""
    doc_chars: int = 0

    @property
    def has_license_file(self) -> bool:
        return bool(self.license_files)


def _common_root(infos: list[zipfile.ZipInfo]) -> str | None:
    firsts: set[str] = set()
    for info in infos:
        normalized = info.filename.replace("\\", "/").strip("/")
        if not normalized:
            continue
        parts = [part for part in normalized.split("/") if part]
        if not parts:
            continue
        firsts.add(parts[0])
    if len(firsts) == 1:
        return next(iter(firsts))
    return None


def inspect_archive(
    data: bytes,
    repo_name: str,
    *,
    scan_security: bool = True,
    max_archive_bytes: int = 32 * 1024 * 1024,
    max_uncompressed_bytes: int = 32 * 1024 * 1024,
    max_zip_entries: int = 2000,
    max_doc_bytes: int = 524288,
    max_scan_file_bytes: int = 524288,
    max_scan_total_bytes: int = 8 * 1024 * 1024,
) -> ArchiveInspection:
    result = ArchiveInspection()
    if not data:
        result.errors.append("archive is empty")
        return result
    if len(data) > max_archive_bytes:
        result.errors.append(f"archive exceeds {max_archive_bytes} bytes")
        return result
    try:
        zf = zipfile.ZipFile(io.BytesIO(data))
    except (zipfile.BadZipFile, OSError) as exc:
        result.errors.append(f"invalid zip: {exc}")
        return result

    with zf:
        infos = zf.infolist()
        result.entry_count = len(infos)
        if not infos:
            result.errors.append("archive contains no entries")
            return result
        if len(infos) > max_zip_entries:
            result.errors.append(f"zip entry count {len(infos)} exceeds limit {max_zip_entries}")
        root = _common_root(infos)
        safe_entries: list[tuple[zipfile.ZipInfo, str, tuple[str, ...]]] = []
        total_declared = 0
        for info in infos:
            name = info.filename
            if unsafe_zip_member(name):
                result.errors.append(f"unsafe zip member path: {name!r}")
                continue
            if info.flag_bits & 0x1:
                result.errors.append(f"encrypted zip member is not allowed: {name!r}")
                continue
            total_declared += max(0, info.file_size)
            if total_declared > max_uncompressed_bytes:
                result.errors.append(f"uncompressed size exceeds {max_uncompressed_bytes} bytes")
                break
            if info.is_dir():
                continue
            normalized = name.replace("\\", "/").strip("/")
            parts = tuple(part for part in normalized.split("/") if part)
            if root and parts and parts[0] == root:
                rel_parts = parts[1:]
            else:
                rel_parts = parts
            safe_entries.append((info, normalized, rel_parts))
        if result.errors:
            return result
        result.total_uncompressed = total_declared

        doc_entries: list[tuple[zipfile.ZipInfo, str, tuple[str, ...]]] = []
        license_entries: list[tuple[zipfile.ZipInfo, str, tuple[str, ...]]] = []
        for item in safe_entries:
            info, _norm, rel_parts = item
            if not rel_parts:
                continue
            base = rel_parts[-1]
            if base.lower() in INSTRUCTION_NAMES:
                doc_entries.append(item)
            if len(rel_parts) <= 2 and LICENSE_FILE_RE.match(base):
                license_entries.append(item)

        if not doc_entries:
            result.errors.append("archive has no SKILL.md or CLAUDE.md")
            return result

        doc_entries.sort(key=lambda item: (len(item[2]), item[1].lower()))
        skill_docs_seen: dict[str, str] = {}
        claude_docs_seen: dict[str, str] = {}
        primary_is_skill = False
        for info, _norm, rel_parts in doc_entries:
            try:
                raw, _truncated = _read_zip_member(zf, info, max_doc_bytes)
            except Exception as exc:
                result.errors.append(f"failed to read {info.filename}: {exc}")
                continue
            text = raw.decode("utf-8", errors="replace")
            rel_name = "/".join(rel_parts) if rel_parts else info.filename
            result.skill_docs.append((rel_name, text))
            result.doc_chars += len(text)
            frontmatter, description = extract_doc_description(text)
            is_skill_md = bool(rel_parts) and rel_parts[-1].lower() == "skill.md"
            if len(rel_parts) >= 2:
                folder = rel_parts[-2]
            else:
                folder = str(frontmatter.get("name") or "").strip() or repo_name
            if not is_valid_skill_name(folder):
                folder = str(frontmatter.get("name") or "").strip()
            if is_valid_skill_name(folder):
                target_seen = skill_docs_seen if is_skill_md else claude_docs_seen
                target_seen.setdefault(folder.lower(), folder)
            if description and (not result.description or (is_skill_md and not primary_is_skill)):
                result.description = description
            if not result.primary_frontmatter or (is_skill_md and not primary_is_skill):
                result.primary_frontmatter = frontmatter
                primary_is_skill = is_skill_md
            if scan_security:
                result.security_findings.extend(scan_text_for_risks(rel_name, text, is_doc=True))

        skills_seen = skill_docs_seen or claude_docs_seen
        result.skills = sorted(skills_seen.values(), key=lambda name: name.lower())
        if not result.skills:
            result.errors.append("archive has no importable skill directory")

        license_entries.sort(key=lambda item: (len(item[2]), item[1].lower()))
        for info, _norm, rel_parts in license_entries:
            rel_name = "/".join(rel_parts) if rel_parts else info.filename
            result.license_files.append(rel_name)
            try:
                raw, _truncated = _read_zip_member(zf, info, MAX_LICENSE_BYTES)
            except Exception:
                continue
            detected = detect_license_text(raw.decode("utf-8", errors="replace"))
            if detected and result.license is None:
                result.license = detected

        if scan_security:
            scanned_scripts: set[str] = set()
            doc_paths = {rel for rel, _ in result.skill_docs}
            scan_total = sum(len(text) for _, text in result.skill_docs)
            for info, _norm, rel_parts in safe_entries:
                rel_name = "/".join(rel_parts) if rel_parts else info.filename
                if rel_name in doc_paths or rel_name in scanned_scripts:
                    continue
                if not _is_script_entry(info, rel_name, zf, max_scan_file_bytes):
                    continue
                scanned_scripts.add(rel_name)
                if info.file_size > max_scan_file_bytes or scan_total >= max_scan_total_bytes:
                    continue
                try:
                    raw, _truncated = _read_zip_member(zf, info, min(max_scan_file_bytes, max_scan_total_bytes - scan_total))
                except Exception:
                    continue
                scan_total += len(raw)
                text = raw.decode("utf-8", errors="replace")
                result.security_findings.extend(scan_text_for_risks(rel_name, text, is_doc=False))

        deduped: list[dict[str, Any]] = []
        seen: set[tuple[str, int, str]] = set()
        for finding in result.security_findings:
            key = (str(finding.get("path")), int(finding.get("line", 0)), str(finding.get("rule")))
            if key not in seen:
                seen.add(key)
                deduped.append(finding)
        result.security_findings = deduped
    return result


def choose_license(
    metadata_license: Any,
    inspection: ArchiveInspection,
    previous_license: Any = None,
) -> str | None:
    meta = str(metadata_license or "").strip()
    if meta in ALLOWED_LICENSES:
        return meta
    if meta and meta not in ("NOASSERTION", "NONE", "OTHER") and meta not in ALLOWED_LICENSES:
        return None
    if inspection.license in ALLOWED_LICENSES:
        return inspection.license
    if (
        previous_license in ALLOWED_LICENSES
        and inspection.has_license_file
        and inspection.license is None
    ):
        return str(previous_license)
    return None


def _keyword_pattern(keyword: str) -> re.Pattern[str]:
    escaped = re.escape(keyword.lower())
    if re.fullmatch(r"[a-z0-9 ]+", keyword.lower()):
        return re.compile(rf"(?<![a-z0-9]){escaped}(?![a-z0-9])", re.I)
    return re.compile(escaped, re.I)


def _keyword_count(text: str, keyword: str) -> int:
    if not keyword:
        return 0
    return len(_keyword_pattern(keyword).findall(text))


def classify_category(
    text: str,
    policy: dict[str, Any],
    previous_tags: Iterable[str] | None = None,
    hint: str | None = None,
) -> str:
    categories = policy.get("categories", [])
    previous = {str(tag).strip() for tag in (previous_tags or []) if str(tag).strip()}
    scores: dict[str, float] = {}
    for index, category in enumerate(categories):
        cid = str(category.get("id", ""))
        tag = str(category.get("tag", ""))
        score = 0.0
        if tag and tag in previous:
            score += 50.0
        if hint and hint == cid:
            score += 4.0
        for keyword in category.get("keywords", []):
            keyword_text = str(keyword)
            count = _keyword_count(text, keyword_text) + _keyword_count(" ".join(previous), keyword_text)
            if count:
                score += min(5, count) * (2.0 if len(keyword_text) >= 5 else 1.2)
        scores[cid] = score - index * 0.001
    if not scores:
        return "engineering"
    return max(scores, key=lambda cid: (scores[cid], -next(i for i, c in enumerate(categories) if c.get("id") == cid)))


def category_by_id(policy: dict[str, Any], category_id: str) -> dict[str, Any]:
    for category in policy.get("categories", []):
        if category.get("id") == category_id:
            return category
    categories = policy.get("categories", [])
    return categories[0] if categories else {"id": "engineering", "tag": "工程", "label": "软件工程", "icon": "code", "quota": 8, "keywords": []}


def derive_tags(
    text: str,
    policy: dict[str, Any],
    category_id: str,
    previous_tags: Iterable[str] | None = None,
) -> list[str]:
    if previous_tags:
        tags: list[str] = []
        for raw in previous_tags:
            tag = str(raw).strip()
            if tag and tag not in RESERVED_TAGS and tag not in tags:
                tags.append(tag)
        if tags:
            return tags[:8]
    category = category_by_id(policy, category_id)
    tags = []
    category_tag = str(category.get("tag", "")).strip()
    if category_tag and category_tag not in RESERVED_TAGS:
        tags.append(category_tag)
    lower = text.lower()
    for rule in policy.get("tagRules", []):
        tag = str(rule.get("tag", "")).strip()
        if not tag or tag in RESERVED_TAGS or tag in tags:
            continue
        for keyword in rule.get("keywords", []):
            if str(keyword).lower() in lower:
                tags.append(tag)
                break
        if len(tags) >= 6:
            break
    return tags or [category_tag or "技能"]


def _pretty_skill_name(value: str) -> str:
    text = re.sub(r"[-_]+", " ", value).strip()
    return text[:40] or "Skill"


def build_entry_text(
    repo_name: str,
    inspection: ArchiveInspection,
    category: dict[str, Any],
    repo_description: str = "",
) -> tuple[str, str]:
    label = str(category.get("label") or category.get("tag") or "技能")
    skills = inspection.skills
    frontmatter = inspection.primary_frontmatter or {}
    primary = str(frontmatter.get("name") or (skills[0] if skills else repo_name)).strip()
    if len(skills) >= 3:
        name = f"{label}技能合集：{repo_name}"
    else:
        name = f"{label}技能：{_pretty_skill_name(primary)}"
    name = re.sub(r"\s+", " ", name).strip()[:64]
    preview = "、".join(skills[:3]) if skills else repo_name
    more = " 等" if len(skills) > 3 else ""
    base = f"自动精选的{label}技能包，包含 {preview}{more} {len(skills)} 个技能"
    source = re.sub(r"\s+", " ", str(frontmatter.get("description") or inspection.description or repo_description or "")).strip()
    source = re.sub(r"^[>|\-\s]+", "", source).strip("；;。 |")
    if source:
        description = f"{base}；{source[:120].rstrip('；;。 ')}"
    else:
        description = base + "。"
    return name, description[:220]


def score_candidate(
    candidate: dict[str, Any],
    policy: dict[str, Any],
    today: datetime.date,
    star_delta_7d: int | None = None,
    downloads_delta_7d: int | None = None,
) -> float:
    weights = policy.get("scoring", {})
    stars = max(0, int(candidate.get("stars", 0) or 0))
    stars_weight = float(weights.get("starsWeight", 30))
    star_part = min(1.0, math.log10(1 + stars) / 5.5) * stars_weight

    growth_part = 0.0
    if star_delta_7d is not None and star_delta_7d > 0:
        growth_part = min(1.0, star_delta_7d / 500.0) * float(weights.get("starGrowthWeight", 20))

    downloads_part = 0.0
    if downloads_delta_7d is not None and downloads_delta_7d > 0:
        downloads_part = min(1.0, downloads_delta_7d / 1000.0) * float(weights.get("downloadsGrowthWeight", 15))

    updated = parse_iso_datetime_date(candidate.get("pushed_at") or candidate.get("updated_at"))
    recency_days = (today - updated).days if updated else 9999
    if recency_days <= 7:
        recency_ratio = 1.0
    elif recency_days <= 30:
        recency_ratio = 0.8
    elif recency_days <= 90:
        recency_ratio = 0.53
    elif recency_days <= 180:
        recency_ratio = 0.27
    elif recency_days <= 365:
        recency_ratio = 0.07
    else:
        recency_ratio = 0.0
    recency_part = recency_ratio * float(weights.get("recencyWeight", 15))

    completeness = 0.0
    if str(candidate.get("description") or "").strip():
        completeness += 3.0
    if candidate.get("license_ok"):
        completeness += 3.0
    skill_count = int(candidate.get("skill_count", 0) or 0)
    if skill_count >= 10:
        completeness += 4.0
    elif skill_count >= 3:
        completeness += 3.0
    elif skill_count >= 1:
        completeness += 2.0
    doc_chars = int(candidate.get("doc_chars", 0) or 0)
    if doc_chars >= 1000:
        completeness += 3.0
    elif doc_chars >= 200:
        completeness += 2.0
    elif doc_chars > 0:
        completeness += 1.0
    if candidate.get("multi_skill"):
        completeness += 1.5
    completeness = min(completeness, float(weights.get("completenessWeight", 15)))

    security_part = float(weights.get("securityWeight", 10)) if candidate.get("security_ok", True) else 0.0
    return round(star_part + growth_part + downloads_part + recency_part + completeness + security_part, 4)


def _overlap_penalty(
    candidate: dict[str, Any],
    selected_skills: dict[str, str],
    weights: dict[str, Any],
) -> float:
    penalty_per = float(weights.get("skillCollisionPenalty", 4))
    max_penalty = float(weights.get("maxCollisionPenalty", 24))
    primary_penalty = float(weights.get("primaryCollisionPenalty", 10))
    skills = [str(skill) for skill in candidate.get("skills", []) if str(skill).strip()]
    overlaps = sum(1 for skill in skills if skill.lower() in selected_skills)
    penalty = min(max_penalty, overlaps * penalty_per)
    if skills and skills[0].lower() in selected_skills:
        penalty += primary_penalty
    return penalty


def select_catalog(
    candidates: list[dict[str, Any]],
    policy: dict[str, Any],
    *,
    previous_ids: Iterable[str] | None = None,
    retain_previous: bool = True,
    target_count: int | None = None,
) -> list[dict[str, Any]]:
    target = int(target_count or policy.get("targetCount", 40))
    previous_id_set = {str(item) for item in (previous_ids or [])}
    unique: dict[str, dict[str, Any]] = {}
    for cand in candidates:
        key = str(cand.get("repo_key") or "")
        if not key:
            parsed = parse_github_repo_url(cand.get("source_repo") or cand.get("sourceRepo"))
            key = normalize_repo_key(*parsed) if parsed else str(cand.get("id", ""))
        if not key:
            continue
        existing = unique.get(key)
        if existing is None or float(cand.get("score", 0)) > float(existing.get("score", 0)):
            unique[key] = cand
    pool = list(unique.values())
    categories = policy.get("categories", [])
    quotas = {str(cat.get("id")): int(cat.get("quota", 0)) for cat in categories}
    weights = policy.get("scoring", {})
    max_share = float(weights.get("maxPerCategoryShare", 0.35))
    base_cap = max(1, int(math.ceil(target * max_share)))

    selected: list[dict[str, Any]] = []
    selected_repos: set[str] = set()
    selected_ids: set[str] = set()
    selected_skills: dict[str, str] = {}
    category_counts: dict[str, int] = {cid: 0 for cid in quotas}

    def add(cand: dict[str, Any]) -> None:
        selected.append(cand)
        selected_repos.add(str(cand.get("repo_key")))
        selected_ids.add(str(cand.get("id")))
        category_counts[str(cand.get("category"))] = category_counts.get(str(cand.get("category")), 0) + 1
        for skill in cand.get("skills", []):
            name = str(skill).strip()
            if name:
                selected_skills.setdefault(name.lower(), str(cand.get("id")))

    def eff_score(cand: dict[str, Any]) -> float:
        score = float(cand.get("score", 0))
        if retain_previous and str(cand.get("id")) in previous_id_set:
            score += float(policy.get("priorRetentionBonus", 20))
        return score - _overlap_penalty(cand, selected_skills, weights)

    prior_candidates = [cand for cand in pool if str(cand.get("id")) in previous_id_set]
    prior_candidates.sort(key=lambda cand: (int(cand.get("prior_order", 10**9)), -float(cand.get("score", 0)), str(cand.get("id"))))
    if retain_previous:
        for cand in prior_candidates:
            if len(selected) >= target:
                break
            cid = str(cand.get("category"))
            cap = max(quotas.get(cid, 0) + 2, 4)
            if category_counts.get(cid, 0) >= cap:
                continue
            if str(cand.get("repo_key")) in selected_repos or str(cand.get("id")) in selected_ids:
                continue
            add(cand)

    available = [
        cand for cand in pool
        if str(cand.get("repo_key")) not in selected_repos and str(cand.get("id")) not in selected_ids
    ]
    by_category: dict[str, list[dict[str, Any]]] = {cid: [] for cid in quotas}
    for cand in available:
        cid = str(cand.get("category"))
        by_category.setdefault(cid, []).append(cand)

    while len(selected) < target:
        progress = False
        for category in categories:
            if len(selected) >= target:
                break
            cid = str(category.get("id"))
            quota = quotas.get(cid, 0)
            if category_counts.get(cid, 0) >= quota:
                continue
            choices = [
                cand for cand in by_category.get(cid, [])
                if str(cand.get("repo_key")) not in selected_repos and str(cand.get("id")) not in selected_ids
            ]
            if not choices:
                continue
            choices.sort(key=lambda cand: (-eff_score(cand), str(cand.get("id"))))
            add(choices[0])
            progress = True
        if not progress:
            break

    remaining = [
        cand for cand in pool
        if str(cand.get("repo_key")) not in selected_repos and str(cand.get("id")) not in selected_ids
    ]
    while len(selected) < target and remaining:
        eligible = [
            cand for cand in remaining
            if category_counts.get(str(cand.get("category")), 0) < max_cap_for(policy, str(cand.get("category")), base_cap)
        ]
        if not eligible:
            eligible = remaining
        eligible.sort(key=lambda cand: (-eff_score(cand), str(cand.get("id"))))
        pick = eligible[0]
        add(pick)
        remaining = [
            cand for cand in remaining
            if str(cand.get("repo_key")) not in selected_repos and str(cand.get("id")) not in selected_ids
        ]

    prior_selected = [cand for cand in selected if str(cand.get("id")) in previous_id_set]
    prior_selected.sort(key=lambda cand: (int(cand.get("prior_order", 10**9)), str(cand.get("id"))))
    new_selected = [cand for cand in selected if str(cand.get("id")) not in previous_id_set]
    new_selected.sort(key=lambda cand: (-float(cand.get("score", 0)), str(cand.get("id"))))
    return prior_selected + new_selected


def max_cap_for(policy: dict[str, Any], category_id: str, base_cap: int) -> int:
    categories = policy.get("categories", [])
    quota = 0
    for category in categories:
        if str(category.get("id")) == category_id:
            quota = int(category.get("quota", 0))
            break
    return max(quota + 2, base_cap)


def snapshot_date(snapshot: dict[str, Any]) -> datetime.date | None:
    return parse_iso_date(snapshot.get("date"))


def weekly_delta(snapshots: list[dict[str, Any]], today: datetime.date, field_name: str, available_field: str | None = None) -> tuple[int, int, float] | None:
    valid = [snap for snap in snapshots if isinstance(snap, dict) and snapshot_date(snap)]
    if len({snapshot_date(snap) for snap in valid}) < 2:
        return None
    cutoff = today - datetime.timedelta(days=7)
    eligible = [snap for snap in valid if snapshot_date(snap) <= cutoff]
    if not eligible:
        return None
    baseline = max(eligible, key=lambda snap: snapshot_date(snap))
    current_candidates = [snap for snap in valid if snapshot_date(snap) == today]
    if not current_candidates:
        current = max(valid, key=lambda snap: snapshot_date(snap))
    else:
        current = current_candidates[-1]
    if snapshot_date(baseline) >= snapshot_date(current):
        return None
    if available_field is not None:
        if not baseline.get(available_field) or not current.get(available_field):
            return None
    base_value = baseline.get(field_name)
    current_value = current.get(field_name)
    if not isinstance(base_value, (int, float)) or isinstance(base_value, bool):
        return None
    if not isinstance(current_value, (int, float)) or isinstance(current_value, bool):
        return None
    delta = int(current_value - base_value)
    base_int = int(base_value)
    growth = (delta / base_int) if base_int > 0 else (1.0 if delta > 0 else 0.0)
    return delta, base_int, growth


def update_trends(
    previous_trends: dict[str, Any] | None,
    entries: list[dict[str, Any]],
    metadata_by_repo: dict[str, dict[str, Any]],
    today: datetime.date,
    policy: dict[str, Any],
    selected_ids: list[str] | None = None,
) -> dict[str, Any]:
    trends = copy.deepcopy(previous_trends) if isinstance(previous_trends, dict) else {}
    if not isinstance(trends.get("repos"), dict):
        trends["repos"] = {}
    trends["version"] = trends.get("version") if isinstance(trends.get("version"), int) and trends.get("version") > 0 else 1
    repos: dict[str, Any] = trends["repos"]
    retention_days = int(policy.get("trendRetentionDays", 30))
    cutoff = today - datetime.timedelta(days=retention_days)

    def trim_record(record: dict[str, Any]) -> dict[str, Any]:
        snaps = [snap for snap in record.get("snapshots", []) if isinstance(snap, dict) and snapshot_date(snap)]
        snaps.sort(key=lambda snap: snapshot_date(snap))
        baseline = record.get("baseline") if isinstance(record.get("baseline"), dict) else None
        if snaps and (baseline is None or (parse_iso_date(baseline.get("date")) or datetime.date.min) > snapshot_date(snaps[0])):
            baseline = copy.deepcopy(snaps[0])
        kept = [snap for snap in snaps if snapshot_date(snap) >= cutoff]
        if not kept and snaps:
            kept = [snaps[-1]]
        record["snapshots"] = kept
        if baseline:
            record["baseline"] = baseline
        return record

    for key, record in list(repos.items()):
        if isinstance(record, dict):
            repos[key] = trim_record(record)

    today_text = today.isoformat()
    for entry in entries:
        key = repo_key_from_entry(entry)
        if not key:
            continue
        meta = metadata_by_repo.get(key) or {}
        record = repos.get(key) if isinstance(repos.get(key), dict) else {}
        snaps = [snap for snap in record.get("snapshots", []) if isinstance(snap, dict) and snap.get("date") != today_text]
        snap: dict[str, Any] = {
            "date": today_text,
            "stars": max(0, int(entry.get("stars", 0) or 0)),
            "commit": str(entry.get("commit", "")),
            "updatedAt": str(entry.get("updatedAt", "")),
            "releaseDownloadsAvailable": False,
        }
        pushed = parse_iso_datetime_date(meta.get("pushed_at") or meta.get("updated_at"))
        if pushed:
            snap["pushedAt"] = pushed.isoformat()
        downloads = meta.get("release_downloads")
        if isinstance(downloads, int) and not isinstance(downloads, bool) and downloads >= 0:
            snap["releaseDownloads"] = downloads
            snap["releaseDownloadsAvailable"] = True
        snaps.append(snap)
        record["snapshots"] = snaps
        record["stars"] = snap["stars"]
        record["commit"] = snap["commit"]
        record["repo"] = key
        repos[key] = trim_record(record)

    trends["updatedAt"] = today_text
    trends["selection"] = {
        "date": today_text,
        "ids": list(selected_ids) if selected_ids is not None else [str(entry.get("id")) for entry in entries],
        "repos": [repo_key_from_entry(entry) for entry in entries if repo_key_from_entry(entry)],
    }
    return trends


def _hot_threshold_reason(
    stars_delta: int,
    stars_base: int,
    stars_now: int,
    downloads_delta: int | None,
    downloads_base: int | None,
    hot_cfg: dict[str, Any],
) -> tuple[str | None, float]:
    reasons: list[str] = []
    score = 0.0
    stars_growth = (stars_delta / stars_base) if stars_base > 0 else (1.0 if stars_delta > 0 else 0.0)
    stars_hit = stars_delta >= int(hot_cfg.get("stars7d", 200)) or (
        stars_delta >= int(hot_cfg.get("starsGrowthMin", 80))
        and stars_growth >= float(hot_cfg.get("starsGrowthRate", 0.30))
        and stars_now >= int(hot_cfg.get("starsTotalMin", 200))
    )
    if stars_hit:
        reasons.append(f"7日 stars +{stars_delta}（{stars_growth * 100:.0f}%）")
        score += min(60.0, stars_delta / 5.0) + min(20.0, math.log10(1 + max(0, stars_now)) * 4)

    if downloads_delta is not None and downloads_base is not None:
        d_growth = (downloads_delta / downloads_base) if downloads_base > 0 else (1.0 if downloads_delta > 0 else 0.0)
        downloads_hit = downloads_delta >= int(hot_cfg.get("downloads7d", 500)) or (
            downloads_delta >= int(hot_cfg.get("downloadsGrowthMin", 200))
            and d_growth >= float(hot_cfg.get("downloadsGrowthRate", 0.50))
        )
        if downloads_hit:
            reasons.append(f"7日下载 +{downloads_delta}（{d_growth * 100:.0f}%）")
            score += min(60.0, downloads_delta / 10.0)
    if not reasons:
        return None, 0.0
    return "；".join(reasons), round(score, 2)


def compute_hot_catalog(
    previous_hot: dict[str, Any] | None,
    entries: list[dict[str, Any]],
    trends: dict[str, Any],
    today: datetime.date,
    policy: dict[str, Any],
) -> dict[str, Any]:
    hot_cfg = policy.get("hot", {})
    ttl_days = int(hot_cfg.get("ttlDays", 14))
    max_entries = int(hot_cfg.get("maxEntries", 20))
    min_snapshots = int(hot_cfg.get("minSnapshots", 2))
    today_text = today.isoformat()

    entry_by_key = {}
    for entry in entries:
        key = repo_key_from_entry(entry)
        if key:
            entry_by_key[key] = entry

    qualified: dict[str, dict[str, Any]] = {}
    repos = trends.get("repos", {}) if isinstance(trends, dict) else {}
    for key, record in repos.items():
        if key not in entry_by_key or not isinstance(record, dict):
            continue
        snapshots = [
            snap for snap in record.get("snapshots", [])
            if isinstance(snap, dict) and snapshot_date(snap)
        ]
        if len({snapshot_date(snap) for snap in snapshots}) < min_snapshots:
            continue
        star_result = weekly_delta(snapshots, today, "stars")
        downloads_result = weekly_delta(snapshots, today, "releaseDownloads", "releaseDownloadsAvailable")
        stars_delta = star_result[0] if star_result else 0
        stars_base = star_result[1] if star_result else 0
        downloads_delta = downloads_result[0] if downloads_result else None
        downloads_base = downloads_result[1] if downloads_result else None
        current_snap = max(snapshots, key=lambda snap: snapshot_date(snap))
        stars_now = max(0, int(current_snap.get("stars", 0) or 0))
        reason, hot_score = _hot_threshold_reason(
            stars_delta, stars_base, stars_now, downloads_delta, downloads_base, hot_cfg
        )
        if reason:
            item = copy.deepcopy(entry_by_key[key])
            item["hotReason"] = reason
            item["hotScore"] = hot_score
            item["hotUntil"] = (today + datetime.timedelta(days=ttl_days)).isoformat()
            qualified[key] = item

    prev_entries = previous_hot.get("skills", []) if isinstance(previous_hot, dict) else []
    for prev in prev_entries if isinstance(prev_entries, list) else []:
        if not isinstance(prev, dict):
            continue
        key = repo_key_from_entry(prev)
        if not key or key in qualified or key not in entry_by_key:
            continue
        until = parse_iso_date(prev.get("hotUntil"))
        if not until or until < today:
            continue
        item = copy.deepcopy(entry_by_key[key])
        item["hotReason"] = str(prev.get("hotReason", "热门趋势延续"))
        try:
            item["hotScore"] = float(prev.get("hotScore", 0))
        except (TypeError, ValueError):
            item["hotScore"] = 0.0
        item["hotUntil"] = until.isoformat()
        qualified[key] = item

    items = sorted(
        qualified.values(),
        key=lambda item: (-float(item.get("hotScore", 0) or 0), str(item.get("id", ""))),
    )[:max_entries]
    signature = [
        (item.get("id"), item.get("hotReason"), item.get("hotScore"), item.get("hotUntil"))
        for item in items
    ]
    previous_signature = None
    if isinstance(previous_hot, dict):
        previous_signature = [
            (item.get("id"), item.get("hotReason"), item.get("hotScore"), item.get("hotUntil"))
            for item in (previous_hot.get("skills") or [])
            if isinstance(item, dict)
        ]
    updated_at = today_text
    if (
        isinstance(previous_hot, dict)
        and parse_iso_date(previous_hot.get("updatedAt"))
        and signature == previous_signature
    ):
        updated_at = str(previous_hot.get("updatedAt"))
    return {
        "version": previous_hot.get("version", 1)
        if isinstance(previous_hot, dict) and isinstance(previous_hot.get("version"), int) and previous_hot.get("version") > 0
        else 1,
        "updatedAt": updated_at,
        "skills": items,
    }


def hot_ttl_days(policy: dict[str, Any]) -> int:
    return int(policy.get("hot", {}).get("ttlDays", 14))
