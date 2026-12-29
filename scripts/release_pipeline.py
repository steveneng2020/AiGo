#!/usr/bin/env python3
"""本地端到端发布流水线：并行静态门禁 + fast_release，再复核新鲜度并归档。"""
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
APK = ROOT / "app/build/outputs/apk/universal/release/app-universal-release.apk"


def _sha256(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def _run(command: list[str], env: dict[str, str] | None = None) -> int:
    return subprocess.run(command, cwd=ROOT, env=env).returncode


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version", help="版本名，不含 v，如 1.0.1-rc2")
    parser.add_argument("--summary", required=True, help="归档文件名里的主要更新摘要")
    parser.add_argument("--archive-root", default=str(ROOT.parent / "安装包"), help="统一 APK 归档目录；宿主映射为 /storage/emulated/0/Download/AiGo/AiGo开发/安装包")
    args = parser.parse_args()

    if not re.fullmatch(r"\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?", args.version):
        parser.error("版本名格式不正确")
    summary = args.summary.strip()
    if not summary or re.search(r'[\\/:*?"<>|\x00-\x1f]', summary):
        parser.error("归档摘要不能为空，且不能包含路径或控制字符")

    started = time.monotonic()
    env = dict(os.environ)
    env.setdefault("JAVA_HOME", "/usr/lib/jvm/java-17-openjdk")
    env["PATH"] = f"{env['JAVA_HOME']}/bin:{env.get('PATH', '')}"
    env.setdefault("ANDROID_HOME", env.get("ANDROID_SDK_ROOT", "/root/android/sdk"))

    gate_lines: list[str] = []
    gate_command = [sys.executable, str(ROOT / "scripts/run_quality_gate.py"), "--defer-build-freshness"]
    gate = subprocess.Popen(
        gate_command,
        cwd=ROOT,
        env=env,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        errors="replace",
    )

    def pump_gate() -> None:
        assert gate.stdout is not None
        for line in gate.stdout:
            gate_lines.append(line)

    reader = threading.Thread(target=pump_gate, daemon=True)
    reader.start()
    build_rc = _run(
        [sys.executable, str(ROOT / "scripts/fast_release.py"), args.version],
        env=env,
    )
    gate_rc = gate.wait()
    reader.join(timeout=10)
    print("\n== 并行静态门禁输出 ==")
    print("".join(gate_lines).rstrip())
    if gate_rc != 0:
        print("[FAIL] 静态门禁失败；构建仍已并发完成，可按失败项修复后重跑。", file=sys.stderr)
        return 1
    if build_rc != 0:
        print(f"[FAIL] fast_release 失败（退出码 {build_rc}）", file=sys.stderr)
        return build_rc

    if _run([sys.executable, str(ROOT / "scripts/check_stale_build_artifacts.py")], env=env) != 0:
        print("[FAIL] 构建后产物新鲜度复核失败", file=sys.stderr)
        return 1

    code = subprocess.check_output(["git", "rev-list", "--count", "HEAD"], cwd=ROOT, text=True).strip()
    date = time.strftime("%Y%m%d")
    name = f"AiGo-universal-{args.version}-vc{code}-{date}-{summary}.apk"
    if not APK.is_file():
        print(f"[FAIL] 未找到构建产物：{APK}", file=sys.stderr)
        return 1
    digest = _sha256(APK)
    archive_root = Path(args.archive_root)
    destinations = [archive_root / name]
    for destination in destinations:
        destination.parent.mkdir(parents=True, exist_ok=True)
        if destination.exists():
            if _sha256(destination) != digest:
                print(f"[FAIL] 归档目标已存在且内容不同，拒绝覆盖：{destination}", file=sys.stderr)
                return 1
            continue
        shutil.copy2(APK, destination)
    elapsed = time.monotonic() - started
    print(f"\n[PASS] 端到端流水线通过：{time.strftime('%H:%M:%S')}，总耗时 {elapsed:.1f}s")
    print(f"APK: {APK}")
    print(f"SHA256: {digest}")
    for destination in destinations:
        print(f"归档: {destination}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
