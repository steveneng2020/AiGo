package com.aicode.core.testenv

import java.io.File
import org.junit.Assume.assumeTrue

/**
 * Robolectric 用例的环境门禁。
 *
 * ## 为什么需要
 *
 * 本容器是跑在 Android 宿主上的 PRoot，`java.library.path` 指向 `/data/app`、`/system` 这类
 * Android 路径，而 conscrypt 的 uber 包里只有 `linux-x86_64` 的 JNI 库（没有 aarch64 版本）。
 * Robolectric 起来必抛 `UnsatisfiedLinkError`，且是在 `@Before` 之前，用例全部计为失败。
 *
 * 这些用例在标准 Linux（CI、普通开发机）上要真跑，所以用 `assumeTrue` 跳过而不是改成纯 JVM——
 * 改写成纯 JVM 会丢掉它们真正要验证的 Android 行为。
 *
 * ## 用法
 *
 * 在测试类的 companion object 里声明，`@BeforeClass` 才会让整类跳过（只报一条 skipped）：
 *
 * ```
 * private companion object {
 *     @JvmStatic
 *     @BeforeClass
 *     fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
 * }
 * ```
 */
object RobolectricEnvGuard {

    /**
     * 非标准 Linux 环境时跳过当前测试类。
     *
     * 判据取 `/system` 与 `java.library.path`：Android 上 `/system` 必然存在，PRoot 里
     * `java.library.path` 会带上 `/data/app`。两者任一命中都说明不是能跑 Robolectric 的环境。
     */
    @JvmStatic
    fun skipOnAndroidContainer() {
        val androidContainer = File("/system").exists() ||
            System.getProperty("java.library.path")?.contains("/data/app") == true
        assumeTrue(
            "Robolectric 仅支持标准 Linux/CI 环境（当前为 Android PRoot 容器，会 UnsatisfiedLinkError）",
            !androidContainer
        )
    }
}
