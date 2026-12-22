#!/usr/bin/env python3
"""文档事实门禁：把「文档与代码事实漂移」变成可机器判定的检查。

为什么需要（2026-12-16 实测）：
  docs-site 使用手册此前完全靠人工逐页审计才发现 20+ 处漂移——
  「设置 → 赞助」入口早已删除、菜单项写错分组、页面上残留上游 AiCode 的
  「1.11.0 起」版本标注、侧栏有孤页（sponsor.md）、设置速查表与实际
  设置菜单不一致。这些问题编译与单测都发现不了，只有用户翻到才会暴露。

检查项：
  1. 设置菜单同步：SettingsScreen.kt 实际生效的 SettingsMenu 的每个分组/入口
     都必须出现在 overview.md「设置项与扩展能力速查」对应分组里；速查表里的
     每个入口也必须能对应到真实菜单入口（白名单外的都算漂移）。
  2. 站内链接：docs-site/docs 下 Markdown 的站内链接（/guide/x、./x.md 等）
     必须指向存在的页面或文件。
  3. 侧栏覆盖：docs-site 每个页面必须被 config.ts 的 nav/sidebar 或其它页面
     链接引用（index 首页除外）；config.ts 里的每个链接也必须指向存在的页面。
  4. 上游版本号残留：文档不得出现上游 AiCode 的 1.10+ 版本号（如「1.11.0 起」），
     AiGo 对外版本是 1.0.0-rcN，这类标注对读者是错误信息。
  5. 已下线入口：文档不得再出现已移除的设置入口（如「赞助」，以及爱发电/打赏）。
  6. 数字事实：文档里的气泡样式套数、运行模式数量、权限健康项数、子代理并发默认上限
     必须与代码枚举/常量一致。
  7. 锚点链接：带 #锚点 的站内链接必须确有其对应的标题锚点
     （按 VitePress 的 slugify 规则比对；防止标题改名后链接静默失效）。

不检查（机器难以判定的语义）：
  · 某一功能描述文字是否仍然准确（需定期人工/AI 审计）。
  · 后端/供应商列表等运行时数据。
"""
from __future__ import annotations

import pathlib
import re
import sys
import unicodedata

ROOT = pathlib.Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs-site" / "docs"
CONFIG = ROOT / "docs-site" / ".vitepress" / "config.ts"
STRINGS = ROOT / "app/src/main/res/values/strings.xml"
SETTINGS_SCREEN = ROOT / "app/src/main/java/com/aicode/feature/settings/presentation/component/SettingsScreen.kt"
SETTINGS_MENU = ROOT / "app/src/main/java/com/aicode/feature/settings/presentation/component/SettingsMenu.kt"
SETTINGS_SECTION = ROOT / "app/src/main/java/com/aicode/feature/settings/presentation/component/SettingsSection.kt"
SETTINGS_COMPONENT_DIR = ROOT / "app/src/main/java/com/aicode/feature/settings/presentation/component"
OVERVIEW = DOCS / "guide" / "overview.md"

# 速查表里允许存在、但来源不是主设置菜单的入口（例如关于页内的条款入口）。
ALLOWED_EXTRA_DOC_ROWS = {
    "帮助与关于": {"用户协议", "隐私政策"},
}

# 已下线入口：文档里不得再作为可用入口出现。
REMOVED_ENTRY_PATTERNS = [
    (re.compile(r"赞助"), "设置里的「赞助」入口已移除，文档不得再宣传"),
    (re.compile(r"爱发电|打赏"), "赞助/打赏入口已移除，文档不得再出现"),
]

# 上游版本号残留：AiGo 自身版本为 1.0.0-rcN；1.10+ 数字只会来自上游 AiCode/AiMax。
UPSTREAM_VERSION_RE = re.compile(r"(?<![0-9.])1\.(?:1[0-9]|[2-9][0-9])\.\d+")

CHINESE_NUM = {
    "零": 0, "一": 1, "二": 2, "两": 2, "三": 3, "四": 4,
    "五": 5, "六": 6, "七": 7, "八": 8, "九": 9, "十": 10,
}


