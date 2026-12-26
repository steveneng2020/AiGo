package com.aicode.feature.agent.domain.root

import java.io.File
import java.nio.file.Paths
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * [RootPolicyEngine] 之后的第三层判断：把「破坏性但可恢复」的操作改写成可恢复形态，
 * 把会让设备直接不可用的操作拒绝掉。
 *
 * - rm 永不真删：改写成移入隔离区的批次 mv + manifest，`undo <batch>` 可恢复；
 * - rm / setprop / pm uninstall 默认 dry-run，confirm=1 才真正执行；
 * - kill/stop/force-stop 作用于关键系统进程时无论 confirm 与否都拒绝。
 *
 * Root 通道只接受单条命令（见 [RootTokenizer]），而隔离/恢复天然是多步动作，
 * 所以 [GuardDecision.Quarantine] 用有序 steps 表达，由调用方逐条执行、失败即停。
 * 本对象只通过注入的 [Shell] 做只读探测（cat/test），写动作全部留在 steps 里；
 * 不发出任何 setenforce/supolicy 调用。
 */
object RootSafetyGuard {

    const val TRASH_ROOT = "/data/local/tmp/aigo-root-trash"

    private const val CRITICAL_PROCESS_CODE = "ROOT_CRITICAL_PROCESS_BLOCKED"

    /** Root 命令执行通道：生产由 RootManager 提供，测试注入 fake。 */
    fun interface Shell {
        suspend fun exec(argv: List<String>): RootSupport.Result
    }

    sealed interface GuardDecision {
        data object Allow : GuardDecision
        data class DryRun(val preview: String) : GuardDecision
        data class Deny(val reason: String, val code: String) : GuardDecision

        /** steps 逐条执行；hint 在全部成功后附进输出（批次号与恢复方法）。 */
        data class Quarantine(
            val steps: List<List<String>>,
            val batchId: String,
            val hint: String
        ) : GuardDecision
    }

    private val CRITICAL_PROCESSES = setOf(
        "init", "zygote", "zygote64", "system_server", "surfaceflinger",
        "servicemanager", "logd", "vold", "netd"
    )

    /** 伪文件系统与只读运行时挂载不支持隔离移动。 */
    private val UNMOVABLE_ROOTS = listOf("/proc", "/sys", "/dev", "/apex")

    private val BATCH_ID_PATTERN = Regex("[A-Za-z0-9_-]+")

    suspend fun guard(
        argv: List<String>,
        confirm: Boolean,
        shell: Shell,
        stagingDir: File
    ): GuardDecision {
        if (argv.isEmpty()) return GuardDecision.Allow
        val executable = argv.first().substringAfterLast('/')
        if (executable == "undo" || executable == "root-undo") return undo(argv, shell)
        criticalProcessDeny(argv, executable, shell)?.let { return it }
        return when {
            executable == "rm" -> rm(argv, confirm, stagingDir)
            executable == "setprop" ->
                propSet(argv.getOrNull(1), argv.drop(2).joinToString(" "), confirm)
            executable == "prop" && argv.getOrNull(1) == "set" ->
                propSet(argv.getOrNull(2), argv.drop(3).joinToString(" "), confirm)
            executable == "pm" && argv.getOrNull(1) == "uninstall" -> pmUninstall(argv, confirm)
            else -> GuardDecision.Allow
        }
    }

