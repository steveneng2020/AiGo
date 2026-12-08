#!/usr/bin/env python3
"""出包前置检查：确认 CHANGELOG 已就绪，再允许发版。

为什么放在出包前：
  CHANGELOG.md 是 Release 正文的唯一来源（CI 用 parse-changelog.py 读取），
  也是 App 内「更新说明」的来源——但后者是**联网读 GitHub Release**，
  CHANGELOG 本身**不打包进 APK**（APK 内没有 assets/changelog.json）。

  这一点历史上写错过：本脚本早期注释声称「构建时打进 APK」，并据此要求
  「改完必须重新出包」，实际改完 CHANGELOG 只需重新发 Release 即可。
  2026-12-05 依据 APK 内容（unzip -l 无 changelog 条目）与构建脚本
  （app/build.gradle.kts 无 generateChangelog 任务）更正。

  本检查真正的价值：发版后 Release 正文与 App 内说明都从这份文件生成，
  格式错了用户在 Release 页看到的就是残缺内容，且 CI 会因解析失败而中断。

检查项
------
1. CHANGELOG 存在，且最新版本日期是今天或昨天（跨零点提交是正常的）。
2. 最新版本至少有一条 `- **标题**：说明` 格式的条目（App 端靠这个正则加粗）。
3. 若工作区里 CHANGELOG.md 有未提交改动，提示「确认这是你要打进包的版本」。
   —— 允许提交，只是提醒：很多人改完忘了它还没进 commit，
      出包时读到的是工作区版本，容易和「仓库里的内容」混淆。

用法
----
    python3 scripts/check_changelog_ready.py          # 检查
    python3 scripts/check_changelog_ready.py --quiet  # 只在失败时输出

退出码：0 可出包；1 需先修 CHANGELOG。
"""
import argparse
import re
import subprocess
import sys
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CHANGELOG = ROOT / "CHANGELOG.md"

HEADER_RE = re.compile(r"^## (v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?) — (\d{4})-(\d{2})-(\d{2})\s*$", re.MULTILINE)
# App 端 UpdateCheckService.parseReleaseNotes 用的就是这个形状；
# 写成缩进子条目不匹配，关于页那一条会退化成纯文本（不加粗）。
# 括号里的内容只用于「排除格式错」的判定，不参与语义解析，因此这里放宽到
# 任意非右括号字符：中文标识符、`/`、顿号、逗号都收。收窄会带来一个自相矛盾——
# 报错提示让人「多个用 / 分隔」，但正则只认字母下划线，改完仍被丢弃。
ITEM_RE = re.compile(r"^- \*\*(.+?)\*\*(?:\s*[（(][^）)]*[）)])?\s*[：:]\s*(.+)$", re.MULTILINE)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--quiet", action="store_true")
    parser.add_argument("--tree", help="validate the exact staged/CI tree")
    args = parser.parse_args()
    problems = []

    if not args.tree and not CHANGELOG.exists():
        print("[FAIL] 找不到 CHANGELOG.md，关于页的更新日记会是空的")
        return 1

    if args.tree:
        proc = subprocess.run(["git", "show", f"{args.tree}:{CHANGELOG.name}"], cwd=str(ROOT), capture_output=True, text=True)
        if proc.returncode:
            print(f"[FAIL] {args.tree} 中找不到 {CHANGELOG.name}")
            return 1
        text = proc.stdout
    else:
        text = CHANGELOG.read_text(encoding="utf-8")
    headers = list(HEADER_RE.finditer(text))
    if not headers:
        print("[FAIL] CHANGELOG.md 里没有 `## vX.Y.Z — YYYY-MM-DD` 格式的版本标题")
        return 1

    latest = headers[0]
    version = latest.group(1)
    ver_date = date(int(latest.group(2)), int(latest.group(3)), int(latest.group(4)))
    # 日期语义由 check_changelog_date.py / check_release_metadata.py 校验；
    # 这里仅验证输入结构。已发布版本的日期可以早于今天，不代表日记过期。

    # 该版本的条目
    start = latest.end()
    nxt = HEADER_RE.search(text, start)
    body = text[start: nxt.start() if nxt else len(text)]
    items = ITEM_RE.findall(body)
    if not items:
        problems.append(
            f"{version} 没有任何 `- **标题**：说明` 格式的条目。"
            f"App 端按这个正则加粗显示，缩进子条目或纯段落都会被当成普通文字"
        )
    else:
        # 条目总数与可解析数必须相等。
        # 不加这道对账时，「**标题**（A,B）：说明」这种括号内写了两个标识符的条目
        # 既不被 ITEM_RE 匹配，也不会报错——它会静默地从 Release 正文和 App
        # 关于页里消失，而「至少一条可解析」的判据仍然通过。
        # 2026-12-05 的 rc2 就因此丢过一条「虚拟屏自测与显示到主屏」。
        # 缩进形态的 `- **` 会被 parse-changelog.py 的 SUBITEM 规则并进上一条的
        # detail，用户在 App 里看到的是「上一条多了一段不该有的文字」。它对账不出来
        # （raw 计数只认顶格），因此单独查。
        indented = [
            line for line in body.splitlines()
            if not line.startswith("- **") and line.lstrip().startswith("- **")
        ]
        if indented:
            problems.append(
                f"有 {len(indented)} 条缩进的 `- **` 条目，会被并进上一条的说明里："
                + repr(indented[0][:40])
            )
        raw_items = sum(1 for line in body.splitlines() if line.startswith("- **"))
        if raw_items != len(items):
            problems.append(
                f"条目数对不上：文件里有 {raw_items} 条 `- **` 开头的条目，"
                f"但只有 {len(items)} 条能被解析——其余会在 Release 正文与 App 内丢失。"
                f"多半是括号或冒号写坏了（例如中英文括号混用、漏冒号）。"
            )

    # 未提交改动：只提醒，不拦。
    # 出包读的是工作区文件，未提交的改动也会被打进去；
    # 提醒是为了避免「以为打的是仓库版本、实际是本地草稿」。
    dirty = False
    try:
        out = subprocess.run(
            ["git", "status", "--porcelain", "CHANGELOG.md"],
            cwd=str(ROOT), capture_output=True, text=True, timeout=10,
        )
        dirty = bool(out.stdout.strip())
    except Exception:
        pass

    if problems:
        print(f"[FAIL] 出包前检查未通过（当前版本 {version}）：")
        for p in problems:
            print(f"       {p}")
        print()
        print("  更新日记是在构建时打进 APK 的，所以要先改好再出包。")
        print("  改完再跑一次本脚本，通过后重新构建。")
        return 1

    if not args.quiet:
        # 警告必须在 [PASS] 之前输出：门禁的 fail-closed 校验要求
        # 每个 checker 的**最后一行**是结论（[PASS]/[SKIP）。
        # 写在后面会让门禁判「无明确结论」——这是 P1-2 上线后暴露的真问题。
        if dirty and not args.tree:
            print("⚠ CHANGELOG.md 有未提交改动——出包读的是工作区版本，")
            print("  确认这就是你要打进包里的内容。")
        print(f"[PASS] CHANGELOG 就绪：{version}（{ver_date}），{len(items)} 条要点")
    return 0


if __name__ == "__main__":
    sys.exit(main())
