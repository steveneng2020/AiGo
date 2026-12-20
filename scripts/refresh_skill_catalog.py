#!/usr/bin/env python3
"""自动刷新 AiGo 技能市场精选目录、热门清单与趋势快照（无人工审核）。"""
from __future__ import annotations

import argparse
import concurrent.futures
import datetime
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter
from pathlib import Path
from typing import Any, Iterable

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import skill_catalog_core as core  # noqa: E402

DEFAULT_POLICY = SCRIPT_DIR / "skill_catalog_policy.json"
CHECKER = SCRIPT_DIR / "check_skills_registry.py"
USER_AGENT = "aigo-skill-catalog-refresh"
SUPPORTED_OUTPUTS = ("skills-registry.json", "skills-hot.json", "skills-trends.json")


class CatalogError(RuntimeError):
    pass


class ProviderUnavailable(RuntimeError):
    pass


def log(level: str, message: str) -> None:
    print(f"[{level}] {message}", flush=True)


class GitHubApi:
    def __init__(self, token: str | None, timeout: int = 30) -> None:
        self.token = (token or os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN") or "").strip()
        self.timeout = timeout

    def headers(self) -> dict[str, str]:
        headers = {
            "User-Agent": USER_AGENT,
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
        }
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        return headers

    def get_json(self, url: str, *, retries: int = 1) -> Any:
        attempt = 0
        while True:
            request = urllib.request.Request(url, headers=self.headers())
            try:
                with urllib.request.urlopen(request, timeout=self.timeout) as response:
                    raw = response.read(4 * 1024 * 1024)
                    return json.loads(raw.decode("utf-8"))
            except (json.JSONDecodeError, UnicodeDecodeError) as exc:
                raise ProviderUnavailable(f"GitHub API invalid JSON: {exc}") from exc
            except urllib.error.HTTPError as exc:
                status = exc.code
                retry_after = exc.headers.get("Retry-After") if exc.headers else None
                remaining = exc.headers.get("X-RateLimit-Remaining") if exc.headers else None
                reset = exc.headers.get("X-RateLimit-Reset") if exc.headers else None
                wait = 0.0
                if status in (403, 429):
                    if retry_after:
                        try:
                            wait = float(retry_after)
                        except ValueError:
                            wait = 0.0
                    elif remaining == "0" and reset:
                        try:
                            wait = max(0.0, float(reset) - time.time())
                        except ValueError:
                            wait = 0.0
                    if attempt < retries and 0 < wait <= 75:
                        time.sleep(wait + 1)
                        attempt += 1
                        continue
                    if not self.token:
                        raise ProviderUnavailable(f"GitHub API rate-limited/forbidden ({status})") from exc
                    raise ProviderUnavailable(f"GitHub API forbidden/rate-limited ({status}, wait={wait:.1f}s)") from exc
                if status >= 500 and attempt < retries:
                    attempt += 1
                    time.sleep(1.5 * attempt)
                    continue
                body = ""
                try:
                    body = exc.read(400).decode("utf-8", errors="replace")
                except Exception:
                    pass
                raise ProviderUnavailable(f"GitHub API HTTP {status}: {body[:200]}") from exc
            except urllib.error.URLError as exc:
                if attempt < retries:
                    attempt += 1
                    time.sleep(1.5 * attempt)
                    continue
                raise ProviderUnavailable(f"GitHub API network error: {exc.reason}") from exc

    def search_repositories(self, query: str, per_page: int = 40) -> list[dict[str, Any]]:
        params = urllib.parse.urlencode(
            {"q": query, "sort": "stars", "order": "desc", "per_page": max(1, min(100, per_page))}
        )
        data = self.get_json(f"https://api.github.com/search/repositories?{params}")
        items = data.get("items") if isinstance(data, dict) else None
        if not isinstance(items, list):
            raise ProviderUnavailable("GitHub search response missing items")
        return [item for item in items if isinstance(item, dict)]

    def resolve_commit(self, owner: str, repo: str) -> str:
        if not self.token:
            raise ProviderUnavailable("no GitHub token for API commit lookup")
        data = self.get_json(f"https://api.github.com/repos/{owner}/{repo}/commits?per_page=1")
        if isinstance(data, list) and data and isinstance(data[0], dict):
            sha = str(data[0].get("sha", ""))
            if core.SHA1_RE.match(sha):
                return sha
        raise ProviderUnavailable("GitHub commit response missing sha")

    def get_repo(self, owner: str, repo: str) -> dict[str, Any]:
        if not self.token:
            raise ProviderUnavailable("no GitHub token for API repo lookup")
        data = self.get_json(f"https://api.github.com/repos/{owner}/{repo}")
        if not isinstance(data, dict):
            raise ProviderUnavailable("GitHub repo response is not an object")
        return data

    def release_downloads(self, owner: str, repo: str) -> int | None:
        if not self.token:
            return None
        try:
            data = self.get_json(f"https://api.github.com/repos/{owner}/{repo}/releases?per_page=100")
        except Exception as exc:
            log("WARN", f"获取 {owner}/{repo} Releases 失败，跳过下载增量: {exc}")
            return None
        if not isinstance(data, list) or not data:
            return None
        total = 0
        for release in data:
            if not isinstance(release, dict):
                continue
            for asset in release.get("assets", []) or []:
                if isinstance(asset, dict):
                    count = asset.get("download_count", 0)
                    if isinstance(count, int) and not isinstance(count, bool) and count > 0:
                        total += count
        return total


def candidate_from_github_item(item: dict[str, Any], hint: str | None) -> dict[str, Any] | None:
    owner_obj = item.get("owner") if isinstance(item.get("owner"), dict) else {}
    owner = str(owner_obj.get("login") or item.get("full_name", "").split("/")[0]).strip()
    repo = str(item.get("name") or item.get("full_name", "").split("/")[-1]).strip()
    if not owner or not repo:
        return None
    license_obj = item.get("license") if isinstance(item.get("license"), dict) else {}
    spdx = license_obj.get("spdx_id")
    if spdx in (None, "", "NOASSERTION", "NONE", "OTHER"):
        spdx = None
    return {
        "owner": owner,
        "repo": repo,
        "repo_key": core.normalize_repo_key(owner, repo),
        "repo_name": repo,
        "source_repo": f"https://github.com/{owner}/{repo}",
        "description": str(item.get("description") or "").strip(),
        "stars": int(item.get("stargazers_count") or 0),
        "license": spdx,
        "default_branch": str(item.get("default_branch") or "main"),
        "pushed_at": item.get("pushed_at"),
        "updated_at": item.get("updated_at"),
        "topics": [str(t) for t in (item.get("topics") or [])],
        "size_kb": int(item.get("size") or 0),
        "archived": bool(item.get("archived")),
        "fork": bool(item.get("fork")),
        "provider": "github",
        "category_hints": [hint] if hint else [],
    }


def candidate_from_skillsmp(item: dict[str, Any], hint: str | None) -> dict[str, Any] | None:
    parsed = core.parse_github_repo_url(item.get("githubUrl"))
    if not parsed:
        return None
    owner, repo = parsed
    updated = core.parse_iso_datetime_date(item.get("updatedAt"))
    return {
        "owner": owner,
        "repo": repo,
        "repo_key": core.normalize_repo_key(owner, repo),
        "repo_name": repo,
        "source_repo": f"https://github.com/{owner}/{repo}",
        "description": str(item.get("description") or "").strip(),
        "stars": int(item.get("stars") or 0),
        "license": None,
        "default_branch": None,
        "pushed_at": updated.isoformat() if updated else None,
        "updated_at": updated.isoformat() if updated else None,
        "topics": [],
        "size_kb": 0,
        "archived": False,
        "fork": False,
        "provider": "skillsmp",
        "category_hints": [hint] if hint else [],
    }


def merge_meta(candidates: dict[str, dict[str, Any]], incoming: dict[str, Any]) -> None:
    key = incoming["repo_key"]
    existing = candidates.get(key)
    if existing is None:
        candidates[key] = incoming
        return
    stars = max(int(existing.get("stars") or 0), int(incoming.get("stars") or 0))
    existing["stars"] = stars
    if not existing.get("license") and incoming.get("license"):
        existing["license"] = incoming["license"]
    if not existing.get("description") and incoming.get("description"):
        existing["description"] = incoming["description"]
    if incoming.get("provider") == "github":
        existing["provider"] = "github"
        existing["size_kb"] = max(int(existing.get("size_kb") or 0), int(incoming.get("size_kb") or 0))
        existing["topics"] = sorted(set(existing.get("topics") or []) | set(incoming.get("topics") or []))
        existing["archived"] = bool(existing.get("archived")) and bool(incoming.get("archived"))
        existing["fork"] = bool(existing.get("fork")) and bool(incoming.get("fork"))
        if incoming.get("default_branch") and not existing.get("default_branch"):
            existing["default_branch"] = incoming["default_branch"]
        if incoming.get("pushed_at") and (not existing.get("pushed_at") or str(incoming["pushed_at"]) > str(existing["pushed_at"])):
            existing["pushed_at"] = incoming["pushed_at"]
        if incoming.get("updated_at") and (not existing.get("updated_at") or str(incoming["updated_at"]) > str(existing["updated_at"])):
            existing["updated_at"] = incoming["updated_at"]
    hints = list(existing.get("category_hints") or [])
    for hint in incoming.get("category_hints") or []:
        if hint and hint not in hints:
            hints.append(hint)
    existing["category_hints"] = hints


def skillsmp_search(query: str, limit: int = 50, page: int = 1) -> list[dict[str, Any]]:
    params = urllib.parse.urlencode({"q": query, "limit": limit, "page": page, "sortBy": "stars"})
    url = f"https://skillsmp.com/api/v1/skills/search?{params}"
    request = urllib.request.Request(url, headers={"User-Agent": f"{USER_AGENT} (Mozilla/5.0)"})
    last_error: Exception | None = None
    for attempt in range(3):
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                raw = response.read(4 * 1024 * 1024)
                data = json.loads(raw.decode("utf-8"))
            skills = data.get("data", {}).get("skills") if isinstance(data, dict) else None
            if not isinstance(skills, list):
                return []
            return [skill for skill in skills if isinstance(skill, dict)]
        except urllib.error.HTTPError as exc:
            last_error = exc
            if exc.code == 429:
                retry_after = exc.headers.get("Retry-After") if exc.headers else None
                wait = 6.0
                if retry_after:
                    try:
                        wait = min(15.0, max(2.0, float(retry_after)))
                    except ValueError:
                        pass
                time.sleep(wait * (attempt + 1))
                continue
            break
        except Exception as exc:
            last_error = exc
            time.sleep(1.5 * (attempt + 1))
    if last_error:
        raise ProviderUnavailable(f"SkillsMP query failed: {last_error}")
    return []


def discover_candidates(policy: dict[str, Any], api: GitHubApi) -> dict[str, dict[str, Any]]:
    discovered: dict[str, dict[str, Any]] = {}
    github_ok = False
    github_errors: list[str] = []
    for query in policy.get("githubQueries", []):
        q = str(query.get("q", "")).strip()
        if not q:
            continue
        hint = query.get("categoryHint")
        try:
            items = api.search_repositories(q, int(query.get("perPage", 40)))
            github_ok = True
        except ProviderUnavailable as exc:
            github_errors.append(str(exc))
            log("WARN", f"GitHub Search 不可用，切换 SkillsMP 回退: {exc}")
            break
        except Exception as exc:
            github_errors.append(str(exc))
            log("WARN", f"GitHub Search 查询失败，后续使用回退源: {exc}")
            break
        added = 0
        for item in items:
            meta = candidate_from_github_item(item, hint)
            if meta:
                merge_meta(discovered, meta)
                added += 1
        log("INFO", f"GitHub Search {q!r}: {added} 条结果，累计独立仓库 {len(discovered)}")
    target = int(policy.get("targetCount", 40))
    need_skillsmp = (not github_ok) or len(discovered) < target * 2
    if need_skillsmp:
        log("INFO", f"启用 SkillsMP 自动发现回退（当前候选 {len(discovered)}）")
        for query in policy.get("skillsmpQueries", []):
            q = str(query.get("q", "")).strip()
            if not q:
                continue
            try:
                items = skillsmp_search(q, int(query.get("limit", 50)))
            except ProviderUnavailable as exc:
                log("WARN", f"SkillsMP 查询 {q!r} 失败，跳过: {exc}")
                continue
            added = 0
            for item in items:
                meta = candidate_from_skillsmp(item, query.get("categoryHint"))
                if meta:
                    merge_meta(discovered, meta)
                    added += 1
            log("INFO", f"SkillsMP {q!r}: {added} 条结果，累计独立仓库 {len(discovered)}")
            time.sleep(0.35)
    if not discovered:
        detail = f" ({'; '.join(github_errors)})" if github_errors else ""
        raise CatalogError(f"自动发现未获得任何候选仓库{detail}")
    return discovered


def git_ls_remote_head(owner: str, repo: str) -> str:
    url = f"https://github.com/{owner}/{repo}.git"
    env = dict(os.environ)
    env["GIT_TERMINAL_PROMPT"] = "0"
    try:
        proc = subprocess.run(
            ["git", "ls-remote", url, "HEAD"],
            capture_output=True,
            text=True,
            timeout=30,
            env=env,
            check=False,
        )
    except subprocess.TimeoutExpired as exc:
        raise ProviderUnavailable(f"git ls-remote timeout for {owner}/{repo}") from exc
    if proc.returncode != 0:
        raise ProviderUnavailable(f"git ls-remote failed for {owner}/{repo}: {proc.stderr.strip()[:160]}")
    for line in proc.stdout.splitlines():
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "HEAD" and core.SHA1_RE.match(parts[0]):
            return parts[0]
    for line in proc.stdout.splitlines():
        parts = line.split()
        if len(parts) >= 2 and core.SHA1_RE.match(parts[0]):
            return parts[0]
    raise ProviderUnavailable(f"git ls-remote returned no HEAD for {owner}/{repo}")


def resolve_commit(owner: str, repo: str, api: GitHubApi, messages: list[str]) -> str:
    if api.token:
        try:
            return api.resolve_commit(owner, repo)
        except Exception as exc:
            messages.append(f"GitHub API 获取 commit 失败，回退 git ls-remote: {owner}/{repo}: {exc}")
    return git_ls_remote_head(owner, repo)


def download_archive(owner: str, repo: str, commit: str, max_bytes: int) -> bytes:
    url = f"https://github.com/{owner}/{repo}/archive/{commit}.zip"
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/zip"})
    last_error: Exception | None = None
    for attempt in range(2):
        try:
            with urllib.request.urlopen(request, timeout=90) as response:
                chunks: list[bytes] = []
                total = 0
                while True:
                    chunk = response.read(64 * 1024)
                    if not chunk:
                        break
                    total += len(chunk)
                    if total > max_bytes:
                        raise CatalogError(f"archive exceeds {max_bytes} bytes: {owner}/{repo}@{commit}")
                    chunks.append(chunk)
                return b"".join(chunks)
        except CatalogError:
            raise
        except urllib.error.HTTPError as exc:
            last_error = exc
            if exc.code in (404, 410):
                break
            if exc.code >= 500 or exc.code == 429:
                time.sleep(1.5 * (attempt + 1))
                continue
            break
        except Exception as exc:
            last_error = exc
            time.sleep(1.5 * (attempt + 1))
    raise ProviderUnavailable(f"下载归档失败 {owner}/{repo}@{commit}: {last_error}")


def choose_hint(meta: dict[str, Any]) -> str | None:
    hints = [str(h) for h in (meta.get("category_hints") or []) if h]
    for hint in hints:
        if hint != "engineering":
            return hint
    return hints[0] if hints else None


def candidate_meta_text(
    meta: dict[str, Any],
    inspection: core.ArchiveInspection,
    skills: list[str],
    previous_tags: Iterable[str] | None = None,
) -> str:
    frontmatter_text = " ".join(str(v) for v in (inspection.primary_frontmatter or {}).values())
    return " ".join(
        [
            str(meta.get("repo_name") or ""),
            str(meta.get("source_repo") or ""),
            str(meta.get("description") or ""),
            " ".join(str(t) for t in (meta.get("topics") or [])),
            " ".join(skills),
            frontmatter_text,
            " ".join(str(t) for t in (previous_tags or [])),
        ]
    )


def classify_candidate_text(
    meta: dict[str, Any],
    inspection: core.ArchiveInspection,
    skills: list[str],
    previous_tags: Iterable[str] | None = None,
) -> str:
    doc_snippets = inspection.skill_docs[0][1][:600] if inspection.skill_docs else ""
    return candidate_meta_text(meta, inspection, skills, previous_tags) + " " + doc_snippets


def build_validated_candidate(
    meta: dict[str, Any],
    data: bytes,
    commit: str,
    policy: dict[str, Any],
    today: datetime.date,
    *,
    previous_entry: dict[str, Any] | None = None,
    prior_order: int | None = None,
) -> dict[str, Any]:
    owner = str(meta["owner"])
    repo = str(meta["repo"])
    repo_name = repo
    inspection = core.inspect_archive(
        data,
        repo_name,
        scan_security=True,
        max_archive_bytes=int(policy.get("maxArchiveBytes", 32 * 1024 * 1024)),
        max_uncompressed_bytes=int(policy.get("maxUncompressedBytes", 32 * 1024 * 1024)),
        max_zip_entries=int(policy.get("maxZipEntries", 2000)),
        max_doc_bytes=int(policy.get("maxSkillDocBytes", 524288)),
        max_scan_file_bytes=int(policy.get("maxScanFileBytes", 524288)),
        max_scan_total_bytes=int(policy.get("maxScanTotalBytes", 8388608)),
    )
    if inspection.errors:
        raise CatalogError("归档检查失败: " + "；".join(inspection.errors[:4]))
    if inspection.security_findings:
        first = inspection.security_findings[0]
        more = f" 等 {len(inspection.security_findings)} 处" if len(inspection.security_findings) > 1 else ""
        raise CatalogError(
            f"高危内容扫描拒绝 {first.get('rule')}（{first.get('path')}:{first.get('line')}）{more}"
        )
    if not inspection.skills:
        raise CatalogError("归档未提取到技能目录")
    previous_license = previous_entry.get("license") if previous_entry else None
    license_id = core.choose_license(meta.get("license"), inspection, previous_license)
    if license_id not in core.ALLOWED_LICENSES:
        detected = inspection.license or meta.get("license") or "未识别"
        raise CatalogError(f"许可证不在白名单或无法识别: {detected!r}")

    previous_tags = previous_entry.get("tags") if previous_entry else None
    meta_text = candidate_meta_text(meta, inspection, inspection.skills, previous_tags)
    category_id = core.classify_category(
        classify_candidate_text(meta, inspection, inspection.skills, previous_tags),
        policy,
        previous_tags=previous_tags,
        hint=choose_hint(meta),
    )
    category = core.category_by_id(policy, category_id)
    if previous_entry:
        name = str(previous_entry.get("name") or "").strip() or core.build_entry_text(
            repo_name, inspection, category, str(meta.get("description") or "")
        )[0]
        description = str(previous_entry.get("description") or "").strip() or core.build_entry_text(
            repo_name, inspection, category, str(meta.get("description") or "")
        )[1]
        tags = core.derive_tags(
            meta_text,
            policy,
            category_id,
            previous_tags=previous_tags,
        )
        icon = str(previous_entry.get("icon") or category.get("icon") or "package")
        author = str(previous_entry.get("author") or owner)
        source_repo = str(previous_entry.get("sourceRepo") or meta.get("source_repo") or f"https://github.com/{owner}/{repo}").rstrip("/")
        entry_id = str(previous_entry.get("id") or core.make_repo_id(owner, repo))
        old_commit = str(previous_entry.get("commit") or "")
        changed_commit = bool(old_commit and old_commit != commit)
        updated_at = today.isoformat() if changed_commit else (
            str(previous_entry.get("updatedAt") or today.isoformat())
        )
        old_version = previous_entry.get("version")
        version = (
            core.bump_patch_version(old_version, str(policy.get("defaultVersion", "1.0.0")))
            if changed_commit
            else (str(old_version) if isinstance(old_version, str) and core.SEMVER_RE.match(old_version) else str(policy.get("defaultVersion", "1.0.0")))
        )
        try:
            previous_stars = max(0, int(previous_entry.get("stars", 0) or 0))
        except (TypeError, ValueError):
            previous_stars = 0
        incoming_stars = int(meta.get("stars") or 0)
        stars = incoming_stars if incoming_stars > 0 else previous_stars
    else:
        name, description = core.build_entry_text(
            repo_name, inspection, category, str(meta.get("description") or "")
        )
        tags = core.derive_tags(
            meta_text,
            policy,
            category_id,
        )
        icon = str(category.get("icon") or "package")
        author = owner
        source_repo = str(meta.get("source_repo") or f"https://github.com/{owner}/{repo}").rstrip("/")
        entry_id = core.make_repo_id(owner, repo)
        updated_at = today.isoformat()
        version = str(policy.get("defaultVersion", "1.0.0"))
        stars = max(0, int(meta.get("stars") or 0))

    download_url = f"{source_repo}/archive/{commit}.zip"
    entry = {
        "id": entry_id,
        "name": name,
        "description": description,
        "author": author,
        "license": license_id,
        "sourceRepo": source_repo,
        "commit": commit,
        "downloadUrl": download_url,
        "sha256": core.sha256_hex(data),
        "sizeBytes": len(data),
        "version": version,
        "tags": tags,
        "skills": inspection.skills,
        "skillCount": len(inspection.skills),
        "stars": stars,
        "icon": icon,
        "updatedAt": updated_at,
    }
    return {
        "id": entry_id,
        "entry": entry,
        "repo_key": core.normalize_repo_key(owner, repo),
        "repo_name": repo,
        "owner": owner,
        "repo": repo,
        "source_repo": source_repo,
        "description": str(meta.get("description") or inspection.description or ""),
        "stars": stars,
        "pushed_at": meta.get("pushed_at") or meta.get("updated_at") or updated_at,
        "updated_at": meta.get("updated_at") or meta.get("pushed_at") or updated_at,
        "category": category_id,
        "category_hint": choose_hint(meta),
        "skills": inspection.skills,
        "skill_count": len(inspection.skills),
        "doc_chars": inspection.doc_chars,
        "multi_skill": len(inspection.skills) > 1,
        "license_ok": True,
        "security_ok": True,
        "prior": previous_entry is not None,
        "prior_order": prior_order if prior_order is not None else 10**9,
        "meta": meta,
    }


def validate_new_meta(
    meta: dict[str, Any], policy: dict[str, Any], api: GitHubApi, today: datetime.date
) -> tuple[dict[str, Any] | None, list[str]]:
    messages: list[str] = []
    owner = str(meta["owner"])
    repo = str(meta["repo"])
    try:
        commit = resolve_commit(owner, repo, api, messages)
        data = download_archive(owner, repo, commit, int(policy.get("maxArchiveBytes", 32 * 1024 * 1024)))
        candidate = build_validated_candidate(meta, data, commit, policy, today)
        return candidate, messages
    except Exception as exc:
        messages.append(f"跳过 {owner}/{repo}: {exc}")
        return None, messages


def process_previous_entry(
    previous_entry: dict[str, Any],
    order: int,
    discovered_map: dict[str, dict[str, Any]],
    policy: dict[str, Any],
    api: GitHubApi,
    today: datetime.date,
    refresh_upstream: bool,
) -> tuple[dict[str, Any] | None, list[str]]:
    messages: list[str] = []
    parsed = core.parse_github_repo_url(previous_entry.get("sourceRepo"))
    if not parsed:
        return None, [f"上一轮条目 {previous_entry.get('id')} sourceRepo 非法，已舍弃"]
    owner, repo = parsed
    key = core.normalize_repo_key(owner, repo)
    meta = dict(discovered_map.get(key) or {})
    meta.setdefault("owner", owner)
    meta.setdefault("repo", repo)
    meta.setdefault("repo_key", key)
    meta.setdefault("repo_name", repo)
    meta.setdefault("source_repo", str(previous_entry.get("sourceRepo") or f"https://github.com/{owner}/{repo}").rstrip("/"))
    meta.setdefault("description", str(previous_entry.get("description") or ""))
    meta.setdefault("stars", int(previous_entry.get("stars", 0) or 0))
    meta.setdefault("license", previous_entry.get("license"))
    meta.setdefault("pushed_at", previous_entry.get("updatedAt"))
    meta.setdefault("updated_at", previous_entry.get("updatedAt"))
    meta.setdefault("topics", [])
    meta.setdefault("size_kb", 0)
    meta.setdefault("category_hints", [])
    meta.setdefault("provider", "previous")
    meta["stars"] = max(int(meta.get("stars") or 0), int(previous_entry.get("stars", 0) or 0))
    if api.token and (key not in discovered_map):
        try:
            repo_data = api.get_repo(owner, repo)
            refreshed = candidate_from_github_item(repo_data, choose_hint(meta))
            if refreshed:
                if not meta.get("description"):
                    meta["description"] = refreshed.get("description") or ""
                if refreshed.get("stars"):
                    meta["stars"] = max(int(meta.get("stars") or 0), int(refreshed["stars"]))
                if refreshed.get("pushed_at"):
                    meta["pushed_at"] = refreshed["pushed_at"]
                if refreshed.get("updated_at"):
                    meta["updated_at"] = refreshed["updated_at"]
                if refreshed.get("license") and not meta.get("license"):
                    meta["license"] = refreshed["license"]
                if refreshed.get("topics"):
                    meta["topics"] = refreshed["topics"]
        except Exception as exc:
            messages.append(f"更新仓库元数据失败 {owner}/{repo}: {exc}")

    old_commit = str(previous_entry.get("commit") or "")
    if not core.SHA1_RE.match(old_commit):
        return None, [f"上一轮条目 {previous_entry.get('id')} commit 非法，已舍弃"]

    old_inspection: core.ArchiveInspection | None = None
    old_data: bytes | None = None
    old_verification_unknown = False
    try:
        old_data = download_archive(owner, repo, old_commit, int(policy.get("maxArchiveBytes", 32 * 1024 * 1024)))
        actual_sha = core.sha256_hex(old_data)
        if actual_sha != str(previous_entry.get("sha256") or ""):
            return None, [f"{previous_entry.get('id')} 旧归档 SHA-256 不匹配，已舍弃"]
        old_inspection = core.inspect_archive(
            old_data,
            repo,
            scan_security=True,
            max_archive_bytes=int(policy.get("maxArchiveBytes", 32 * 1024 * 1024)),
            max_uncompressed_bytes=int(policy.get("maxUncompressedBytes", 32 * 1024 * 1024)),
            max_zip_entries=int(policy.get("maxZipEntries", 2000)),
            max_doc_bytes=int(policy.get("maxSkillDocBytes", 524288)),
            max_scan_file_bytes=int(policy.get("maxScanFileBytes", 524288)),
            max_scan_total_bytes=int(policy.get("maxScanTotalBytes", 8388608)),
        )
        if old_inspection.errors:
            return None, [f"{previous_entry.get('id')} 旧归档不合规: {'；'.join(old_inspection.errors[:3])}"]
        if old_inspection.security_findings:
            first = old_inspection.security_findings[0]
            return None, [
                f"{previous_entry.get('id')} 旧归档命中高危模式 {first.get('rule')}（{first.get('path')}:{first.get('line')}）"
            ]
        if core.choose_license(meta.get("license"), old_inspection, previous_entry.get("license")) is None:
            return None, [f"{previous_entry.get('id')} 旧归档许可证不在白名单"]
    except CatalogError:
        raise
    except Exception as exc:
        old_verification_unknown = True
        messages.append(f"WARN 旧条目 {previous_entry.get('id')} 归档暂时无法下载校验，保留原条目: {exc}")

    if refresh_upstream:
        try:
            head_commit = resolve_commit(owner, repo, api, messages)
        except Exception as exc:
            messages.append(f"WARN {owner}/{repo} 无法解析最新 HEAD，保留旧条目: {exc}")
            head_commit = old_commit
        if head_commit != old_commit:
            try:
                new_data = download_archive(
                    owner, repo, head_commit, int(policy.get("maxArchiveBytes", 32 * 1024 * 1024))
                )
                candidate = build_validated_candidate(
                    meta, new_data, head_commit, policy, today,
                    previous_entry=previous_entry, prior_order=order,
                )
                candidate.setdefault("meta", meta)["refreshed_from"] = old_commit
                messages.append(f"INFO {owner}/{repo} 上游已更新 {old_commit[:12]} -> {head_commit[:12]}")
                return candidate, messages
            except Exception as exc:
                messages.append(f"WARN {owner}/{repo} 新 HEAD {head_commit[:12]} 校验失败，保留旧条目: {exc}")

    if old_data is not None and old_inspection is not None:
        candidate = build_validated_candidate(
            meta, old_data, old_commit, policy, today,
            previous_entry=previous_entry, prior_order=order,
        )
        return candidate, messages

    # 旧归档暂时取不到时保留已存在的合法条目，避免一次网络抖动清空目录。
    candidate = candidate_from_stored_previous(previous_entry, meta, policy, today, order)
    return candidate, messages


def candidate_from_stored_previous(
    entry: dict[str, Any],
    meta: dict[str, Any],
    policy: dict[str, Any],
    today: datetime.date,
    order: int,
) -> dict[str, Any]:
    text = " ".join(
        [
            str(entry.get("name") or ""),
            str(entry.get("description") or ""),
            str(meta.get("description") or ""),
            " ".join(str(t) for t in (entry.get("tags") or [])),
            " ".join(str(s) for s in (entry.get("skills") or [])),
        ]
    )
    category_id = core.classify_category(text, policy, previous_tags=entry.get("tags"), hint=choose_hint(meta))
    tags = core.derive_tags(text, policy, category_id, previous_tags=entry.get("tags"))
    normalized = dict(entry)
    normalized["tags"] = tags
    normalized["license"] = str(entry.get("license") or "")
    normalized["skills"] = [str(s) for s in (entry.get("skills") or [])]
    normalized["skillCount"] = len(normalized["skills"])
    if not normalized.get("updatedAt"):
        normalized["updatedAt"] = today.isoformat()
    if not normalized.get("version"):
        normalized["version"] = str(policy.get("defaultVersion", "1.0.0"))
    stars = max(0, int(entry.get("stars", 0) or 0))
    normalized["stars"] = stars
    return {
        "id": str(normalized.get("id")),
        "entry": normalized,
        "repo_key": core.normalize_repo_key(*core.parse_github_repo_url(normalized.get("sourceRepo"))),
        "repo_name": str(core.parse_github_repo_url(normalized.get("sourceRepo"))[1]),
        "owner": str(core.parse_github_repo_url(normalized.get("sourceRepo"))[0]),
        "repo": str(core.parse_github_repo_url(normalized.get("sourceRepo"))[1]),
        "source_repo": str(normalized.get("sourceRepo")),
        "description": str(meta.get("description") or normalized.get("description") or ""),
        "stars": stars,
        "pushed_at": meta.get("pushed_at") or normalized.get("updatedAt"),
        "updated_at": meta.get("updated_at") or normalized.get("updatedAt"),
        "category": category_id,
        "category_hint": choose_hint(meta),
        "skills": normalized["skills"],
        "skill_count": len(normalized["skills"]),
        "doc_chars": 400,
        "multi_skill": len(normalized["skills"]) > 1,
        "license_ok": normalized.get("license") in core.ALLOWED_LICENSES,
        "security_ok": True,
        "prior": True,
        "prior_order": order,
        "meta": meta,
    }


def filter_discovered(meta: dict[str, Any], policy: dict[str, Any]) -> bool:
    if int(meta.get("stars") or 0) < int(policy.get("minStars", 0)):
        return False
    if meta.get("archived") or meta.get("fork"):
        return False
    size_kb = int(meta.get("size_kb") or 0)
    max_size = int(policy.get("maxRepoSizeKb", 0))
    if size_kb and max_size and size_kb > max_size:
        return False
    lic = meta.get("license")
    if lic and lic not in core.ALLOWED_LICENSES:
        return False
    return True


def order_for_validation(candidates: list[dict[str, Any]], policy: dict[str, Any]) -> list[dict[str, Any]]:
    categories = [str(c.get("id")) for c in policy.get("categories", [])]
    buckets: dict[str, list[dict[str, Any]]] = {cid: [] for cid in categories}
    for meta in candidates:
        hint = choose_hint(meta) or "engineering"
        buckets.setdefault(hint, []).append(meta)
    for bucket in buckets.values():
        bucket.sort(key=lambda meta: (-int(meta.get("stars") or 0), str(meta.get("repo_key"))))
    ordered: list[dict[str, Any]] = []
    keys = list(buckets.keys())
    while True:
        progressed = False
        for key in keys:
            bucket = buckets.get(key) or []
            if bucket:
                ordered.append(bucket.pop(0))
                progressed = True
        if not progressed:
            break
    return ordered


def fetch_release_metadata(candidates: list[dict[str, Any]], api: GitHubApi) -> None:
    if not api.token:
        return
    seen: dict[str, int | None] = {}

    def load(cand: dict[str, Any]) -> tuple[str, int | None]:
        key = str(cand["repo_key"])
        if key in seen:
            return key, seen[key]
        try:
            value = api.release_downloads(str(cand["owner"]), str(cand["repo"]))
        except Exception:
            value = None
        return key, value

    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        for key, value in pool.map(load, candidates):
            seen[key] = value
    for cand in candidates:
        cand["meta"]["release_downloads"] = seen.get(str(cand["repo_key"]))


def previous_catalog_is_recent(
    previous_registry: dict[str, Any] | None,
    previous_trends: dict[str, Any] | None,
    today: datetime.date,
    policy: dict[str, Any],
) -> bool:
    days = int(policy.get("priorRetentionDays", 30))
    candidates: list[datetime.date | None] = []
    if isinstance(previous_registry, dict):
        candidates.append(core.parse_iso_date(previous_registry.get("updatedAt")))
    if isinstance(previous_trends, dict):
        selection = previous_trends.get("selection") if isinstance(previous_trends.get("selection"), dict) else {}
        candidates.append(core.parse_iso_date(selection.get("date")))
    for value in candidates:
        if value is not None and 0 <= (today - value).days <= days:
            return True
    return False


def score_with_trends(
    candidate: dict[str, Any],
    previous_trends: dict[str, Any] | None,
    today: datetime.date,
    policy: dict[str, Any],
) -> tuple[float, int | None, int | None]:
    key = str(candidate["repo_key"])
    record = None
    if isinstance(previous_trends, dict) and isinstance(previous_trends.get("repos"), dict):
        record = previous_trends["repos"].get(key)
    snapshots: list[dict[str, Any]] = []
    if isinstance(record, dict):
        snapshots = [snap for snap in record.get("snapshots", []) if isinstance(snap, dict)]
    meta = candidate.get("meta") or {}
    downloads = meta.get("release_downloads")
    current = {
        "date": today.isoformat(),
        "stars": int(candidate.get("stars") or 0),
        "releaseDownloadsAvailable": isinstance(downloads, int) and not isinstance(downloads, bool) and downloads >= 0,
    }
    if current["releaseDownloadsAvailable"]:
        current["releaseDownloads"] = int(downloads)
    combined = [snap for snap in snapshots if snap.get("date") != today.isoformat()] + [current]
    star_delta_result = core.weekly_delta(combined, today, "stars")
    downloads_delta_result = core.weekly_delta(combined, today, "releaseDownloads", "releaseDownloadsAvailable")
    star_delta = star_delta_result[0] if star_delta_result else None
    downloads_delta = downloads_delta_result[0] if downloads_delta_result else None
    score_input = {
        "stars": candidate.get("stars"),
        "pushed_at": candidate.get("pushed_at"),
        "updated_at": candidate.get("updated_at"),
        "description": candidate.get("description"),
        "license_ok": candidate.get("license_ok"),
        "skill_count": candidate.get("skill_count"),
        "doc_chars": candidate.get("doc_chars"),
        "multi_skill": candidate.get("multi_skill"),
        "security_ok": candidate.get("security_ok"),
    }
    score = core.score_candidate(score_input, policy, today, star_delta, downloads_delta)
    return score, star_delta, downloads_delta


def ensure_unique_ids(candidates: list[dict[str, Any]]) -> None:
    seen: set[str] = set()
    for cand in sorted(candidates, key=lambda c: (0 if c.get("prior") else 1, int(c.get("prior_order", 10**9)), str(c.get("id")))):
        base = str(cand["id"])
        candidate_id = base
        suffix = 2
        while candidate_id in seen:
            candidate_id = f"{base}-{suffix}"
            suffix += 1
        if candidate_id != base:
            cand["id"] = candidate_id
            cand["entry"]["id"] = candidate_id
        seen.add(candidate_id)


def load_optional_json(path: Path, label: str) -> dict[str, Any] | None:
    if not path.is_file():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        raise CatalogError(f"{label} 不是合法 JSON: {exc}") from exc
    if not isinstance(data, dict):
        raise CatalogError(f"{label} 顶层必须是对象")
    return data


def validate_generated_registry(registry_doc: dict[str, Any]) -> None:
    with tempfile.TemporaryDirectory(prefix="skill-registry-validate-") as tempdir:
        temp_path = Path(tempdir) / "skills-registry.json"
        temp_path.write_text(json.dumps(registry_doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        proc = subprocess.run(
            [sys.executable, str(CHECKER), "--registry", str(temp_path)],
            capture_output=True,
            text=True,
            check=False,
        )
        if proc.returncode != 0:
            output = (proc.stdout + proc.stderr).strip()
            raise CatalogError(f"生成结果未通过 check_skills_registry.py:\n{output}")


def validate_hot_and_trends(
    registry_doc: dict[str, Any],
    hot_doc: dict[str, Any],
    trends_doc: dict[str, Any],
    policy: dict[str, Any],
    today: datetime.date,
) -> None:
    registry_ids = {str(e.get("id")) for e in registry_doc.get("skills", []) if isinstance(e, dict)}
    entries_by_id = {str(e.get("id")): e for e in registry_doc.get("skills", []) if isinstance(e, dict)}
    hot_skills = hot_doc.get("skills")
    if not isinstance(hot_skills, list):
        raise CatalogError("skills-hot.json skills 必须是数组")
    if len(hot_skills) > int(policy.get("hot", {}).get("maxEntries", 20)):
        raise CatalogError("skills-hot.json 超过最大条目数")
    for item in hot_skills:
        if not isinstance(item, dict):
            raise CatalogError("skills-hot.json 条目必须是对象")
        eid = str(item.get("id"))
        if eid not in registry_ids:
            raise CatalogError(f"skills-hot.json 条目不在 registry: {eid}")
        base = entries_by_id[eid]
        for field in ("sourceRepo", "commit", "sha256", "downloadUrl"):
            if item.get(field) != base.get(field):
                raise CatalogError(f"skills-hot.json 条目 {eid} 的 {field} 与 registry 不一致")
        if not isinstance(item.get("hotScore"), (int, float)) or isinstance(item.get("hotScore"), bool):
            raise CatalogError(f"skills-hot.json 条目 {eid} hotScore 非数字")
        until = core.parse_iso_date(item.get("hotUntil"))
        if not until or until < today:
            raise CatalogError(f"skills-hot.json 条目 {eid} hotUntil 无效或已过期")
    repos = trends_doc.get("repos")
    if not isinstance(repos, dict):
        raise CatalogError("skills-trends.json repos 必须是对象")
    for key, record in repos.items():
        if not isinstance(record, dict) or not isinstance(record.get("snapshots"), list):
            raise CatalogError(f"skills-trends.json 仓库记录非法: {key}")
        if not isinstance(record.get("baseline"), dict):
            raise CatalogError(f"skills-trends.json 缺少 baseline: {key}")


def write_outputs_atomic(out_dir: Path, files: dict[str, dict[str, Any]]) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    staged: list[tuple[Path, Path]] = []
    try:
        for name, value in files.items():
            text = json.dumps(value, ensure_ascii=False, indent=2) + "\n"
            fd, tmp_name = tempfile.mkstemp(prefix=f".{name}.", suffix=".tmp", dir=str(out_dir))
            tmp_path = Path(tmp_name)
            with os.fdopen(fd, "w", encoding="utf-8") as handle:
                handle.write(text)
                handle.flush()
                os.fsync(handle.fileno())
            staged.append((tmp_path, out_dir / name))
        for tmp_path, target in staged:
            os.replace(tmp_path, target)
    except Exception:
        for tmp_path, _ in staged:
            try:
                tmp_path.unlink()
            except OSError:
                pass
        raise


def run_pipeline(args: argparse.Namespace) -> int:
    policy_path = Path(args.policy).resolve()
    policy = core.load_policy(policy_path)
    today = core.parse_iso_date(args.today) if args.today else datetime.datetime.now(datetime.timezone.utc).date()
    if today is None:
        raise CatalogError(f"--today 非法: {args.today!r}")
    api = GitHubApi(args.token)
    previous_dir = Path(args.previous_dir).resolve() if args.previous_dir else None
    out_dir = Path(args.out_dir).resolve() if args.out_dir else ROOT
    previous_registry = (
        load_optional_json(previous_dir / "skills-registry.json", "上一轮 skills-registry.json")
        if previous_dir else None
    )
    previous_hot = (
        load_optional_json(previous_dir / "skills-hot.json", "上一轮 skills-hot.json")
        if previous_dir else None
    )
    previous_trends = (
        load_optional_json(previous_dir / "skills-trends.json", "上一轮 skills-trends.json")
        if previous_dir else None
    )

    log("INFO", f"开始自动刷新技能目录（today={today}, refresh_upstream={args.refresh_upstream}, token={'yes' if api.token else 'no'}）")
    discovered_map = discover_candidates(policy, api)
    log("INFO", f"自动发现候选仓库 {len(discovered_map)} 个")

    previous_entries = previous_registry.get("skills", []) if isinstance(previous_registry, dict) else []
    if not isinstance(previous_entries, list):
        raise CatalogError("上一轮 skills 不是数组")
    previous_entries = [entry for entry in previous_entries if isinstance(entry, dict)]
    prior_candidates: list[dict[str, Any]] = []
    failure_records: list[str] = []
    if previous_entries:
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            futures = [
                pool.submit(
                    process_previous_entry, entry, index, discovered_map, policy, api, today, True
                )
                if args.refresh_upstream
                else pool.submit(
                    process_previous_entry, entry, index, discovered_map, policy, api, today, False
                )
                for index, entry in enumerate(previous_entries)
            ]
            for index, future in enumerate(futures):
                try:
                    candidate, messages = future.result()
                except Exception as exc:
                    candidate, messages = None, [f"上一轮条目 {previous_entries[index].get('id')} 处理异常: {exc}"]
                for message in messages:
                    if message.startswith("WARN"):
                        log("WARN", message.removeprefix("WARN ").strip())
                    elif message.startswith("INFO"):
                        log("INFO", message.removeprefix("INFO ").strip())
                    else:
                        log("WARN", message)
                        failure_records.append(message)
                if candidate:
                    prior_candidates.append(candidate)
    log("INFO", f"上一轮候选保留 {len(prior_candidates)}/{len(previous_entries)}")

    prior_repo_keys = {str(c["repo_key"]) for c in prior_candidates}
    previous_all_keys = {
        key
        for entry in previous_entries
        for key in [core.repo_key_from_entry(entry)]
        if key
    }
    new_available = [
        meta for key, meta in discovered_map.items()
        if key not in previous_all_keys and key not in prior_repo_keys and filter_discovered(meta, policy)
    ]
    log("INFO", f"待验证新候选（过滤后）{len(new_available)} 个")
    new_candidates: list[dict[str, Any]] = []
    target = int(policy.get("targetCount", 40))
    needed_valid = max(0, target + 8 - len(prior_candidates))
    ordered = order_for_validation(new_available, policy)
    attempts = 0
    max_attempts = max(120, target * 3)
    batch_size = 8
    for start in range(0, len(ordered), batch_size):
        if len(new_candidates) >= needed_valid or attempts >= max_attempts:
            break
        batch = ordered[start : start + batch_size]
        if attempts + len(batch) > max_attempts:
            batch = batch[: max_attempts - attempts]
        if not batch:
            break
        attempts += len(batch)
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            futures = [pool.submit(validate_new_meta, meta, policy, api, today) for meta in batch]
            for future in futures:
                candidate, messages = future.result()
                for message in messages:
                    log("WARN", message)
                    if not message.startswith(("GitHub API 获取 commit 失败，回退 git ls-remote",)):
                        failure_records.append(message)
                if candidate:
                    new_candidates.append(candidate)
        log("INFO", f"新候选验证进度：有效 {len(new_candidates)}/{needed_valid}，已尝试 {attempts} 个仓库")
    log("INFO", f"新候选验证完成：有效 {len(new_candidates)} 个，失败/跳过 {len(failure_records)} 条")

    candidates = prior_candidates + new_candidates
    if len(candidates) < int(policy.get("minCount", 38)):
        raise CatalogError(
            f"有效候选不足：{len(candidates)} < {policy.get('minCount', 38)}"
            + (f"；失败样例: {'; '.join(failure_records[:5])}" if failure_records else "")
        )
    ensure_unique_ids(candidates)
    fetch_release_metadata(candidates, api)
    for candidate in candidates:
        score, star_delta, downloads_delta = score_with_trends(candidate, previous_trends, today, policy)
        candidate["score"] = score
        candidate["star_delta_7d"] = star_delta
        candidate["downloads_delta_7d"] = downloads_delta

    previous_ids = [str(entry.get("id")) for entry in previous_entries if entry.get("id")]
    retain_previous = previous_catalog_is_recent(previous_registry, previous_trends, today, policy)
    selection_previous_ids = previous_ids if retain_previous else []
    selected = core.select_catalog(
        candidates,
        policy,
        previous_ids=selection_previous_ids,
        retain_previous=retain_previous,
    )
    if len(selected) < int(policy.get("minCount", 38)):
        raise CatalogError(f"配额筛选后条目不足：{len(selected)} < {policy.get('minCount', 38)}")

    entries = [dict(cand["entry"]) for cand in selected]
    selected_ids = [str(entry.get("id")) for entry in entries]
    previous_top_date = previous_registry.get("updatedAt") if isinstance(previous_registry, dict) else None
    top_version = previous_registry.get("version") if isinstance(previous_registry, dict) else 1
    if not isinstance(top_version, int) or top_version <= 0:
        top_version = 1
    entries_unchanged = (
        isinstance(previous_registry, dict)
        and isinstance(previous_registry.get("skills"), list)
        and previous_registry.get("skills") == entries
    )
    top_updated = previous_top_date if entries_unchanged and core.parse_iso_date(previous_top_date) else today.isoformat()
    registry_doc = {"version": top_version, "updatedAt": top_updated, "skills": entries}

    metadata_by_repo: dict[str, dict[str, Any]] = {}
    for cand in selected:
        meta = cand.get("meta") or {}
        metadata_by_repo[str(cand["repo_key"])] = {
            "pushed_at": cand.get("pushed_at") or meta.get("pushed_at"),
            "updated_at": cand.get("updated_at") or meta.get("updated_at"),
            "release_downloads": meta.get("release_downloads"),
        }
    trends_doc = core.update_trends(
        previous_trends, entries, metadata_by_repo, today, policy, selected_ids=selected_ids
    )
    hot_doc = core.compute_hot_catalog(previous_hot, entries, trends_doc, today, policy)

    validate_generated_registry(registry_doc)
    validate_hot_and_trends(registry_doc, hot_doc, trends_doc, policy, today)
    write_outputs_atomic(
        out_dir,
        {
            "skills-registry.json": registry_doc,
            "skills-hot.json": hot_doc,
            "skills-trends.json": trends_doc,
        },
    )

    category_counts = Counter(str(cand.get("category")) for cand in selected)
    prior_selected_count = sum(1 for cand in selected if cand.get("prior"))
    source_counts = Counter(str((cand.get("meta") or {}).get("provider") or "previous") for cand in selected)
    log("INFO", f"已写入 {out_dir}: 精选 {len(entries)} 条，上一轮保留 {prior_selected_count} 条，热门 {len(hot_doc.get('skills', []))} 条")
    log("INFO", "分类分布: " + "，".join(f"{cid}={category_counts.get(cid, 0)}" for cid in [c.get('id') for c in policy.get('categories', [])]))
    log("INFO", "来源分布: " + "，".join(f"{k}={v}" for k, v in sorted(source_counts.items())))
    if failure_records:
        log("WARN", f"本轮记录到 {len(failure_records)} 条失败/跳过（未写入产物）")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="自动刷新技能市场精选/热门目录")
    parser.add_argument("--token", default=None, help="GitHub token（默认读 GITHUB_TOKEN/GH_TOKEN）")
    parser.add_argument("--previous-dir", default=None, help="上一轮 skills-data 文件所在目录")
    parser.add_argument("--out-dir", default=None, help="输出目录（默认仓库根）")
    parser.add_argument("--refresh-upstream", action="store_true", help="检查已有仓库默认分支 HEAD 并刷新固定 commit")
    parser.add_argument("--policy", default=str(DEFAULT_POLICY), help="策略配置文件路径")
    parser.add_argument("--today", default=None, help="覆盖当天日期 YYYY-MM-DD（测试/重放用）")
    args = parser.parse_args()
    try:
        return run_pipeline(args)
    except CatalogError as exc:
        log("FAIL", str(exc))
        return 1


if __name__ == "__main__":
    sys.exit(main())