def parse_num(token: str) -> int | None:
    token = token.strip()
    if token.isdigit():
        return int(token)
    if token in CHINESE_NUM:
        return CHINESE_NUM[token]
    if len(token) == 2 and token[0] == "十" and token[1] in CHINESE_NUM:
        return 10 + CHINESE_NUM[token[1]]
    if len(token) == 2 and token[1] == "十" and token[0] in CHINESE_NUM:
        return CHINESE_NUM[token[0]] * 10
    return None


def load_zh_strings() -> dict[str, str]:
    text = STRINGS.read_text(encoding="utf-8")
    return dict(re.findall(r'<string name="([^"]+)"[^>]*>([^<]*)</string>', text))


def read_braced(text: str, start_brace_index: int) -> str:
    """从 `{` 位置起按大括号配平取出一段代码。"""
    depth = 0
    i = start_brace_index
    while i < len(text):
        ch = text[i]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[start_brace_index:i + 1]
        i += 1
    return text[start_brace_index:]


TITLE_EXPR = re.compile(
    r"title\s*=\s*stringResource\(\s*(?:R\.string\.(\w+)|SettingsSection\.(\w+)\.titleRes)\s*\)"
)


def resolve_title(match: re.Match[str], strings: dict[str, str], sections: dict[str, str]) -> str | None:
    if match.group(1):
        return strings.get(match.group(1))
    section_name = match.group(2)
    return strings.get(sections.get(section_name, ""), None)


def parse_settings_sections(screen_text: str) -> dict[str, str]:
    match = re.search(r"enum class SettingsSection\b.*?\{(.*?)\n\}", screen_text, re.S)
    if not match:
        return {}
    return dict(re.findall(r"(\w+)\(R\.string\.(\w+)\)", match.group(1)))


def find_row_title_in_component(composable: str, strings: dict[str, str], sections: dict[str, str]) -> str | None:
    for path in SETTINGS_COMPONENT_DIR.glob("*.kt"):
        text = path.read_text(encoding="utf-8")
        m = re.search(r"fun\s+" + re.escape(composable) + r"\s*\(", text)
        if not m:
            continue
        brace = text.find("{", m.end())
        if brace < 0:
            continue
        body = read_braced(text, brace)
        tm = TITLE_EXPR.search(body)
        if tm:
            return resolve_title(tm, strings, sections)
    return None


def parse_active_settings_menu() -> dict[str, list[str]]:
    """解析 SettingsScreen.kt 里实际生效的 SettingsMenu 分组与入口标题。"""
    strings = load_zh_strings()
    screen_text = SETTINGS_MENU.read_text(encoding="utf-8")
    sections = parse_settings_sections(SETTINGS_SECTION.read_text(encoding="utf-8"))

    anchor = screen_text.find("internal fun SettingsMenu(")
    if anchor < 0:
        raise RuntimeError("SettingsMenu.kt 中找不到 SettingsMenu，解析器需要更新")
    brace = screen_text.find("{", anchor)
    body = read_braced(screen_text, brace)

    parts = re.split(r"SettingsGroupHeader\(text = stringResource\(R\.string\.(\w+)\)\)", body)
    menu: dict[str, list[str]] = {}
    for idx in range(1, len(parts), 2):
        group = strings.get(parts[idx], parts[idx])
        chunk = parts[idx + 1]
        rows: list[str] = []
        for m in TITLE_EXPR.finditer(chunk):
            title = resolve_title(m, strings, sections)
            if title:
                rows.append(title)
        for composable in re.findall(r"\b(\w+SettingsRow)\s*\(", chunk):
            title = find_row_title_in_component(composable, strings, sections)
            if title:
                rows.append(title)
        menu[group] = rows
    return menu


