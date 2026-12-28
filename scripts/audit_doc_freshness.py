#!/usr/bin/env python3
"""核对文档与 GitHub 页面的时效性（本地可离线部分）。

用途：定期核对（或定时任务）时先跑本脚本，快速找出**可机器判定**的过时项；
在线部分（GitHub 仓库 README / Releases / Pages 实际页面）由人工或代理继续抓取核对。

检查项：
1. README / README.en 权限健康项数与源码 PermissionHealthProbe.probeAll() 是否一致；
2. README / docs-site 中已废弃的 UI 描述（如「技能页顶部」切换技能市场）；
3. 本地 文档/ 三个状态文档（README-先读我 / AiGo接手说明 / AiGo开发文档）的顶部状态
   是否包含最新 CHANGELOG 版本号（缺 文档/ 时跳过，适合本机运行）；
4. 本地 文档/AiGo功能移植清单.md 的 manifest 哈希是否与 scripts/migration_manifest.py 一致。

退出码：0 = 未发现过时项；1 = 发现待更新项（输出清单）。
"""
from __future__ import annotations

import hashlib
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS_DIR = ROOT.parent / "文档"
DOCS_SITE = ROOT / "docs-site" / "docs"
ARCHIVE = ROOT.parent / "安装包"


def git(*args: str) -> str:
    r = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True)
    return r.stdout.strip()


def permission_health_count() -> int:
    source = (ROOT / "app/src/main/java/com/aicode/feature/settings/presentation/PermissionHealthProbe.kt").read_text(encoding="utf-8")
    m = re.search(r"suspend fun probeAll\(\): List<Item> = listOf\((.*?)\n\s*\)", source, re.S)
    if not m:
        return -1
    return len(re.findall(r"\w+\(\)", m.group(1)))


def latest_changelog() -> tuple[str, str]:
    text = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
    m = re.search(r"^##\s+(v[\d.]+(?:-[\w.]+)?)\s+—\s+(\d{4}-\d{2}-\d{2})", text, re.M)
    return (m.group(1), m.group(2)) if m else ("?", "?")


def main() -> int:
    problems: list[str] = []
    head = git("rev-parse", "--short", "HEAD")
    count = git("rev-list", "--count", "HEAD")
    version, date = latest_changelog()
    ph_count = permission_health_count()

    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    readme_en = (ROOT / "README.en.md").read_text(encoding="utf-8")

    # 1. 权限健康项数
    m = re.search(r"权限健康自检[^\n]*?(\d+)\s*项", readme)
    if ph_count > 0 and m and int(m.group(1)) != ph_count:
        problems.append(f"README.md 权限健康写 {m.group(1)} 项，源码实际 {ph_count} 项")
    m_en = re.search(r"Permission health check[^\n]*?the (\d+) permission", readme_en)
    if ph_count > 0 and m_en and int(m_en.group(1)) != ph_count:
        problems.append(f"README.en.md 权限健康写 {m_en.group(1)} 项，源码实际 {ph_count} 项")

    # 1b. 仅开发者/需外部脚本的功能不得列入 README 普通特性
    if "安装后自动续跑" in readme:
        problems.append("README.md 仍把「安装后自动续跑」（需外部检查点/Root watcher）列为普通特性，应删除或移至开发者说明")
    if "Auto-resume after install" in readme_en:
        problems.append("README.en.md 仍把 Auto-resume after install 列为普通特性，应删除或移至开发者说明")

    # 2. 已废弃 UI 描述
    for path in [ROOT / "README.md", ROOT / "README.en.md", *DOCS_SITE.rglob("*.md")]:
        text = path.read_text(encoding="utf-8", errors="replace")
        if "技能页顶部可切" in text or "技能页顶部分类场景包市场" in text:
            problems.append(f"{path.relative_to(ROOT)} 仍写「技能页顶部」切换技能市场（现为底部悬浮页签）")

    # 3. 本地状态文档的当前 HEAD
    if DOCS_DIR.is_dir():
        for name in ("README-先读我.md", "AiGo接手说明.md", "AiGo开发文档.md"):
            p = DOCS_DIR / name
            if not p.is_file():
                continue
            head_zone = "\n".join(p.read_text(encoding="utf-8").splitlines()[:60])
            if version not in head_zone:
                problems.append(f"文档/{name} 顶部状态未包含最新版本 {version}（疑似过时）")
        # 4. 移植清单哈希
        manifest = ROOT / "scripts" / "migration_manifest.py"
        doc = DOCS_DIR / "AiGo功能移植清单.md"
        if manifest.is_file() and doc.is_file():
            expected = hashlib.sha256(manifest.read_bytes()).hexdigest()
            body = doc.read_text(encoding="utf-8")
            m_hash = re.search(r"migration-manifest-sha256:\s*([0-9a-f]{64})", body)
            if not m_hash or m_hash.group(1) != expected:
                problems.append("文档/AiGo功能移植清单.md 与 scripts/migration_manifest.py 哈希不一致，需重跑 scripts/gen_migration_doc.py")

    print(f"当前基线：HEAD={head} count={count} 最新 CHANGELOG={version}（{date}） 权限健康项={ph_count}")
    if ARCHIVE.is_dir():
        apks = sorted(p.name for p in ARCHIVE.glob("*.apk"))
        print(f"安装包归档（{len(apks)}）：" + "、".join(apks))
    print("在线检查提示：另需核对 GitHub 仓库首页 README、Releases 最新/正文、GitHub Pages 实际页面与 docs-deploy 工作流最新结果。")
    if problems:
        print(f"[FAIL] 发现 {len(problems)} 处待更新：")
        for x in problems:
            print(f"  - {x}")
        return 1
    print("[PASS] 本地可机器判定的文档时效项均通过")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
