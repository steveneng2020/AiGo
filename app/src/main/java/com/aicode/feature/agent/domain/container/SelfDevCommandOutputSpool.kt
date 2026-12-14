package com.aicode.feature.agent.domain.container

import java.io.BufferedWriter
import java.io.File

/**
 * 容器命令完整输出的旁路落盘。
 *
 * 喂给模型的文本仍按头尾限幅，避免超大输出撑爆上下文；但被丢掉的中段会逐行写进
 * `.aicode/tool-output/`，模型需要时可用 read 工具回看全文，用户也不必只面对一行
 * 「已省略 N 字符」。未发生截断时文件会被删掉，不给每个命令都留垃圾。
 */
internal class SelfDevCommandOutputSpool private constructor(
    private val file: File,
    private val writer: BufferedWriter
) {
    fun writeLine(text: String) {
        runCatching {
            writer.write(text)
            writer.newLine()
        }
    }

    /** 按需保留：未截断就删文件；返回容器内可读路径。 */
    fun finish(truncated: Boolean): String? {
        runCatching { writer.flush() }
        runCatching { writer.close() }
        if (!truncated) {
            file.delete()
            return null
        }
        return "~/.aicode/tool-output/${file.name}"
    }

    fun discard() {
        runCatching { writer.close() }
        file.delete()
    }

    companion object {
        fun create(aicodeDir: File, prefix: String): SelfDevCommandOutputSpool? = runCatching {
            val dir = File(aicodeDir, "tool-output")
            if (!dir.exists() && !dir.mkdirs()) return@runCatching null
            val file = File(dir, "$prefix-${System.currentTimeMillis()}.log")
            SelfDevCommandOutputSpool(file, file.bufferedWriter())
        }.getOrNull()
    }
}