#!/usr/bin/env python3
"""本机 Universal Release：同一变体编译主程序、单测源码并打签名包。"""
from __future__ import annotations

import argparse
import fcntl
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
APK = ROOT / 'app/build/outputs/apk/universal/release/app-universal-release.apk'
IC = ROOT / 'app/build/kotlin/compileUniversalReleaseKotlin/cacheable'
BUDGET = 30 * 60
# 本机已归档 AiGo 正式包的公开证书指纹，不能只验证 APK 自签名有效。
CERT = '01d6c139e25a1b5263def63a87b33fd81d369f740104c37706bcc4860e0d6007'
MAPPING = ROOT / 'app/build/outputs/mapping/universalRelease/mapping.txt'


def output(*cmd: str) -> str:
    return subprocess.check_output(cmd, cwd=ROOT, text=True).strip()


def snapshot() -> tuple[str, str]:
    # 临时 Git index，包含新增文件；不用 git status（同一脏文件再改一次仍然是 M）。
    return output('git', 'rev-parse', 'HEAD'), output(sys.executable, 'scripts/snapshot_tree.py')


def verify_apk(version: str, code: str, tools: Path) -> None:
    first = output(str(tools / 'aapt2'), 'dump', 'badging', str(APK)).splitlines()[0]
    expected = f"package: name='com.aigo' versionCode='{code}' versionName='{version}'"
    if not first.startswith(expected):
        raise RuntimeError(f'APK 身份与目标不一致：{first}')
    certs = output(str(tools / 'apksigner'), 'verify', '--print-certs', str(APK))
    if re.findall(r'^Signer #\d+ certificate SHA-256 digest: (\w+)', certs, re.M) != [CERT]:
        raise RuntimeError('签名证书与 AiGo 正式包不一致')
    with zipfile.ZipFile(APK) as archive:
        for arch, abi in [('arm', 'arm64-v8a'), ('x86', 'x86_64')]:
            for member in [f'assets/container/{arch}/alpine-rootfs.bin', f'lib/{abi}/libproot.so']:
                if not archive.getinfo(member).file_size:
                    raise RuntimeError(f'APK 内文件为空：{member}')
    with MAPPING.open('rb') as mapping:
        if mapping.readline().strip() != b'# compiler: R8':
            raise RuntimeError('未找到 R8 mapping 标识')
    print(first)
    print('正式证书、双架构镜像和 libproot、R8 mapping 检查通过')


def stop_gradle_daemons() -> None:
    """出包前停掉空闲 Gradle daemon 释放内存：设备内存紧张时 R8 会因 swap 慢数倍。"""
    try:
        subprocess.run(['sh', 'gradlew', '--stop'], cwd=ROOT, stdout=subprocess.DEVNULL,
                       stderr=subprocess.DEVNULL, timeout=60)
    except Exception:
        pass


