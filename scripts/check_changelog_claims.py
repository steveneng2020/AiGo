#!/usr/bin/env python3
"""Fail-closed changelog claim and upstream provenance checker.

Input is an explicit Git tree. Production code in that same tree is the only evidence for
self-developed claims. Documentation, changelog text, comments, strings, and tests never count.
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSION_RE = re.compile(r"^##\s+(v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)\s*[—–-]\s*(\d{4}-\d{2}-\d{2})\s*$", re.M)
ITEM_WITH_SYMBOL = re.compile(r"^-\s+\*\*(.+?)\*\*\s*[（(]([A-Za-z_][A-Za-z0-9_.,]*)[）)]\s*[：:]", re.M)
# 隐藏证据：条目末尾的 `<!-- sym1,sym2 -->`。
# 更新日记是给用户看的，实现标识符嵌在标题里会把每条都变成半句技术参数；
# 改成 HTML 注释后，Markdown 渲染与关于页解析器都不会显示它，
# 而门禁仍能拿到「这条自研声明对应哪段源码」的证据。
ITEM_HIDDEN_SYMBOL = re.compile(r"<!--\s*([A-Za-z_][A-Za-z0-9_.,]*)\s*-->")
ITEM_ANY = re.compile(r"^-\s+\*\*(.+?)\*\*\s*(?:[（(][A-Za-z_][A-Za-z0-9_.]*[）)]\s*)?[：:]", re.M)
SELF_SECTIONS = {"新增", "改进", "优化", "修复", "变更"}


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def versions(text: str):
    headers = list(VERSION_RE.finditer(text))
    return [(h, text[h.end():headers[i + 1].start() if i + 1 < len(headers) else len(text)])
            for i, h in enumerate(headers)]


def version_key(value: str):
    value = value.removeprefix("v")
    core, _, prerelease = value.partition("-")
    numbers = tuple(int(part) for part in core.split("."))
    # Stable release sorts after its prereleases.
    return numbers, (1, "") if not prerelease else (0, prerelease)


def previous_release_tag(version: str) -> str | None:
    """证据基线：预发布版比上一个 tag（RC 链增量）；正式版比上一个**正式版**。

    正式版正文按文档规则从上一正式版基线汇总整个发布周期（含全部 RC），
    若仍拿最近的 RC 做 diff 基线，这批条目永远找不到源码证据。
    首个正式版没有基线，走 main 里的无基线分支。
    """
    tags = git("tag", "--list", "v*").stdout.splitlines()
    is_stable = "-" not in version.removeprefix("v")
    candidates = []
    for tag in tags:
        if not re.fullmatch(r"v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?", tag):
            continue
        if is_stable and "-" in tag:
            continue
        if version_key(tag) < version_key(version):
            candidates.append(tag)
    return max(candidates, key=version_key) if candidates else None


def _read_tree_file(tree: str, path: str) -> str | None:
    result = git("show", f"{tree}:{path}")
    return result.stdout if result.returncode == 0 else None


def _source_evidence(base: str, target: str) -> tuple[set[str], list[str]]:
    diff = git("diff", "--unified=0", base, target, "--", "app/src/main")
    if diff.returncode:
        raise RuntimeError(diff.stderr.strip() or "git diff failed")
    evidence: set[str] = set()
    changed: list[str] = []
    path = ""
    block_comment = triple_string = False

    for raw in diff.stdout.splitlines():
        if raw.startswith("+++ b/"):
            path = raw[6:]
            block_comment = triple_string = False
            if path.startswith("app/src/main/") and path.endswith((".kt", ".java", ".xml")):
                changed.append(path)
            continue
        if not path or not raw.startswith("+") or raw.startswith("+++"):
            continue
        line = raw[1:]
        if path.endswith(".xml"):
            evidence.update(re.findall(r"\bname=\"([A-Za-z_][A-Za-z0-9_]*)\"", line))
            line = re.sub(r"<!--.*?-->", "", line)
            if "<!--" in line:
                line = line.split("<!--", 1)[0]
            line = re.sub(r"\b(?:android|string|tools):[\w-]+\s*=\s*\"[^\"]*\"", "", line)
            evidence.update(re.findall(r"</?([A-Za-z_][A-Za-z0-9_.]*)", line))
            continue
        if not path.endswith((".kt", ".java")):
            continue

        # KDoc / 块注释的续行以 `*` 开头。`--unified=0` 的 diff 不含上下文行，
        # 若注释块的起始 `/**` 不在本次新增里，block_comment 状态就不会被置上，
        # 于是「* 比让模型去猜 Foo 可靠」这类纯注释会被当成源码证据——
        # 门禁就变成「在注释里写个类名即可通过」。Kotlin/Java 的有效代码行
        # 不会以 `*` 或 `*/` 开头，因此这里直接跳过是安全的。
        # 注意排除 `*/`：它必须留给下面的 block_comment 逻辑处理，
        # 否则块注释状态永远退不出去，后面所有真实代码行都会被吞掉。
        stripped_l = line.lstrip()
        if stripped_l.startswith("*") and not stripped_l.startswith("*/"):
            continue
        if triple_string:
            if '"""' not in line:
                continue
            line = line.split('"""', 1)[1]
            triple_string = False
        while '"""' in line:
            before, rest = line.split('"""', 1)
            if '"""' not in rest:
                line = before
                triple_string = True
                break
            line = before + rest.split('"""', 1)[1]

        if block_comment:
            if "*/" not in line:
                continue
            line = line.split("*/", 1)[1]
            block_comment = False
        while "/*" in line:
            before, rest = line.split("/*", 1)
            if "*/" not in rest:
                line = before
                block_comment = True
                break
            line = before + rest.split("*/", 1)[1]
        line = re.sub(r'''(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')''', "", line)
        line = line.split("//", 1)[0]
        evidence.update(re.findall(r"[A-Za-z_][A-Za-z0-9_]*", line))
    return evidence, sorted(set(changed))


