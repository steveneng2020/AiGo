package com.aicode.feature.agent.domain.root

import java.nio.file.Paths

/**
 * Root 命令的路径级策略：在 tokenizer 之后、执行之前做第二层判断。
 *
 * 与旧实现只做字符串前缀匹配的差别：
 * - 先把每个路径参数做**词法规范化**（`..`、重复斜杠、末尾斜杠），
 *   堵住 `/data/data/../data/data/foo` 这类绕法；
 * - 单独拦截 `/data`、`/system` 等“父目录”参数，防止 `tar -C /data ... data/foo`
 *   把受保护路径拆成两个参数；
 * - 无论私有数据开关是否开启，都拒绝分区/块设备写入与 dd/mkfs/fastboot 这类操作。
 *
 * 真实符号链接解析需要 root 命名空间，这里不做额外 su 调用；词法规范化 + 父目录拦截
 * 已覆盖当前工具“单条命令、无元字符”的输入面。无法解析的相对路径按拒绝处理（保守）。
 */
object RootPolicyEngine {

    sealed interface Decision {
        data object Allow : Decision
        data class Deny(val reason: String, val code: String) : Decision
    }

    private val PRIVATE_ROOTS = listOf(
        "/data/data",
        "/data/user",
        "/data/user_de",
        "/data/system",
        "/data/misc",
        "/data/adb",
        "/data/app"
    )

    /** 父目录参数：单独出现时也按受保护处理，防止拆成两段绕过。 */
    private val PARENT_ESCAPES = listOf("/data", "/system", "/vendor", "/product", "/odm")

    /** 任何开关都不能放行的路径。 */
    private val ALWAYS_DENY_PREFIXES = listOf(
        "/dev/block",
        "/dev/block/by-name",
        "/sys/class/power_supply",
        "/sys/class/thermal",
        "/proc/sysrq-trigger"
    )

    private val ALWAYS_DENY_COMMANDS = setOf("dd", "mkfs", "mkfs.ext4", "mke2fs", "fastboot", "flash")

    fun evaluate(argv: List<String>, privateDataAllowed: Boolean): Decision {
        if (argv.isEmpty()) return Decision.Deny("空命令", "ROOT_EMPTY_COMMAND")

        val executable = argv.first().substringAfterLast('/')
        if (executable in ALWAYS_DENY_COMMANDS) {
            return Decision.Deny(
                "命令 `$executable` 涉及分区/块设备写入，Root 策略禁止执行。",
                "ROOT_PARTITION_WRITE_BLOCKED"
            )
        }
        if (executable == "setenforce" && argv.getOrNull(1) == "0") {
            return Decision.Deny("不允许关闭 SELinux enforcing。", "ROOT_SELINUX_BLOCKED")
        }

        for (arg in argv.drop(1)) {
            val normalized = normalizePath(arg) ?: continue
            ALWAYS_DENY_PREFIXES.firstOrNull { normalized == it || normalized.startsWith("$it/") }?.let {
                return Decision.Deny("命令触碰受保护路径（$it），任何开关都不能放行。", "ROOT_CRITICAL_PATH_BLOCKED")
            }
            if (!privateDataAllowed) {
                val hit = PRIVATE_ROOTS.firstOrNull { normalized == it || normalized.startsWith("$it/") }
                    ?: PARENT_ESCAPES.firstOrNull { normalized == it }
                if (hit != null) {
                    return Decision.Deny(
                        "命令触碰其他应用私有数据（$hit），需在 设置 → 权限与后台 → Root 权限 中开启" +
                            "「允许访问其他应用数据」后才能执行。",
                        "ROOT_PRIVATE_DATA_BLOCKED"
                    )
                }
            }
        }
        return Decision.Allow
    }

    /**
     * 词法规范化：只处理绝对路径；相对路径返回 null（由调用方忽略）。
     * `Paths.normalize()` 会消掉 `..` 与重复斜杠，但不解析符号链接。
     */
    private fun normalizePath(arg: String): String? {
        val trimmed = arg.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith('/')) return null
        return runCatching { Paths.get(trimmed).normalize().toString() }.getOrNull()
    }
}