def parse_overview_settings() -> dict[str, list[tuple[int, str]]]:
    text = OVERVIEW.read_text(encoding="utf-8")
    start = text.find("## 设置项与扩展能力速查")
    end = text.find("### 相关参考", start)
    if start < 0 or end < 0:
        raise RuntimeError("overview.md 缺少「设置项与扩展能力速查」或「相关参考」段落，解析器需要更新")
    segment = text[start:end]
    groups: dict[str, list[tuple[int, str]]] = {}
    current: str | None = None
    base_line = text[:start].count("\n") + 1
    for offset, line in enumerate(segment.splitlines()):
        lineno = base_line + offset
        if line.startswith("### "):
            current = line[4:].strip()
            groups[current] = []
            continue
        if current is None or not line.startswith("|"):
            continue
        if line.startswith("| ---") or line.startswith("| 入口"):
            continue
        cells = [c.strip() for c in line.strip("|").split("|")]
        if cells:
            groups[current].append((lineno, cells[0]))
    return groups


def check_settings_menu_sync() -> list[str]:
    problems: list[str] = []
    menu = parse_active_settings_menu()
    docs = parse_overview_settings()

    for group, rows in menu.items():
        if group not in docs:
            problems.append(f"overview.md 速查表缺少设置分组「{group}」")
            continue
        documented: set[str] = set()
        for _, entry in docs[group]:
            for part in re.split(r"[/、]", entry):
                part = part.strip().strip("`* ")
                if part:
                    documented.add(part)
        for row in rows:
            if row not in documented:
                problems.append(
                    f"设置菜单有入口「{group} → {row}」，但 overview.md 速查表「{group}」分组里没有写"
                )
    for group, entries in docs.items():
        if group not in menu:
            continue
        menu_rows = set(menu[group])
        allowed_extra = ALLOWED_EXTRA_DOC_ROWS.get(group, set())
        for lineno, entry in entries:
            for part in re.split(r"[/、]", entry):
                part = part.strip().strip("`* ")
                if not part:
                    continue
                if part in menu_rows or part in allowed_extra:
                    continue
                problems.append(
                    f"overview.md:{lineno} 速查表入口「{entry}」在设置菜单「{group}」里找不到对应项"
                    f"（菜单项已改名/移除，或需要在 ALLOWED_EXTRA_DOC_ROWS 登记）"
                )
    return problems


def strip_md_fences(text: str):
    """逐行产出 (行号, 行文本)，跳过 fenced code block。"""
    in_fence = False
    for lineno, line in enumerate(text.splitlines(), 1):
        if line.lstrip().startswith("```"):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        yield lineno, line


LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")


def route_to_file(route: str) -> pathlib.Path | None:
    route = route.split("#")[0].split("?")[0]
    if not route:
        return None
    rel = route.lstrip("/")
    if rel == "" or rel.endswith("/"):
        candidate = DOCS / rel / "index.md"
        return candidate if candidate.is_file() else None
    if rel.endswith(".md"):
        candidate = DOCS / rel
        return candidate if candidate.is_file() else None
    if (DOCS / rel).is_file():
        return DOCS / rel
    candidate = DOCS / (rel + ".md")
    if candidate.is_file():
        return candidate
    candidate = DOCS / rel / "index.md"
    if candidate.is_file():
        return candidate
    # 静态资源：docs-site/docs/public 或 docs 目录下的相对路径
    for base in (DOCS / "public", DOCS):
        if (base / rel).is_file():
            return base / rel
    return None


def collect_doc_pages() -> list[pathlib.Path]:
    return sorted(DOCS.rglob("*.md"))


def page_route(path: pathlib.Path) -> str:
    rel = path.relative_to(DOCS).as_posix()
    if rel == "index.md":
        return "/"
    if rel.endswith("/index.md"):
        return "/" + rel[: -len("index.md")]
    return "/" + rel[: -len(".md")]


def check_links() -> list[str]:
    problems: list[str] = []
    for page in collect_doc_pages():
        text = page.read_text(encoding="utf-8")
        for lineno, line in strip_md_fences(text):
            for m in LINK_RE.finditer(line):
                target = m.group(1).strip()
                if not target or target.startswith(("http://", "https://", "mailto:", "tel:", "#")):
                    continue
                if target.startswith("/"):
                    ok = route_to_file(target) is not None
                else:
                    path_part = target.split("#")[0].split("?")[0]
                    if not path_part:
                        continue
                    ok = (page.parent / path_part).exists()
                if not ok:
                    problems.append(f"{page.relative_to(ROOT)}:{lineno} 站内链接目标不存在：{target}")
    return problems