def _symbol_in_ref(symbol: str, ref: str) -> bool:
    result = git("grep", "-l", "-F", symbol, ref, "--", "app/src/main/java", "app/src/main/res")
    return result.returncode == 0


def upstream_items(text: str):
    for header, body in versions(text):
        section = None
        for line in body.splitlines():
            heading = re.match(r"^###\s+(.+?)\s*$", line)
            if heading:
                section = heading.group(1).strip()
                continue
            if section == "上游同步":
                item = ITEM_ANY.match(line)
                if item:
                    # 只取加粗短语本身（标题），不含冒号后的说明正文。
                    # 取整行会把正文里顺带提到的提交号也当成「来源」去校验，
                    # 于是正文一提到别的仓库的哈希就误报——那不是声明的来源。
                    yield header.group(1), item.group(1)


def misplaced_upstream_items(text: str) -> list[str]:
    """非「上游同步」段落里出现提交哈希的条目。

    上游内容只能写在版本末尾的「上游同步」段：前面几段讲的是本项目自研与
    移植其他开源项目的内容，把上游改动混进去会让读者分不清哪些是自研成果。
    这里只按「标题里括注了十六进制哈希」判定——那是声明来源的固定写法。
    """
    problems = []
    for header, body in versions(text):
        section = None
        for line in body.splitlines():
            heading = re.match(r"^###\s+(.+?)\s*$", line)
            if heading:
                section = heading.group(1).strip()
                continue
            if section in (None, "上游同步"):
                continue
            item = ITEM_ANY.match(line)
            if not item:
                continue
            title = item.group(1)
            if re.search(r"[（(][0-9a-f]{7,40}(?:、[0-9a-f]{7,40})*[）)]", title):
                problems.append(
                    f"{header.group(1)} 的「{section}」段出现上游内容：{title}"
                    "（上游改动只能写在版本末尾的「上游同步」段落）"
                )
    return problems


PORT_PREFIX_RE = re.compile(
    r"[（(]上游未合入\s*main[，,]\s*AiGo\s*移植\s*([0-9a-f]{7,40}(?:\s*[、,，]\s*[0-9a-f]{7,40})*)[）)]"
)


