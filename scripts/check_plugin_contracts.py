#!/usr/bin/env python3
"""插件契约对账：宿主实现 / SDK 声明 / 页面桥 / 清单 schema 四者必须一一对应。

## 为什么这是本项目最该门禁的地方

AiCode 的插件体系有两条独立的调用通道，两边的方法名必须严格对齐：

- **进程侧**：插件常驻子进程（JS / Python）通过 `hostCall(method)` 调宿主，
  分发分支在 `PluginHostApiDispatcher.dispatchInternal`，插件作者看到的声明在
  `plugins/sdk/types/host.d.ts` 的 `HostMethodMap`。
- **页面侧**：页面跑在 WebView 里通过 `window.aicode` 调宿主，分发在
  `PluginWebBridge` / `PluginOverlayBridge` / `PluginHostApiDispatcher` 三处，
  页面 SDK 声明在 `plugins/sdk/types/aicode.d.ts`。

漏改任一侧**不会编译报错**，只会在运行期抛 `METHOD_UNKNOWN` ——
用户点开插件页面才看到「方法不存在」，而这时包已经发出去了。
所以这项检查是硬门禁，不是可选项。

## 检查内容

依次调用仓库里既有的三个 node 脚本（它们各自是一件事的唯一事实源）：

1. `scripts/check-host-methods.mjs` —— 进程侧方法表 ↔ `host.d.ts`
2. `scripts/check-page-bridge.mjs` —— 页面桥分支 ↔ 页面 SDK 调用点
3. `scripts/check-plugin-manifests.mjs` —— 仓库内全部 `plugin.json` ↔ schema

## 依赖

需要 `node`。没有 node 时**判为失败**（fail-closed），不退化成「跳过即通过」——
CI 里一定有 node，本地缺 node 就该先装，而不是让门禁静默失效。
"""
from __future__ import annotations

import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

CHECKS = [
    ("host method table", "scripts/check-host-methods.mjs"),
    ("page bridge", "scripts/check-page-bridge.mjs"),
    ("plugin manifests", "scripts/check-plugin-manifests.mjs"),
]


def main() -> int:
    node = shutil.which("node")
    if node is None:
        print("[FAIL] 找不到 node，插件契约检查无法执行。")
        print("       这项检查不允许跳过：跳过等于放任运行期 METHOD_UNKNOWN。")
        print("       安装后重试：apk add nodejs / apt-get install nodejs")
        return 1

    failures = []
    for label, script in CHECKS:
        path = ROOT / script
        if not path.is_file():
            print(f"[FAIL] 缺少 {script}")
            failures.append(label)
            continue
        proc = subprocess.run([node, str(path)], cwd=ROOT, text=True, capture_output=True)
        output = (proc.stdout + proc.stderr).strip()
        if output:
            print(f"-- {label}: {output}")
        if proc.returncode != 0:
            failures.append(label)

    if failures:
        print()
        print("[FAIL] 插件契约不一致：" + "、".join(failures))
        print("       通常是改了宿主一侧却漏改 SDK 声明，或反之。")
        return 1

    print("[PASS] 插件契约一致：进程侧方法表、页面桥与清单 schema 全部对齐")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