def slugify_heading(text: str) -> str:
    """VitePress（@mdit-vue/shared slugify）标题锚点的 Python 复刻。"""
    t = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", text)
    t = t.replace("`", "")
    t = re.sub(r"\*{1,3}|~~", "", t)
    s = unicodedata.normalize("NFKD", t.strip())
    s = "".join(c for c in s if not unicodedata.combining(c))
    s = re.sub(r"[\s~`!@#$%^&*()\-_+=\[\]{}|\\;:\"'<>,.?/]+", "-", s)
    s = re.sub(r"-{2,}", "-", s)
    s = s.strip("-")
    if s and s[0].isdigit():
        s = "_" + s
    return s.lower()


def page_headings(path: pathlib.Path) -> set[str]:
    anchors: set[str] = set()
    for _, line in strip_md_fences(path.read_text(encoding="utf-8")):
        m = re.match(r"^#{1,6}\s+(.*)$", line)
        if m:
            anchors.add(slugify_heading(m.group(1).strip().rstrip("#")))
    return anchors


def check_markdown_anchors() -> list[str]:
    problems: list[str] = []
    cache: dict[pathlib.Path, set[str]] = {}
    for page in collect_doc_pages():
        for lineno, line in strip_md_fences(page.read_text(encoding="utf-8")):
            for m in LINK_RE.finditer(line):
                target = m.group(1).strip()
                if "#" not in target or target.startswith(("http://", "https://", "mailto:", "tel:")):
                    continue
                path_part, anchor = target.split("#", 1)
                anchor = anchor.split("?")[0]
                if not anchor:
                    continue
                if not path_part:
                    dest: pathlib.Path | None = page
                elif path_part.startswith("/"):
                    dest = route_to_file(path_part)
                else:
                    rp = path_part.split("?")[0]
                    cand = (page.parent / rp).resolve()
                    if cand.is_dir():
                        cand = cand / "index.md"
                    dest = cand if cand.is_file() else None
                if dest is None or not dest.is_file():
                    problems.append(f"{page.relative_to(ROOT)}:{lineno} 锚点链接目标页面不存在：{target}")
                    continue
                if dest not in cache:
                    cache[dest] = page_headings(dest)
                if anchor not in cache[dest]:
                    problems.append(f"{page.relative_to(ROOT)}:{lineno} 锚点不存在：{target}")
    return problems


def check_sidebar_coverage() -> list[str]:
    problems: list[str] = []
    config_text = CONFIG.read_text(encoding="utf-8")
    links = {m.group(1) for m in re.finditer(r"link:\s*'([^']+)'", config_text)}
    site_links = {l for l in links if l.startswith("/")}
    for link in sorted(site_links):
        if route_to_file(link) is None:
            problems.append(f"config.ts 里的链接指向不存在的页面：{link}")

    pages = collect_doc_pages()
    referenced: set[pathlib.Path] = set()
    for page in pages:
        text = page.read_text(encoding="utf-8")
        for _, line in strip_md_fences(text):
            for m in LINK_RE.finditer(line):
                target = m.group(1).strip()
                if target.startswith("/"):
                    resolved = route_to_file(target)
                elif target.endswith(".md") or "/" in target.split("#")[0]:
                    path_part = target.split("#")[0].split("?")[0]
                    resolved = (page.parent / path_part).resolve() if path_part else None
                    if resolved is not None and not resolved.is_file():
                        resolved = None
                else:
                    resolved = None
                if resolved is not None:
                    referenced.add(resolved.resolve())
    for page in pages:
        rel = page.relative_to(DOCS).as_posix()
        if rel in ("index.md", "en/index.md"):
            continue
        route = page_route(page)
        in_config = any(
            l.rstrip("/") == route.rstrip("/") or (l.rstrip("/") + "/index") == route
            for l in site_links
        )
        if in_config or page.resolve() in referenced:
            continue
        problems.append(f"孤页：{page.relative_to(ROOT)}（未被 sidebar/nav 或其它页面引用）")
    return problems