def upstream_provenance_ref() -> str | None:
    for ref in ("upstream/main", "upstream-provenance/main"):
        if git("rev-parse", "--verify", "-q", f"{ref}^{{commit}}").returncode == 0:
            return ref
    return None


def _resolve_commits(shorts: list[str]) -> dict[str, str | None]:
    """一次 cat-file --batch-check 解析全部短哈希，避免逐哈希 spawn。

    PRoot 容器在数十次 git 子进程后会 SIGTRAP 杀后续 git（表现为 diff/rev-parse
    无故失败、把有效哈希误报不存在），故来源核验必须批量化。
    """
    if not shorts:
        return {}
    proc = subprocess.run(
        ["git", "cat-file", "--batch-check=%(objectname) %(objecttype)"],
        input="\n".join(f"{s}^{{commit}}" for s in shorts),
        cwd=ROOT, text=True, capture_output=True,
    )
    resolved: dict[str, str | None] = {}
    for short, line in zip(shorts, proc.stdout.splitlines()):
        parts = line.split()
        resolved[short] = parts[0] if len(parts) == 2 and parts[1] == "commit" else None
    return resolved


def _commit_set(ref: str) -> set[str]:
    result = git("rev-list", ref)
    return set(result.stdout.split()) if result.returncode == 0 else set()