    private fun rm(argv: List<String>, confirm: Boolean, stagingDir: File): GuardDecision {
        val rawTargets = mutableListOf<String>()
        var endOfFlags = false
        for (arg in argv.drop(1)) {
            when {
                endOfFlags -> rawTargets.add(arg)
                arg == "--" -> endOfFlags = true
                arg.startsWith("-") && arg.length > 1 -> Unit
                else -> rawTargets.add(arg)
            }
        }
        if (rawTargets.isEmpty()) return GuardDecision.Allow

        val targets = mutableListOf<String>()
        for (raw in rawTargets) {
            val normalized = runCatching { Paths.get(raw).normalize().toString() }.getOrNull()
            if (normalized == null || !normalized.startsWith("/")) {
                return GuardDecision.Deny(
                    "隔离删除只支持绝对路径（相对路径在 su 下无法确定原位置，无法保证可恢复）：$raw",
                    "ROOT_TRASH_RELATIVE_PATH"
                )
            }
            if (normalized == "/" || normalized.count { it == '/' } == 1) {
                return GuardDecision.Deny(
                    "隔离删除不支持系统顶层目录：$normalized",
                    "ROOT_TRASH_CRITICAL_PATH"
                )
            }
            if (UNMOVABLE_ROOTS.any { normalized.startsWith("$it/") }) {
                return GuardDecision.Deny(
                    "伪文件系统/只读挂载不支持隔离删除：$normalized",
                    "ROOT_TRASH_CRITICAL_PATH"
                )
            }
            if (conflictsWithTrash(normalized)) {
                return GuardDecision.Deny(
                    "目标是隔离区自身或其上级目录，拒绝执行：$normalized",
                    "ROOT_TRASH_SELF_DELETE"
                )
            }
            if (normalized !in targets) targets.add(normalized)
        }

        val names = targets.map { it.substringAfterLast('/') }
        if (names.size != names.toSet().size) {
            return GuardDecision.Deny(
                "多个目标同名，移入同一隔离批次会互相覆盖造成数据丢失，请拆成多次调用。",
                "ROOT_TRASH_NAME_CONFLICT"
            )
        }

        if (!confirm) {
            return GuardDecision.DryRun(
                "[dry-run] rm 不会真删。confirm=1 后以下目标将被移入隔离区 $TRASH_ROOT/<批次>/，" +
                    "可用 `undo <批次>` 恢复：\n" +
                    targets.joinToString("\n") { "- $it" } +
                    "\n本次调用未执行任何写操作。"
            )
        }

        val batchId = newBatchId()
        val batchDir = "$TRASH_ROOT/$batchId"
        val manifest = buildJsonObject {
            put("batch", batchId)
            put("createdAt", System.currentTimeMillis())
            putJsonArray("entries") {
                for (target in targets) {
                    addJsonObject {
                        put("original", target)
                        put("trash", "$batchDir/${target.substringAfterLast('/')}")
                    }
                }
            }
        }
        // manifest 先于 mv 落盘：mv 部分失败时 undo 仍能恢复已移入的部分。
        val staging = File(stagingDir, "root-trash-manifest-$batchId.json")
        staging.writeText(manifest.toString())
        val steps = listOf(
            listOf("mkdir", "-p", batchDir),
            listOf("cp", staging.absolutePath, "$batchDir/manifest.json"),
            listOf("mv") + targets + batchDir
        )
        return GuardDecision.Quarantine(
            steps = steps,
            batchId = batchId,
            hint = "已移入 root 隔离批次 $batchId（未真删）。恢复：Root 命令 `undo $batchId`；" +
                "manifest：$batchDir/manifest.json"
        )
    }