def check_upstream_versions() -> list[str]:
    problems: list[str] = []
    for page in collect_doc_pages():
        text = page.read_text(encoding="utf-8")
        for lineno, line in strip_md_fences(text):
            for m in UPSTREAM_VERSION_RE.finditer(line):
                problems.append(
                    f"{page.relative_to(ROOT)}:{lineno} 残留上游版本号 {m.group(0)}（AiGo 版本是 1.0.0-rcN）"
                )
    return problems


def check_removed_entries() -> list[str]:
    problems: list[str] = []
    for page in collect_doc_pages():
        text = page.read_text(encoding="utf-8")
        for lineno, line in strip_md_fences(text):
            for pattern, reason in REMOVED_ENTRY_PATTERNS:
                if pattern.search(line):
                    problems.append(f"{page.relative_to(ROOT)}:{lineno} {reason}")
    for readme_name in ("README.md", "README.en.md"):
        readme = ROOT / readme_name
        if not readme.is_file():
            continue
        text = readme.read_text(encoding="utf-8")
        for lineno, line in enumerate(text.splitlines(), 1):
            if re.match(r"^#{2,6}\s*(?:赞助|广告|赞助商|sponsor\w*|advertis\w*|advert\b)", line, re.IGNORECASE):
                problems.append(f"{readme_name}:{lineno} README 不应重新引入赞助/广告区块（产品决策已移除）")
            if re.search(r"\b(?:sponsor\w*|advertis\w*)\b", line, re.IGNORECASE):
                problems.append(f"{readme_name}:{lineno} README 不应包含赞助/广告文案")
            if re.search(r"rainyun\.com|FlowLoss|qiniu\.com|s\.qiniu\.com", line, re.IGNORECASE):
                problems.append(f"{readme_name}:{lineno} README 不应包含赞助/广告链接")
            for pattern, reason in REMOVED_ENTRY_PATTERNS:
                if pattern.search(line):
                    problems.append(f"{readme_name}:{lineno} {reason}")
    sponsor = DOCS / "guide" / "sponsor.md"
    if sponsor.exists():
        problems.append("docs-site/docs/guide/sponsor.md 应保持删除（赞助功能已下线）")
    return problems


def enum_entry_count(rel_path: str, enum_name: str) -> int:
    text = (ROOT / rel_path).read_text(encoding="utf-8")
    m = re.search(r"enum class " + re.escape(enum_name) + r"\b.*?\{(.*?)\n\}", text, re.S)
    if not m:
        raise RuntimeError(f"找不到枚举 {enum_name}（{rel_path}），解析器需要更新")
    return len(re.findall(r"^\s{4}[A-Z][A-Z0-9_]*\s*[,(;]", m.group(1), re.M))


def check_number_facts() -> list[str]:
    problems: list[str] = []
    bubble_count = enum_entry_count(
        "app/src/main/java/com/aicode/feature/settings/data/repository/ChatBubbleSettingsRepository.kt",
        "ChatBubbleStyle",
    )
    mode_count = enum_entry_count(
        "app/src/main/java/com/aicode/feature/agent/domain/model/ChatSession.kt",
        "AgentMode",
    )
    claims = [
        (DOCS / "guide" / "appearance.md", re.compile(r"共([0-9一二三四五六七八九十两]+)套"), bubble_count, "消息气泡样式"),
        (DOCS / "guide" / "overview.md", re.compile(r"([0-9一二三四五六七八九十两]+)套消息气泡样式"), bubble_count, "消息气泡样式"),
        (DOCS / "guide" / "modes.md", re.compile(r"^#\s*([0-9一二三四五六七八九十两]+)种模式"), mode_count, "运行模式"),
        (DOCS / "guide" / "overview.md", re.compile(r"运行模式（([0-9一二三四五六七八九十两]+)种模式）"), mode_count, "运行模式"),
    ]
    for path, pattern, actual, label in claims:
        if not path.is_file():
            continue
        for lineno, line in strip_md_fences(path.read_text(encoding="utf-8")):
            for m in pattern.finditer(line):
                claimed = parse_num(m.group(1))
                if claimed is not None and claimed != actual:
                    problems.append(
                        f"{path.relative_to(ROOT)}:{lineno} 称{label} {m.group(1)} 种，但代码枚举有 {actual} 个"
                    )
    return problems