def build(version: str, tools: Path, benchmark: bool = False) -> int:
    start = time.monotonic()
    before = snapshot()
    code = output('git', 'rev-list', '--count', 'HEAD')
    print(f'Universal Release | {before[0][:10]} | vc{code} | {version}', flush=True)
    if not (IC / 'last-build.bin').is_file():
        print('未发现主编译增量历史：首次建库可能超过 20 分钟。', flush=True)
    stop_gradle_daemons()
    # 堆与并发对齐 CI（-Xmx6144m / 4 workers）：本地 gradle.properties 的 3072m/2 workers
    # 在 R8 阶段会因内存不足 swap，实测同一个包从 5 分钟拖到 31 分钟。
    # 保留单 JVM；KGP 2.2.21 传统 in-process 路径会清除 IC 状态。
    # Build Tools API 已固化在 gradle.properties；此处不再重复传 -P，避免与普通 gradle
    # 命令的配置缓存属性集合不一致而互相击穿缓存。
    # 堆上限按可用内存收敛：heap 超过 MemAvailable 会触发 swap，R8/ASM 退化数倍
    # （实测 6144m 在 available≈4GB 时 R8 8m29 vs 内存充裕 5m45）。留 1GB 给系统/ Kotlin daemon。
    avail_mb = 6144
    try:
        for line in Path('/proc/meminfo').read_text().splitlines():
            if line.startswith('MemAvailable:'):
                avail_mb = int(line.split()[1]) // 1024
                break
    except OSError:
        pass
    heap_mb = min(6144, max(2048, avail_mb - 1024))
    cmd = [
        'sh', 'gradlew', '--offline', '--profile', '--console=plain',
        '--max-workers=4',
        f'-Dorg.gradle.jvmargs=-Xmx{heap_mb}m -XX:MaxMetaspaceSize=1536m -XX:+UseParallelGC',
        *(['--no-build-cache'] if benchmark else []),
        '-Pkotlin.build.report.output=file',
        f'-PversionNameOverride={version}',
        ':app:compileUniversalReleaseUnitTestKotlin', ':app:assembleUniversalRelease',
    ]
    executed = set()
    test_status = None
    with subprocess.Popen(cmd, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, errors='replace') as proc:
        for line in proc.stdout:
            print(line, end='', flush=True)
            # 无 UP-TO-DATE、FROM-CACHE、SKIPPED 等后缀才计入实跑。
            task = re.fullmatch(r'> Task :app:(\w+)(?: (\S+))?', line.strip())
            if task and task[2] is None:
                executed.add(task[1])
            if task and task[1] == 'compileUniversalReleaseUnitTestKotlin':
                test_status = task[2] or 'EXECUTED'
        if proc.wait():
            raise subprocess.CalledProcessError(proc.returncode, cmd)
    if test_status not in ('EXECUTED', 'UP-TO-DATE', 'FROM-CACHE'):
        raise RuntimeError(f'未确认 Release 单测源码编译结果：{test_status}')
    print(f'Release 单测源码编译：{test_status}（未运行测试）')
    missing = {'compileUniversalReleaseKotlin', 'minifyUniversalReleaseWithR8',
               'packageUniversalRelease'} - executed
    if missing:
        print(f'不是完整变更计时样本，未实跑：{sorted(missing)}')
        if benchmark:
            raise RuntimeError('基准要求主编译、R8 和打包均实际执行')
    verify_apk(version, code, tools)
    if snapshot() != before:
        raise RuntimeError('构建期间 HEAD 或工作树发生变化，不能归档本次结果')
    with APK.open('rb') as stream:
        print(f'{APK}\nSHA256: {hashlib.file_digest(stream, "sha256").hexdigest()}')
    elapsed = time.monotonic() - start
    print(f'编译、打包、验签共 {elapsed:.1f}s（预算 {BUDGET}s）。')
    if elapsed >= BUDGET:
        print('构建成功但超时；检查 build/reports/profile/ 和 build/reports/kotlin-build/。', file=sys.stderr)
        return 2
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('version', help='版本名，不含 v，如 1.0.0-rc3')
    parser.add_argument('--benchmark', action='store_true', help='禁用 Gradle 输出缓存，拒绝主编译、R8 或打包空跑')
    args = parser.parse_args()
    if not re.fullmatch(r'\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?', args.version):
        parser.error('版本名格式不正确')
    env = os.environ
    env.setdefault('JAVA_HOME', '/usr/lib/jvm/java-17-openjdk')
    env['PATH'] = env['JAVA_HOME'] + '/bin:' + env['PATH']
    sdk = env.setdefault('ANDROID_HOME', env.get('ANDROID_SDK_ROOT', '/root/android/sdk'))
    tools = Path(sdk) / 'build-tools' / '35.0.0'
    if '-Dorg.gradle.native=false' not in env.get('JAVA_TOOL_OPTIONS', '').split():
        env['JAVA_TOOL_OPTIONS'] = (env.get('JAVA_TOOL_OPTIONS', '') + ' -Dorg.gradle.native=false').strip()
    for path in [ROOT / 'app/keystore.properties', tools / 'aapt2', tools / 'apksigner']:
        if not path.is_file():
            parser.error(f'本机缺少 {path}')
    subprocess.run([sys.executable, str(ROOT / 'scripts' / 'check_release_preflight.py')], cwd=ROOT, check=True)
    lock = ROOT / '.gradle/fast-release.lock'
    lock.parent.mkdir(exist_ok=True)
    with lock.open('a') as handle:
        try:
            # Android PRoot 不支持 flock；POSIX 记录锁随进程退出释放。
            fcntl.lockf(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            parser.error('此工作区已有快速出包任务，请勿并行构建')
        return build(args.version, tools, args.benchmark)


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (OSError, RuntimeError, subprocess.CalledProcessError, zipfile.BadZipFile, KeyError) as exc:
        sys.exit(f'[FAIL] {exc}')
