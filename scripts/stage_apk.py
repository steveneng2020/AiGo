#!/usr/bin/env python3
"""Stage and verify an APK before handing it to the Android host.

The container cannot install into the host directly. This command copies the verified
APK to a stable ``~/.aicode`` staging directory, writes a manifest, and prints the
single Root copy command for ``/data/local/tmp``. FUSE-backed media paths are rejected
so an old inode cannot be mistaken for the newly built APK.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_DESTINATION = Path.home() / ".aicode" / "apk-staging"
FUSE_PREFIXES = (
    Path("/data/media/0"),
    Path("/storage/emulated/0"),
)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def tool(name: str) -> Path:
    sdk = Path(os.environ.get("ANDROID_HOME", os.environ.get("ANDROID_SDK_ROOT", "/root/android/sdk")))
    candidate = sdk / "build-tools" / "35.0.0" / name
    if candidate.is_file():
        return candidate
    found = shutil.which(name)
    if found:
        return Path(found)
    raise RuntimeError(f"找不到 {name}，请配置 ANDROID_HOME")


def badging(apk: Path) -> tuple[str, str, str]:
    result = subprocess.run(
        [str(tool("aapt2")), "dump", "badging", str(apk)],
        text=True,
        capture_output=True,
    )
    if result.returncode != 0 or not result.stdout:
        raise RuntimeError(f"aapt2 无法解析 APK：{result.stderr.strip()}")
    first = result.stdout.splitlines()[0]
    match = re.search(
        r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",
        first,
    )
    if not match:
        raise RuntimeError(f"APK badging 缺少包名/版本字段：{first}")
    return match.group(1), match.group(2), match.group(3)


def signer(apk: Path) -> str:
    result = subprocess.run(
        [str(tool("apksigner")), "verify", "--print-certs", str(apk)],
        text=True,
        capture_output=True,
    )
    if result.returncode != 0:
        raise RuntimeError(f"apksigner 校验失败：{result.stdout}{result.stderr}")
    match = re.search(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)$", result.stdout, re.M)
    if not match:
        raise RuntimeError("apksigner 未返回签名证书 SHA-256")
    return match.group(1)


def ensure_not_fuse(path: Path) -> None:
    resolved = path.expanduser().resolve()
    for prefix in FUSE_PREFIXES:
        try:
            resolved.relative_to(prefix)
        except ValueError:
            continue
        raise RuntimeError(
            f"拒绝使用 FUSE 媒体路径 {resolved}；先写入 ~/.aicode，再用 Root 复制到 /data/local/tmp"
        )


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--destination-dir", type=Path, default=DEFAULT_DESTINATION)
    parser.add_argument("--name", help="目标文件名；缺省沿用源文件名")
    parser.add_argument("--expected-package", default="com.aigo")
    parser.add_argument("--expected-version-code")
    args = parser.parse_args()

    try:
        source = args.apk.expanduser().resolve()
        destination_dir = args.destination_dir.expanduser().resolve()
        ensure_not_fuse(destination_dir)
        if not source.is_file():
            raise RuntimeError(f"APK 不存在：{source}")
        if source.stat().st_size == 0:
            raise RuntimeError("APK 为空")
        package, version_code, version_name = badging(source)
        if package != args.expected_package:
            raise RuntimeError(f"包名不符：{package}，预期 {args.expected_package}")
        if args.expected_version_code and version_code != args.expected_version_code:
            raise RuntimeError(f"versionCode 不符：{version_code}，预期 {args.expected_version_code}")
        digest = sha256(source)
        certificate = signer(source)
        destination_dir.mkdir(parents=True, exist_ok=True)
        name = args.name or source.name
        if Path(name).name != name or not name.endswith(".apk"):
            raise RuntimeError("--name 必须是单层 .apk 文件名")
        destination = destination_dir / name
        with tempfile.NamedTemporaryFile(dir=destination_dir, prefix=f".{name}.", suffix=".tmp", delete=False) as tmp:
            temporary = Path(tmp.name)
        try:
            shutil.copy2(source, temporary)
            if temporary.stat().st_size != source.stat().st_size or sha256(temporary) != digest:
                raise RuntimeError("中转副本大小或 SHA-256 不一致")
            temporary.replace(destination)
        finally:
            temporary.unlink(missing_ok=True)
        manifest = destination.with_suffix(destination.suffix + ".json")
        payload = {
            "schemaVersion": 1,
            "source": str(source),
            "stagedApk": str(destination),
            "packageName": package,
            "versionCode": int(version_code),
            "versionName": version_name,
            "sizeBytes": destination.stat().st_size,
            "sha256": digest,
            "signerCertificateSha256": certificate,
            "rootCopyTarget": f"/data/local/tmp/{destination.name}",
        }
        manifest.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"[PASS] APK 已验证并暂存：{destination}")
        print(f"package={package} versionCode={version_code} versionName={version_name}")
        print(f"sizeBytes={payload['sizeBytes']} sha256={digest}")
        print(f"signerCertificateSha256={certificate}")
        print(f"manifest={manifest}")
        print(f"Root 后续单条命令：cp {destination} /data/local/tmp/{destination.name}")
        return 0
    except (OSError, RuntimeError, subprocess.SubprocessError) as exc:
        print(f"[FAIL] {exc}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