def check_more_number_facts() -> list[str]:
    problems: list[str] = []
    probe_path = ROOT / "app/src/main/java/com/aicode/feature/settings/presentation/PermissionHealthProbe.kt"
    probe_text = probe_path.read_text(encoding="utf-8")
    m = re.search(r"probeAll\(\)\s*:\s*List<Item>\s*=\s*listOf\(", probe_text)
    if not m:
        raise RuntimeError("找不到 PermissionHealthProbe.probeAll() 的 listOf(...)，解析器需要更新")
    depth, i = 1, m.end()
    while i < len(probe_text) and depth > 0:
        if probe_text[i] == "(":
            depth += 1
        elif probe_text[i] == ")":
            depth -= 1
        i += 1
    probe_count = len([x for x in probe_text[m.end():i - 1].split(",") if x.strip()])
    doc = DOCS / "guide" / "permission-health.md"
    if doc.is_file():
        for lineno, line in strip_md_fences(doc.read_text(encoding="utf-8")):
            for mm in re.finditer(r"共\s*([0-9一二三四五六七八九十两]+)\s*项", line):
                claimed = parse_num(mm.group(1))
                if claimed is not None and claimed != probe_count:
                    problems.append(
                        f"{doc.relative_to(ROOT)}:{lineno} 称权限与状态共 {mm.group(1)} 项，"
                        f"但 PermissionHealthProbe.probeAll() 有 {probe_count} 项"
                    )
    general_repo = (ROOT / "app/src/main/java/com/aicode/feature/settings/data/repository/GeneralSettingsRepository.kt").read_text(encoding="utf-8")
    cm = re.search(r"DEFAULT_SUBAGENT_MAX_RUNNING\s*=\s*(\d+)", general_repo)
    if not cm:
        raise RuntimeError("找不到 DEFAULT_SUBAGENT_MAX_RUNNING，解析器需要更新")
    default_max = int(cm.group(1))
    sub = DOCS / "guide" / "subagent.md"
    if sub.is_file():
        for lineno, line in strip_md_fences(sub.read_text(encoding="utf-8")):
            for mm in re.finditer(r"默认最多\s*\*{0,2}\s*([0-9一二三四五六七八九十两]+)\s*\*{0,2}\s*个", line):
                claimed = parse_num(mm.group(1))
                if claimed is not None and claimed != default_max:
                    problems.append(
                        f"{sub.relative_to(ROOT)}:{lineno} 称子代理并发默认上限 {mm.group(1)} 个，"
                        f"但 DEFAULT_SUBAGENT_MAX_RUNNING={default_max}"
                    )
    return problems


def main() -> int:
    checks = [
        ("设置菜单与速查表同步", check_settings_menu_sync),
        ("docs-site 站内链接", check_links),
        ("docs-site 锚点链接", check_markdown_anchors),
        ("docs-site 侧栏覆盖", check_sidebar_coverage),
        ("上游版本号残留", check_upstream_versions),
        ("已下线入口", check_removed_entries),
        ("文档数字事实", check_number_facts),
        ("补充数字事实", check_more_number_facts),
    ]
    all_problems: list[str] = []
    for label, fn in checks:
        try:
            problems = fn()
        except Exception as exc:  # fail-closed：解析器炸了不能当通过
            print(f"[FAIL] {label} 检查执行失败：{exc}")
            return 1
        all_problems.extend(problems)

    if all_problems:
        print(f"[FAIL] 文档事实门禁发现 {len(all_problems)} 处漂移：")
        for problem in all_problems:
            print(f"  - {problem}")
        print("修法：更新 docs-site 对应页面；菜单入口改名/移动时同步 overview.md 速查表。")
        return 1
    print(
        "[PASS] 文档事实门禁：设置菜单入口与 overview 速查表一致，docs-site 站内链接/锚点/侧栏覆盖、"
        "版本标注、下线入口与数字事实均通过"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
