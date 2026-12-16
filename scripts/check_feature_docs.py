#!/usr/bin/env python3
"""自研功能文档同步门禁。

机制：代码里新增的工具（AgentModule register）或运行模式（AgentMode 枚举）必须在
docs/feature-docs.json 登记，并且每个 feature 在 README.md / README.en.md / docs-site
对应页面里有关键词说明。这样新功能不会只出现在代码和 CHANGELOG，而 GitHub README
与 Pages 还停留在旧版本。
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "docs" / "feature-docs.json"
AGENT_MODULE = ROOT / "app/src/main/java/com/aicode/di/AgentModule.kt"
CHAT_SESSION = ROOT / "app/src/main/java/com/aicode/feature/agent/domain/model/ChatSession.kt"


def main() -> int:
    if not MANIFEST.is_file():
        print("[FAIL] 缺少 docs/feature-docs.json，无法核对功能与文档同步")
        return 1
    data = json.loads(MANIFEST.read_text(encoding="utf-8"))
    features = data.get("features", {})
    modes = data.get("modes", {})
    tools = data.get("tools", {})
    problems: list[str] = []

    src = AGENT_MODULE.read_text(encoding="utf-8")
    registered = sorted(set(re.findall(r'register\("([^"]+)"', src)))
    for name in registered:
        key = tools.get(name)
        if not key:
            problems.append(f"工具 {name} 已注册到 ToolRegistry，但未在 feature-docs.json tools 登记对应 feature")
        elif key not in features:
            problems.append(f"工具 {name} 指向不存在的 feature: {key}")

    enum_src = CHAT_SESSION.read_text(encoding="utf-8")
    match = re.search(r"enum class AgentMode\s*\{(.*?)\}", enum_src, re.S)
    values = list(dict.fromkeys(re.findall(r"^\s*([A-Z][A-Z0-9_]*)\s*[,;]", match.group(1), re.M))) if match else []
    if not values:
        problems.append("未能从 ChatSession.kt 解析 AgentMode 枚举值（解析器需要更新）")
    for value in values:
        key = modes.get(value)
        if not key:
            problems.append(f"AgentMode.{value} 未在 feature-docs.json modes 登记")
        elif key not in features:
            problems.append(f"AgentMode.{value} 指向不存在的 feature: {key}")

    for key, feature in features.items():
        docs = feature.get("docs") or {}
        if not docs:
            problems.append(f"feature {key} 缺少 docs 说明")
        for rel, keywords in docs.items():
            path = ROOT / rel
            if not path.is_file():
                problems.append(f"feature {key} 的文档不存在: {rel}")
                continue
            text = path.read_text(encoding="utf-8")
            if not any(k in text for k in keywords):
                problems.append(
                    f"feature {key} 在 {rel} 缺少说明（需包含关键词之一：{' / '.join(keywords)}）"
                )

    if problems:
        print("[FAIL] 自研功能文档不同步：")
        for problem in problems:
            print(f"  - {problem}")
        print("修法：在 docs/feature-docs.json 登记并更新 README.md / README.en.md / docs-site 对应页面。")
        return 1
    print(
        f"[PASS] 功能文档同步：{len(registered)} 个工具、{len(values)} 个模式均已在 feature-docs.json 登记，"
        f"{len(features)} 个 feature 的关键词全部命中"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
