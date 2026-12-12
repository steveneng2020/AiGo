"""快速构建入口的离线回归测试；不调用 Gradle、不读取签名文件。"""
import contextlib
import io
import os
import sys
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import check_stale_build_artifacts as freshness
import fast_release as release


class FastReleaseTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.apk = self.root / 'signed.apk'
        self.make_apk()
        mapping = self.root / 'mapping.txt'
        mapping.write_text('# compiler: R8\n')
        self.enterContext(patch.multiple(release, ROOT=self.root, APK=self.apk,
                                         IC=self.root, MAPPING=mapping))
        self.enterContext(contextlib.redirect_stdout(io.StringIO()))
        self.enterContext(contextlib.redirect_stderr(io.StringIO()))
        self.snapshot = self.enterContext(patch.object(release, 'snapshot', return_value=('abc', 'tree')))
        self.certs = f'Signer #1 certificate SHA-256 digest: {release.CERT}'
        self.enterContext(patch.object(release, 'output', side_effect=self.output))
        # 模拟 Gradle 的 plain 输出（包括测试源码复用）；真实子进程覆盖 stdout 和退出码处理。
        self.gradle = self.root / 'gradlew'
        self.gradle.write_text('''set -eu
case "$*" in
  *Debug*) exit 3;;
  *--no-build-cache*compileUniversalReleaseUnitTestKotlin*assembleUniversalRelease*) ;;
  *) exit 4;;
esac
echo '> Task :app:compileUniversalReleaseKotlin'
echo '> Task :app:compileUniversalReleaseUnitTestKotlin UP-TO-DATE'
echo '> Task :app:minifyUniversalReleaseWithR8'
echo '> Task :app:packageUniversalRelease'
''')

    def make_apk(self, arches=('arm', 'x86')):
        with zipfile.ZipFile(self.apk, 'w') as z:
            for arch in arches:
                z.writestr(f'assets/container/{arch}/alpine-rootfs.bin', 'fixture')
            for abi in ['arm64-v8a', 'x86_64']:
                z.writestr(f'lib/{abi}/libproot.so', 'fixture')

    def output(self, command, *args):
        return {
            'git': '42',
            'aapt2': "package: name='com.aigo' versionCode='42' versionName='1.2.3'",
            'apksigner': self.certs,
        }[Path(command).name]

    def build(self):
        return release.build('1.2.3', self.root, benchmark=True)

    def test_budget(self):
        with patch.object(release.time, 'monotonic', side_effect=[0, 1199, 0, 1200]):
            self.assertEqual(self.build(), 0)
            self.assertEqual(self.build(), 2)

    def test_cached_or_skipped_tasks_are_not_measurements(self):
        script = self.gradle.read_text()
        for task, suffix in [('compileUniversalReleaseKotlin', 'UP-TO-DATE'),
                             ('minifyUniversalReleaseWithR8', 'FROM-CACHE'),
                             ('packageUniversalRelease', 'SKIPPED')]:
            with self.subTest(task=task):
                self.gradle.write_text(script.replace(task, task + ' ' + suffix))
                with self.assertRaisesRegex(RuntimeError, '基准'):
                    self.build()

    def test_no_test_sources(self):
        self.gradle.write_text(self.gradle.read_text().replace('UP-TO-DATE', 'NO-SOURCE'))
        with self.assertRaisesRegex(RuntimeError, '单测源码'):
            self.build()

    def test_incremental_freshness_requires_both_markers(self):
        self.enterContext(patch.object(freshness, 'ROOT', self.root))
        self.enterContext(patch.object(sys, 'argv', ['check_stale_build_artifacts.py']))
        self.enterContext(patch.dict(os.environ, CI='false'))
        classes = self.root / 'app/build/tmp/kotlin-classes/universalRelease'
        module = classes / 'META-INF/app_universalRelease.kotlin_module'
        history = self.root / 'app/build/kotlin/compileUniversalReleaseKotlin/cacheable/last-build.bin'
        source = self.root / 'app/src/main/java/Example.kt'
        for path in [classes / 'pkg/Example.class', module, history, source]:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b'fixture')
        # 仅控制临时测试夹具时间，不碰工作区产物。
        os.utime(classes, (100, 100))
        os.utime(source, (200, 200))
        for a, b, expected in [(300, 100, 1), (100, 300, 1), (300, 300, 0)]:
            os.utime(history, (a, a))
            os.utime(module, (b, b))
            self.assertEqual(freshness.main(), expected)
        os.utime(source, (400, 400))
        self.assertEqual(freshness.main(), 1)

    def test_release_tests_follow_test_sources_not_implementation_mtime(self):
        self.enterContext(patch.object(freshness, 'ROOT', self.root))
        self.enterContext(patch.object(sys, 'argv', ['check_stale_build_artifacts.py']))
        self.enterContext(patch.dict(os.environ, CI='false'))
        base = self.root / 'app/build/tmp/kotlin-classes'
        main = base / 'universalRelease'
        tests = base / 'universalReleaseUnitTest'
        source = self.root / 'app/src/main/java/Example.kt'
        test = self.root / 'app/src/test/java/ExampleTest.kt'
        for path in [main / 'Example.class', tests / 'ExampleTest.class', source, test]:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b'fixture')
        for path, stamp in [(main, 400), (source, 300), (tests, 200), (test, 100)]:
            os.utime(path, (stamp, stamp))
        self.assertEqual(freshness.main(), 0)
        os.utime(test, (350, 350))
        self.assertEqual(freshness.main(), 1)

    def test_source_race(self):
        self.snapshot.side_effect = [('abc', 'before'), ('abc', 'after')]
        with self.assertRaisesRegex(RuntimeError, '工作树'):
            self.build()

    def test_wrong_version_or_signer(self):
        with self.assertRaisesRegex(RuntimeError, '身份'):
            release.verify_apk('1.2.3', '43', self.root)
        self.certs = self.certs.replace(release.CERT, 'a' * 64)
        with self.assertRaisesRegex(RuntimeError, '证书'):
            self.build()

    def test_missing_architecture(self):
        self.make_apk(['arm'])
        with self.assertRaisesRegex(KeyError, 'x86'):
            self.build()


if __name__ == '__main__':
    unittest.main()
