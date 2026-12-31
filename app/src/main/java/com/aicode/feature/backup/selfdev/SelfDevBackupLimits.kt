package com.aicode.feature.backup.selfdev

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** 备份导入读取上限：防止损坏或恶意归档把 metadata 或单行 JSONL 读进内存。 */
internal object SelfDevBackupLimits {
    const val MAX_METADATA_BYTES = 1L * 1024 * 1024
    const val MAX_LEGACY_SNAPSHOT_BYTES = 1L * 1024 * 1024
    const val MAX_JSONL_LINE_BYTES = 1L * 1024 * 1024

    fun readBounded(input: InputStream, limit: Long, what: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (total + n > limit) error("$what 超过读取上限（${limit / 1024} KB）")
            out.write(buffer, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    /** 逐行读取 UTF-8 文本，忽略空行；任意一行超过 [limit] 字节立即失败。 */
    fun jsonlLines(input: InputStream, limit: Long, what: String): Sequence<String> = sequence {
        val chunk = ByteArray(64 * 1024)
        val line = ByteArrayOutputStream(16 * 1024)
        fun fail(): Nothing = error("$what 超过单行读取上限（${limit / 1024} KB）")
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            var start = 0
            for (i in 0 until n) {
                if (chunk[i] == '\n'.code.toByte()) {
                    val len = i - start
                    if (line.size().toLong() + len > limit) fail()
                    line.write(chunk, start, len)
                    start = i + 1
                    if (line.size() > 0) {
                        yield(String(line.toByteArray(), Charsets.UTF_8))
                    }
                    line.reset()
                }
            }
            val tail = n - start
            if (line.size().toLong() + tail > limit) fail()
            line.write(chunk, start, tail)
        }
        if (line.size() > 0) {
            yield(String(line.toByteArray(), Charsets.UTF_8))
        }
    }
}
