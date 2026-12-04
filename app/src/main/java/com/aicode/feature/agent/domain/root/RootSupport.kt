package com.aicode.feature.agent.domain.root

import com.aicode.core.util.FileLogger
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 跨模块共用的 su 定位与命令执行。
 *
 * 单独抽出来是因为至少两条链路要用：RootManager（工具层直接执行）和后续的
 * 虚拟屏通道（用 root 包住 app_process 启动）。两者对超时与错误处理的要求不同，
 * 但都需要「先找到 su 在哪」和「不被管道写满卡死」。
 *
 * ## 为什么要有这一层而不是直接 ProcessBuilder("su", "-c", cmd)
 *
 * 三个坑：
 * 1. **su 的位置因 root 方案而异**：Magisk / KernelSU / APatch 各不相同。
 * 2. **输出多时管道会写满**：先 `waitFor` 再读流会死锁，读线程必须先起来。
 * 3. **su 会挂起等授权弹窗**：探测阶段不设超时会永远卡住。
 */
object RootSupport {

    private const val TAG = "RootSupport"

    /**
     * su 的常见路径，按可能性排序。
     *
     * Magisk 一般是 /system/bin/su（指向 /product/bin/su）；
     * KernelSU 在 /data/adb/ksu/bin/su；APatch 在 /data/adb/ap/bin/su；
     * 少数老方案放 /sbin/su 或 /su/bin/su。
     */
    private val CANDIDATES = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/product/bin/su",
        "/sbin/su",
        "/su/bin/su",
        "/debug_ramdisk/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su"
    )

    /** 返回第一个可执行的 su；都没有则返回 null。 */
    fun findSu(): String? = CANDIDATES.firstOrNull { path ->
        runCatching { File(path).canExecute() }.getOrDefault(false)
    }

    /** 一条命令的执行结果。 */
    data class Result(val output: String, val exitCode: Int, val elapsedMs: Long)

    /**
     * 跑 `su -c <command>` 并把 stderr 合进 stdout。
     *
     * 合并 stderr 是刻意的：很多工具的报错才是最有用的信息，分两份流反而丢上下文。
     *
     * @param timeoutMs 超时后强制 destroy 并抛 [TimeoutException]。
     */
    @Throws(TimeoutException::class)
    fun exec(suPath: String, command: String, timeoutMs: Long): Result {
        val start = System.currentTimeMillis()
        val proc = ProcessBuilder(suPath, "-c", command)
            .redirectErrorStream(true)
            .start()

        val out = StringBuilder()
        // 读线程必须先起来：命令输出多时管道会写满，先 waitFor 会死锁。
        val reader = Thread {
            runCatching {
                proc.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n <= 0) break
                        synchronized(out) { out.append(buf, 0, n) }
                    }
                }
            }.onFailure { FileLogger.w(TAG, "读取 root 命令输出失败", it) }
        }.apply { isDaemon = true; start() }

        val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            proc.destroyForcibly()
            runCatching { reader.join(500) }
            throw TimeoutException("命令超时（${timeoutMs}ms）：${command.take(80)}")
        }
        reader.join(1_000)
        val text = synchronized(out) { out.toString() }
        val elapsed = System.currentTimeMillis() - start
        FileLogger.d(TAG, "root exec exit=${proc.exitValue()} ${elapsed}ms")
        return Result(text, proc.exitValue(), elapsed)
    }
}

/** root 命令超时。 */
class TimeoutException(message: String) : Exception(message)
