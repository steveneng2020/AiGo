#!/usr/bin/env python3
"""本地快速发布流水线（提速专项 2026-12-26 固化）：全量单测 + armsolo 出包 ∥ 静态门禁。

达标口径（本机实测 496s=8m16s ≤10min）：
  - 先停空闲 Gradle daemon 释放内存（R8 失速主因是 swap，不是 CPU）；
  - 单 Gradle 串行跑 :app:testUniversalDebugUnitTest + :app:assembleArmsoloRelease
    （单测 2 fork×1g、workers.max=4，见 gradle.properties / app/build.gradle.kts）；
  - 静态门禁 python 并行（~65s，不在关键路径）；
  - 归档**仅 arm64** 到统一安装包目录 `~/workspace/安装包/`（宿主映射为 `/storage/emulated/0/Download/AiGo/AiGo开发/安装包`）。

与 release_pipeline.py 的区别：后者出 universal；两者都只写统一安装包目录。
"""
from __future__ import annotations

import argparse
import hashlib
import os
import re
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APK = ROOT / "app/build/outputs/apk/armsolo/release/app-armsolo-release.apk"


def _sha256(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--summary", required=True, help="归档文件名里的主要更新摘要")
    parser.add_argument("--archive-root", default=str(ROOT.parent / "安装包"))
    parser.add_argument("--skip-stop-daemons", action="store_true")
    args = parser.parse_args()
    summary = args.summary.strip()
    if not summary or re.search(r'[\\/:*?"<>|\x00-\x1f]', summary):
        parser.error("归档摘要不能为空，且不能包含路径或控制字符")

    started = time.monotonic()
    env = dict(os.environ)
    env.setdefault("JAVA_HOME", "/usr/lib/jvm/java-17-openjdk")
    env["PATH"] = f"{env['JAVA_HOME']}/bin:{env.get('PATH', '')}"
    env.setdefault("ANDROID_HOME", env.get("ANDROID_SDK_ROOT", "/root/android/sdk"))
    env.setdefault("JAVA_TOOL_OPTIONS", "-Dorg.gradle.native=false")

    if not args.skip_stop_daemons:
        subprocess.run(["sh", "gradlew", "--stop"], cwd=ROOT, env=env,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    subprocess.run([sys.executable, str(ROOT / "scripts" / "check_release_preflight.py")],
                   cwd=ROOT, env=env, check=True)

    gate_lines: list[str] = []
    gate = subprocess.Popen(
        [sys.executable, str(ROOT / "scripts/run_quality_gate.py"), "--defer-build-freshness"],
        cwd=ROOT, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True, errors="replace",
    )

    def pump() -> None:
        assert gate.stdout is not None
        for line in gate.stdout:
            gate_lines.append(line)

    reader = threading.Thread(target=pump, daemon=True)
    reader.start()
    build_rc = subprocess.run(
        ["sh", "gradlew", ":app:testUniversalDebugUnitTest", ":app:assembleArmsoloRelease",
         "--offline", "--console=plain"],
        cwd=ROOT, env=env,
    ).returncode
    gate_rc = gate.wait()
    reader.join(timeout=10)
    print("\n== 并行静态门禁输出 ==\n" + "".join(gate_lines).rstrip())
    if gate_rc != 0 or build_rc != 0:
        print(f"[FAIL] gate_rc={gate_rc} build_rc={build_rc}", file=sys.stderr)
        return 1
    if subprocess.run([sys.executable, str(ROOT / "scripts/check_stale_build_artifacts.py")],
                      cwd=ROOT, env=env).returncode != 0:
        print("[FAIL] 构建后产物新鲜度复核失败", file=sys.stderr)
        return 1

    code = subprocess.check_output(["git", "rev-list", "--count", "HEAD"], cwd=ROOT, text=True).strip()
    changelog = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
    m = re.search(r"^## (v[0-9.]+(?:-[0-9A-Za-z.-]+)?) —", changelog, re.M)
    version = m.group(1)[1:] if m else "0.0.0"
    meta = ROOT / "app/build/outputs/apk/armsolo/release/output-metadata.json"
    import json
    vc = json.loads(meta.read_text())["elements"][0]["versionCode"]
    if str(vc) != code:
        print(f"[FAIL] versionCode {vc} != git 提交数 {code}，错位重出", file=sys.stderr)
        return 1
    digest = _sha256(APK)
    name = f"AiGo-arm64-{version}-vc{code}-{time.strftime('%Y%m%d')}-{summary}.apk"
    dest = Path(args.archive_root) / name
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists() and _sha256(dest) != digest:
        print(f"[FAIL] 归档目标已存在且内容不同，拒绝覆盖：{dest}", file=sys.stderr)
        return 1
    shutil.copy2(APK, dest)
    elapsed = time.monotonic() - started
    print(f"\n[PASS] 快速流水线：总耗时 {elapsed:.1f}s（{elapsed/60:.1f}min），vc{code}")
    print(f"SHA256: {digest}\n归档: {dest}")
    return 0


if __name__ == "__main__":
    sys.exit(main())