def validate_upstream(text: str) -> list[str]:
    problems = []
    upstream_ref = upstream_provenance_ref()
    if upstream_ref is None:
        return ["缺少 upstream/main 或 upstream-provenance/main ref；来源无法核验，先 fetch upstream，禁止静默放行。"]
    # 上游条目必须像自研条目一样先标类型：读者要能一眼看出这一条是新增还是修复，
    # 不能因为是同步进来的就只给个名字。
    kind_prefix = re.compile(r"^(新增|改进|优化|修复|变更)\s*·\s+")
    items = list(upstream_items(text))
    shorts: list[str] = []
    for _version, title in items:
        port = PORT_PREFIX_RE.search(title)
        if port:
            shorts.extend(re.split(r"[、,，]\s*", port.group(1)))
        else:
            for group in re.findall(r"[（(]([0-9a-f]{7,40}(?:、[0-9a-f]{7,40})*)[）)]", title):
                shorts.extend(group.split("、"))
    resolved = _resolve_commits(shorts)
    upstream_set = _commit_set(upstream_ref)
    head_set = _commit_set("HEAD") if any(PORT_PREFIX_RE.search(t) for _v, t in items) else set()
    for version, title in items:
        if not kind_prefix.match(title):
            problems.append(
                f"{version} 上游条目缺类型前缀（新增 · / 改进 · / 优化 · / 修复 ·）：{title}"
            )
        port = PORT_PREFIX_RE.search(title)
        if port:
            # 上游功能先于上游发版被移植：没有 upstream/main 提交可标，改校验本地移植提交
            # 确实在当前历史里，且尚未进入 upstream/main（否则应直接标上游提交）。
            for short in re.split(r"[、,，]\s*", port.group(1)):
                sha = resolved.get(short)
                if sha is None:
                    problems.append(f"{version} 移植来源 {short} 不存在：{title}")
                elif sha not in head_set:
                    problems.append(f"{version} 移植来源 {short} 不在当前历史中：{title}")
                elif sha in upstream_set:
                    problems.append(
                        f"{version} 移植来源 {short} 已属于 {upstream_ref}，应直接标注上游提交：{title}"
                    )
            continue
        groups = re.findall(r"[（(]([0-9a-f]{7,40}(?:、[0-9a-f]{7,40})*)[）)]", title)
        if not groups:
            problems.append(f"{version} 上游条目缺来源 commit：{title}")
            continue
        for group in groups:
            for short in group.split("、"):
                sha = resolved.get(short)
                if sha is None:
                    problems.append(f"{version} 来源 {short} 不存在或不唯一：{title}")
                elif sha not in upstream_set:
                    problems.append(f"{version} 来源 {short} 不属于 {upstream_ref}：{title}")
    return problems


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", help="发布基线 tag；默认取 changelog 当前版本之前最新的 release tag")
    parser.add_argument("--tree", default="HEAD", help="必须是待检验的 Git tree-ish，例如 pre-commit 的 index tree")
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()

    text = _read_tree_file(args.tree, "CHANGELOG.md")
    if text is None:
        print(f"[FAIL] 候选 tree {args.tree} 中没有 CHANGELOG.md")
        return 1
    all_versions = versions(text)
    if not all_versions:
        print("[FAIL] CHANGELOG 没有合法 SemVer 版本章节")
        return 1

    latest_header, latest_body = all_versions[0]
    version = latest_header.group(1)
    base = args.base or previous_release_tag(version)
    if base is None:
        # 首个版本没有「前一版本」可比对：此时「这条改动是否真的新增」无从 diff，
        # 因为一切相对上一版都是新增。仍做能做的两项——上游来源标注与条目格式，
        # 只是跳过「自研条目必须有实现标识符 + 该标识符确实出现在 diff 里」这一段。
        problems = validate_upstream(text)
        if problems:
            for p in problems:
                print(f"[FAIL] {p}")
            return 1
        print(f"[PASS] {version} 为首个版本，无前置基线；已完成上游来源标注与格式校验")
        return 0
    if git("rev-parse", "--verify", "-q", f"{base}^{{commit}}").returncode:
        print(f"[FAIL] 基线 tag 不存在：{base}")
        return 1

    problems = validate_upstream(text)
    # 上游内容不得混进前面几段（自研 / 移植其他项目）。
    problems.extend(misplaced_upstream_items(text))
    section = None
    claims = []
    for line in latest_body.splitlines():
        heading = re.match(r"^###\s+(.+?)\s*$", line)
        if heading:
            section = heading.group(1).strip()
            continue
        if section not in SELF_SECTIONS:
            continue
        any_item = ITEM_ANY.match(line)
        if not any_item:
            continue
        with_symbol = ITEM_WITH_SYMBOL.match(line)
        hidden = ITEM_HIDDEN_SYMBOL.search(line)
        if with_symbol:
            # 旧写法：标识符嵌在标题后的括号里。
            claims.append((section, with_symbol.group(1), with_symbol.group(2).split(",")))
        elif hidden:
            # 新写法：证据放在行尾 HTML 注释里，不污染正文。
            claims.append((section, any_item.group(1), hidden.group(1).split(",")))
        else:
            problems.append(
                f"自研条目缺源码证据：{section}: {any_item.group(1)}"
                "（在行末加 `<!-- 符号名 -->`，或像旧写法那样写在标题后的括号里）"
            )

    if claims:
        try:
            evidence, changed = _source_evidence(base, args.tree)
        except RuntimeError as exc:
            print(f"[FAIL] 无法获取候选源码差异：{exc}")
            return 1
        for category, title, symbols in claims:
            for symbol in symbols:
                if symbol not in evidence:
                    if _symbol_in_ref(symbol, base):
                        # 「变更」节里的删除型改动（移除选项、移除入口）按定义在基线里
                        # 就存在，符号不会出现在增量里。判为合法删除的唯一条件是它
                        # 在候选树中确实已消失——否则就是拿旧符号冒充本版改动。
                        if category == "变更" and not _symbol_in_ref(symbol, args.tree):
                            continue
                        problems.append(f"{category}「{title}」标识符 {symbol} 在 {base} 已存在，不能作为本版改动证明")
                    else:
                        problems.append(f"{category}「{title}」标识符 {symbol} 不在生产源码增量中")
        if not changed:
            problems.append("有自研日记条目，但版本基线到候选 tree 没有生产源码修改")

    if problems:
        print("[FAIL] 更新日记/门禁来源校验：")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    if not args.quiet:
        print(f"[PASS] {version} 自研条目仅由 {base}..{args.tree} 生产源码证明；所有历史上游来源有效")
    return 0


if __name__ == "__main__":
    sys.exit(main())