    private suspend fun undo(argv: List<String>, shell: Shell): GuardDecision {
        val batch = argv.getOrNull(1)
        if (argv.size != 2 || batch == null || !batch.matches(BATCH_ID_PATTERN)) {
            return GuardDecision.Deny(
                "用法：undo <批次>（批次号见 rm 执行结果提示）。",
                "ROOT_TRASH_UNDO_USAGE"
            )
        }
        val batchDir = "$TRASH_ROOT/$batch"
        val manifestPath = "$batchDir/manifest.json"
        val read = shell.exec(listOf("cat", manifestPath))
        if (read.exitCode != 0) {
            return GuardDecision.Deny(
                "隔离批次 $batch 不存在或已恢复。",
                "ROOT_TRASH_BATCH_NOT_FOUND"
            )
        }
        val entries = runCatching {
            Json.parseToJsonElement(read.output).jsonObject["entries"]!!.jsonArray
        }.getOrNull()
            ?: return GuardDecision.Deny(
                "隔离 manifest 损坏：$manifestPath",
                "ROOT_TRASH_MANIFEST_CORRUPT"
            )

        val steps = mutableListOf<List<String>>()
        val restored = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for (entry in entries) {
            val obj = runCatching { entry.jsonObject }.getOrNull()
                ?: return GuardDecision.Deny(
                    "隔离 manifest 条目非法，拒绝恢复：$manifestPath",
                    "ROOT_TRASH_MANIFEST_CORRUPT"
                )
            val original = runCatching { obj["original"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            val trash = runCatching { obj["trash"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            if (original == null || trash == null ||
                !original.startsWith("/") || original.count { it == '/' } < 2 ||
                conflictsWithTrash(original) || !trash.startsWith("$batchDir/")
            ) {
                return GuardDecision.Deny(
                    "隔离 manifest 条目非法，拒绝恢复：$manifestPath",
                    "ROOT_TRASH_MANIFEST_CORRUPT"
                )
            }
            if (shell.exec(listOf("test", "-e", trash)).exitCode != 0) {
                missing.add(original)
                continue
            }
            steps.add(listOf("mkdir", "-p", original.substringBeforeLast('/')))
            steps.add(listOf("mv", trash, original))
            restored.add(original)
        }
        // 只删除本工具自己的 manifest 元数据，不是用户数据；放在最后保证恢复成功才清批次。
        steps.add(listOf("rm", "-f", manifestPath))
        val hint = buildString {
            append("隔离批次 $batch 已恢复 ${restored.size} 个文件")
            if (restored.isNotEmpty()) {
                append("：\n").append(restored.joinToString("\n") { "- $it" })
            }
            if (missing.isNotEmpty()) {
                append("\n以下条目在隔离区中不存在（删除时可能未移入成功），已跳过：\n")
                append(missing.joinToString("\n") { "- $it" })
            }
            append("\nmanifest 已清理。")
        }
        return GuardDecision.Quarantine(steps = steps, batchId = batch, hint = hint)
    }

    private suspend fun criticalProcessDeny(
        argv: List<String>,
        executable: String,
        shell: Shell
    ): GuardDecision.Deny? {
        when (executable) {
            "kill" -> {
                val targets = mutableListOf<String>()
                var i = 1
                var signalParsed = false
                while (i < argv.size) {
                    val arg = argv[i]
                    // 只有首个 dash token 是信号；其后的 -1 这类是 pid（进程组），不能当信号跳过。
                    if (!signalParsed && arg.startsWith("-")) {
                        signalParsed = true
                        if (arg == "-s" || arg == "-n") i++
                    } else {
                        targets.add(arg)
                    }
                    i++
                }
                for (target in targets) {
                    val pid = target.toLongOrNull()
                    if (pid == null) {
                        if (target in CRITICAL_PROCESSES) return criticalDeny(target, null)
                        continue
                    }
                    if (pid <= 0L) {
                        return GuardDecision.Deny(
                            "kill $pid 作用于进程组或全部进程，可能击垮整个系统，拒绝执行。",
                            CRITICAL_PROCESS_CODE
                        )
                    }
                    val comm = shell.exec(listOf("cat", "/proc/$pid/comm"))
                    // 解析失败说明进程已不存在，无需保护；解析成功才按名称判定。
                    if (comm.exitCode == 0 && comm.output.trim() in CRITICAL_PROCESSES) {
                        return criticalDeny(comm.output.trim(), pid)
                    }
                }
            }
            "killall", "pkill" -> {
                for (name in argv.drop(1).filter { !it.startsWith("-") }) {
                    // 前缀也拦：pkill/killall 的 zyg、zygote 等写法会命中 zygote64。
                    val hit = CRITICAL_PROCESSES.firstOrNull { it == name || it.startsWith(name) }
                    if (hit != null) return criticalDeny(hit, null)
                }
            }
            "stop" -> {
                val service = argv.getOrNull(1)
                if (service == null) {
                    return GuardDecision.Deny(
                        "stop 不带参数会停止整个运行时（zygote/system_server），拒绝执行。",
                        CRITICAL_PROCESS_CODE
                    )
                }
                if (service in CRITICAL_PROCESSES) return criticalDeny(service, null)
            }
            "force-stop" -> forceStopDeny(argv.getOrNull(1))?.let { return it }
            "am" -> {
                if (argv.getOrNull(1) == "force-stop") {
                    val rest = argv.drop(2)
                    val pkg = if (rest.firstOrNull() == "--user") rest.getOrNull(2) else rest.firstOrNull()
                    forceStopDeny(pkg)?.let { return it }
                }
            }
        }
        return null
    }

    private fun forceStopDeny(pkg: String?): GuardDecision.Deny? {
        if (pkg == null) return null
        if (pkg == "android") {
            return GuardDecision.Deny(
                "force-stop android 包会杀死 system_server（系统主进程），拒绝执行。",
                CRITICAL_PROCESS_CODE
            )
        }
        if (pkg in CRITICAL_PROCESSES) return criticalDeny(pkg, null)
        return null
    }

    private fun criticalDeny(name: String, pid: Long?): GuardDecision.Deny =
        GuardDecision.Deny(
            "进程 $name${if (pid != null) "（pid $pid）" else ""} 是关键系统进程，" +
                "杀死/停止它会导致设备不可用，拒绝执行。",
            CRITICAL_PROCESS_CODE
        )

    private fun propSet(key: String?, value: String, confirm: Boolean): GuardDecision {
        if (key == null) return GuardDecision.Allow
        if (!confirm) {
            return GuardDecision.DryRun(
                "[dry-run] 将设置系统属性 $key=$value。本次调用未做任何修改；传 confirm=1 才真正执行。"
            )
        }
        return GuardDecision.Allow
    }

    private fun pmUninstall(argv: List<String>, confirm: Boolean): GuardDecision {
        val rest = argv.drop(2)
        var pkg: String? = null
        var i = 0
        while (i < rest.size) {
            val arg = rest[i]
            when {
                arg == "--user" -> i++
                arg.startsWith("-") -> Unit
                else -> {
                    pkg = arg
                    break
                }
            }
            i++
        }
        if (pkg == null) return GuardDecision.Allow
        if (!confirm) {
            return GuardDecision.DryRun(
                "[dry-run] 将卸载应用 $pkg。本次调用未执行卸载；传 confirm=1 才真正执行。"
            )
        }
        return GuardDecision.Allow
    }

    private fun conflictsWithTrash(path: String): Boolean =
        path == TRASH_ROOT || path.startsWith("$TRASH_ROOT/") || TRASH_ROOT.startsWith("$path/")

    private fun newBatchId(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "$stamp-${UUID.randomUUID().toString().take(4)}"
    }
}