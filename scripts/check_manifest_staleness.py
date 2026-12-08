#!/usr/bin/env python3
"""清单过期检测：找「标为未移植、但源码里其实已经有实现痕迹」的条目。

背景：`verify_manifest.py` 只做单向校验——标「已移植」的项检查 verify 路径是否存在；
标「未移植」的项**从不检查是否其实已经实现**。于是 status 一旦手写成「未移植」，
后来谁把功能做出来了，清单也不会自己变。2026-12-07 发现「图片保存到相册」早就写好了
（`ImageAttachmentActions.kt` 里 MediaStore 写入齐全），清单却仍标未移植；
顺着查还有「剪贴板图片提示条」「供应商自定义 HTTP 头」「会话快速模式」等多项同样过期。

本脚本对每个未移植/部分移植项，用一组「若已实现则必然出现的源码符号」去搜源码，
命中就报，提示人工确认状态是否需要改。它不修改清单，只负责让人别忘。

为什么用符号而不是中文名：中文名只出现在 strings.xml 的 UI 文案里，功能没接也会
先写好文案；而 `MediaStore.Images.Media`、`fastMode` 这类标识符只有当代码真的
接上了才会出现，误报率低得多。

退出码：默认只警告不失败（`--strict` 才返回 1）。

为什么默认不 fail：探针搜的是标识符，挡不住三类假阳性——
  1. 注释里提到上游类名（如 AiGoAccessibilityService 注释写了 PhoneControlService）；
  2. 只写了 UI 文案、功能没接线（strings.xml 里先占位）；
  3. 无关同名（如 TouchLockOverlay 里的局部变量 arcColor）。
这些都必须人看一眼才能定，机器判死会误伤。所以本脚本的价值是「提醒去看」，
不是「自动定罪」。真正的对账靠 verify 路径 + 人工确认。
"""
from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))

from migration_manifest import FEATURES  # noqa: E402

# 每个功能 -> 「若已实现则必然出现」的源码符号。宁可少列，不要列泛词。
# 只放本地代码里真实存在才会命中的标识符；上游类名（source 字段）不能用，
# 因为本项目实现往往改了名（如 ImageGallerySaver -> ImageAttachmentActions）。
PROBES: dict[str, list[str]] = {
    "图片保存到相册": ["MediaStore.Images.Media"],
    "剪贴板图片提示条": ["chat_clipboard_image_hint"],
    "供应商自定义 HTTP 头": ["provider_headers_title"],
    "API Key 备注": ["provider_key_note"],
    "会话快速模式 fastMode": ["fastMode"],
    "插件自定义源": ["plugins_store_sources"],
    "工具执行耗时埋点": ["getSessionToolMillis"],
    "轮末耗时明细": ["chat_turn_detail"],
    "提示词片段开关": ["PromptFragment"],
    "会话分组折叠持久化": ["collapsedGroup"],
    # PhoneControl 只出现在注释里（提到上游类名），不作为探针。
    "手机控制": ["PhoneControlManager", "PhoneControlService"],
    # PluginTool 会命中 PluginToolManager 这类无关包名，收窄到 DSL 暴露工具。
    "内置插件工具": ["PluginToolRegistry", "pluginTools"],
    # arcColor 在 TouchLockOverlay 里是无关的局部变量，不能作为探针。
    "弧色自定义": ["ContextArcColorDialog"],
    "桌宠": ["PetOverlay"],
    "工作区浏览器": ["WorkspaceBrowser"],
    "会话-项目绑定": ["SessionProjectBinding"],
    "内联 HTML 渲染": ["InlineHtmlView"],
    "内联视频播放": ["InlineVideoPlayer"],
    "内联网页卡片": ["InlineWebCard"],
    "插件屏蔽": ["PluginBlock"],
    "插件抽屉可见性": ["PluginDrawerVisibility"],
    "插件导出分享": ["PluginPackageExporter"],
    "聊天建议（解释/修复/测试）": ["chat_suggestion"],
    "上下文起点 contextStartAt": ["contextStartAt", "context_start_at"],
}


def search(symbol: str) -> list[str]:
    """在受控 Kotlin/资源文件里找符号，返回命中的相对路径。"""
    r = subprocess.run(
        ["git", "grep", "-l", "-F", symbol, "--",
         "app/src/main/java", "app/src/main/res"],
        cwd=str(ROOT), capture_output=True, text=True,
    )
    if r.returncode != 0:
        return []
    return [line.strip() for line in r.stdout.splitlines() if line.strip()]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--strict", action="store_true", help="有命中时返回 1（默认只警告）")
    args = parser.parse_args()

    stale: list[tuple[str, str, list[str], str]] = []
    unprobed: list[str] = []

    for f in FEATURES:
        if f.status != "未移植":
            continue
        probes = PROBES.get(f.name)
        if not probes:
            unprobed.append(f.name)
            continue
        symbols: list[str] = []
        first_file = ""
        for p in probes:
            files = search(p)
            if files:
                symbols.append(p)
                if not first_file:
                    first_file = files[0]
        if symbols:
            stale.append((f.name, f.status, symbols, first_file))

    if stale:
        print(f"[WARN] {len(stale)} 个标为「未移植」的条目在源码里出现相关符号，需人工确认：")
        for name, status, symbols, first_file in stale:
            print(f"  - {name}（当前标 {status}）")
            print(f"      命中符号：{', '.join(symbols)}")
            print(f"      首个文件：{first_file}")
        print()
        print("  这是提醒不是判决：逐条看命中处是「真实现」「只写了文案」还是「注释提到上游名」。")
        print("  确认真已实现的，改 scripts/migration_manifest.py 里的 status 与 verify，")
        print("  再跑 scripts/gen_migration_doc.py 重新生成清单。")
        print("  已有部分代码但未完成的标「部分移植」并填 verify，不要留在「未移植」。")
        if unprobed:
            print(f"\n  另有 {len(unprobed)} 项未配探针（无法自动检测，需人工判断）：")
            print("    " + "、".join(unprobed))
        if args.strict:
            return 1
        # 非 strict 下这是提醒而非判决，但必须留明确结论行：
        # 门禁按 fail-closed 校验最后一行（审计 D 的 P1-2）。
        print(
            f"\n[PASS] 检查已执行；{len(stale)} 项标「未移植」的条目命中源码符号，"
            "见上方提醒（非 strict 模式不判失败）"
        )
        return 0

    print(f"[PASS] 未移植项与源码状态一致（{len(unprobed)} 项无探针，未覆盖）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
