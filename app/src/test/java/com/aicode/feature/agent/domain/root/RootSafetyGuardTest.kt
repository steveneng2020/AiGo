package com.aicode.feature.agent.domain.root

import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RootSafetyGuardTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val shell = FakeShell()

    private class FakeShell : RootSafetyGuard.Shell {
        val executed = mutableListOf<List<String>>()
        val commByPid = mutableMapOf<String, String>()
        val files = mutableMapOf<String, String>()
        val existingPaths = mutableSetOf<String>()

        override suspend fun exec(argv: List<String>): RootSupport.Result {
            executed.add(argv)
            return when {
                argv.first() == "cat" && argv[1].startsWith("/proc/") -> {
                    val pid = argv[1].removePrefix("/proc/").substringBefore('/')
                    val name = commByPid[pid]
                    if (name != null) RootSupport.Result("$name\n", 0, 0)
                    else RootSupport.Result("cat: ${argv[1]}: No such file or directory", 1, 0)
                }
                argv.first() == "cat" -> {
                    val content = files[argv[1]]
                    if (content != null) RootSupport.Result(content, 0, 0)
                    else RootSupport.Result("cat: ${argv[1]}: No such file or directory", 1, 0)
                }
                argv.first() == "test" && argv.getOrNull(1) == "-e" ->
                    RootSupport.Result("", if (argv[2] in existingPaths) 0 else 1, 0)
                else -> RootSupport.Result("", 0, 0)
            }
        }
    }

    private suspend fun guard(argv: List<String>, confirm: Boolean = false): RootSafetyGuard.GuardDecision =
        RootSafetyGuard.guard(argv, confirm, shell, temp.root)

    private fun seedBatch(batch: String, vararg entries: Pair<String, String>) {
        val json = entries.joinToString(",") { (original, trash) ->
            """{"original":"$original","trash":"$trash"}"""
        }
        shell.files["${RootSafetyGuard.TRASH_ROOT}/$batch/manifest.json"] =
            """{"batch":"$batch","createdAt":1700000000000,"entries":[$json]}"""
        entries.forEach { shell.existingPaths.add(it.second) }
    }

    private fun denyCode(decision: RootSafetyGuard.GuardDecision): String? =
        (decision as? RootSafetyGuard.GuardDecision.Deny)?.code

    @Test
    fun `rm 默认 dry-run 且不执行任何命令`() = runTest {
        val decision = guard(listOf("rm", "-rf", "/data/local/tmp/x"))
        assertTrue(decision is RootSafetyGuard.GuardDecision.DryRun)
        val preview = (decision as RootSafetyGuard.GuardDecision.DryRun).preview
        assertTrue(preview.contains("/data/local/tmp/x"))
        assertTrue(preview.contains(RootSafetyGuard.TRASH_ROOT))
        assertTrue(shell.executed.isEmpty())
    }

    @Test
    fun `rm confirm 后改写为隔离移动并生成 manifest`() = runTest {
        val decision = guard(listOf("rm", "-rf", "/data/local/tmp/x"), confirm = true)
        val quarantine = decision as RootSafetyGuard.GuardDecision.Quarantine
        val batchDir = "${RootSafetyGuard.TRASH_ROOT}/${quarantine.batchId}"
        assertEquals(listOf("mkdir", "-p", batchDir), quarantine.steps[0])
        assertEquals("cp", quarantine.steps[1][0])
        assertEquals("$batchDir/manifest.json", quarantine.steps[1][2])
        assertEquals(listOf("mv", "/data/local/tmp/x", batchDir), quarantine.steps[2])
        assertTrue(quarantine.hint.contains("undo ${quarantine.batchId}"))

        val staging = File(quarantine.steps[1][1])
        assertTrue(staging.exists())
        val manifest = Json.parseToJsonElement(staging.readText()).jsonObject
        assertEquals(quarantine.batchId, manifest["batch"]!!.jsonPrimitive.content)
        assertTrue(manifest.containsKey("createdAt"))
        val entry = manifest["entries"]!!.jsonArray[0].jsonObject
        assertEquals("/data/local/tmp/x", entry["original"]!!.jsonPrimitive.content)
        assertEquals("$batchDir/x", entry["trash"]!!.jsonPrimitive.content)
        assertTrue(shell.executed.isEmpty())
    }

    @Test
    fun `rm 多目标同名拒绝以免隔离区内互相覆盖`() = runTest {
        val decision = guard(listOf("rm", "/data/a/x.txt", "/data/b/x.txt"), confirm = true)
        assertEquals("ROOT_TRASH_NAME_CONFLICT", denyCode(decision))
    }

    @Test
    fun `rm 系统顶层目录拒绝`() = runTest {
        for (path in listOf("/", "/system", "/data")) {
            assertEquals(
                "ROOT_TRASH_CRITICAL_PATH",
                denyCode(guard(listOf("rm", "-rf", path), confirm = true))
            )
        }
    }

    @Test
    fun `rm 伪文件系统拒绝`() = runTest {
        assertEquals(
            "ROOT_TRASH_CRITICAL_PATH",
            denyCode(guard(listOf("rm", "/proc/123/maps"), confirm = true))
        )
    }

    @Test
    fun `rm 隔离区自身或上级目录拒绝`() = runTest {
        for (path in listOf(RootSafetyGuard.TRASH_ROOT, "/data/local/tmp", "${RootSafetyGuard.TRASH_ROOT}/b1")) {
            assertEquals(
                "ROOT_TRASH_SELF_DELETE",
                denyCode(guard(listOf("rm", "-rf", path), confirm = true))
            )
        }
    }

    @Test
    fun `rm 相对路径拒绝`() = runTest {
        assertEquals(
            "ROOT_TRASH_RELATIVE_PATH",
            denyCode(guard(listOf("rm", "relative.txt"), confirm = true))
        )
    }

    @Test
    fun `undo 按 manifest 恢复文件并最后清理 manifest`() = runTest {
        val batch = "20261226-000000-ab12"
        val original = "/data/local/tmp/demo/a.txt"
        val trash = "${RootSafetyGuard.TRASH_ROOT}/$batch/a.txt"
        seedBatch(batch, original to trash)

        val decision = guard(listOf("undo", batch))
        val quarantine = decision as RootSafetyGuard.GuardDecision.Quarantine
        assertEquals(batch, quarantine.batchId)
        assertEquals(listOf("mkdir", "-p", "/data/local/tmp/demo"), quarantine.steps[0])
        assertEquals(listOf("mv", trash, original), quarantine.steps[1])
        assertEquals(
            listOf("rm", "-f", "${RootSafetyGuard.TRASH_ROOT}/$batch/manifest.json"),
            quarantine.steps.last()
        )
        assertTrue(quarantine.hint.contains(original))
    }

    @Test
    fun `root-undo 别名同样可恢复`() = runTest {
        val batch = "20261226-000000-cd34"
        val original = "/data/local/tmp/demo/b.txt"
        seedBatch(batch, original to "${RootSafetyGuard.TRASH_ROOT}/$batch/b.txt")
        val decision = guard(listOf("root-undo", batch))
        assertTrue(decision is RootSafetyGuard.GuardDecision.Quarantine)
    }

    @Test
    fun `undo 不存在的批次拒绝`() = runTest {
        assertEquals(
            "ROOT_TRASH_BATCH_NOT_FOUND",
            denyCode(guard(listOf("undo", "20261226-000000-none")))
        )
    }

    @Test
    fun `undo 跳过隔离区中缺失的条目`() = runTest {
        val batch = "20261226-000000-ef56"
        val present = "/data/local/tmp/demo/present.txt"
        val absent = "/data/local/tmp/demo/absent.txt"
        seedBatch(
            batch,
            present to "${RootSafetyGuard.TRASH_ROOT}/$batch/present.txt",
            absent to "${RootSafetyGuard.TRASH_ROOT}/$batch/absent.txt"
        )
        shell.existingPaths.remove("${RootSafetyGuard.TRASH_ROOT}/$batch/absent.txt")

        val decision = guard(listOf("undo", batch))
        val quarantine = decision as RootSafetyGuard.GuardDecision.Quarantine
        assertTrue(quarantine.steps.contains(listOf("mv", "${RootSafetyGuard.TRASH_ROOT}/$batch/present.txt", present)))
        assertTrue(quarantine.steps.none { it.contains(absent) })
        assertTrue(quarantine.hint.contains(absent))
        assertEquals(
            listOf("rm", "-f", "${RootSafetyGuard.TRASH_ROOT}/$batch/manifest.json"),
            quarantine.steps.last()
        )
    }

    @Test
    fun `undo 缺少批次号拒绝`() = runTest {
        assertEquals("ROOT_TRASH_UNDO_USAGE", denyCode(guard(listOf("undo"))))
    }

    @Test
    fun `kill 关键进程 pid 拒绝`() = runTest {
        shell.commByPid["1"] = "init"
        shell.commByPid["4321"] = "system_server"
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("kill", "-9", "4321"), confirm = true))
        )
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("kill", "1"), confirm = true))
        )
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("kill", "-s", "KILL", "4321"), confirm = true))
        )
    }

    @Test
    fun `kill 普通 pid 放行`() = runTest {
        shell.commByPid["999"] = "com.example.app"
        assertTrue(guard(listOf("kill", "-9", "999"), confirm = true) is RootSafetyGuard.GuardDecision.Allow)
        assertTrue(guard(listOf("kill", "8888"), confirm = true) is RootSafetyGuard.GuardDecision.Allow)
    }

    @Test
    fun `kill 非正 pid 拒绝`() = runTest {
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("kill", "-9", "-1"), confirm = true))
        )
    }

    @Test
    fun `killall 与 pkill 关键进程名拒绝`() = runTest {
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("killall", "zygote64"), confirm = true))
        )
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("pkill", "-9", "zygote"), confirm = true))
        )
        assertTrue(guard(listOf("killall", "myapp"), confirm = true) is RootSafetyGuard.GuardDecision.Allow)
    }

    @Test
    fun `stop 无参数或关键服务拒绝`() = runTest {
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("stop"), confirm = true))
        )
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("stop", "zygote"), confirm = true))
        )
        assertTrue(guard(listOf("stop", "myservice"), confirm = true) is RootSafetyGuard.GuardDecision.Allow)
    }

    @Test
    fun `am force-stop android 包拒绝`() = runTest {
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("am", "force-stop", "android"), confirm = true))
        )
        assertEquals(
            "ROOT_CRITICAL_PROCESS_BLOCKED",
            denyCode(guard(listOf("am", "force-stop", "--user", "0", "android"), confirm = true))
        )
        assertTrue(
            guard(listOf("am", "force-stop", "com.example.app"), confirm = true)
                is RootSafetyGuard.GuardDecision.Allow
        )
    }

    @Test
    fun `setprop 默认 dry-run confirm 后放行`() = runTest {
        val dryRun = guard(listOf("setprop", "persist.sys.foo", "bar"))
        assertTrue(dryRun is RootSafetyGuard.GuardDecision.DryRun)
        assertTrue((dryRun as RootSafetyGuard.GuardDecision.DryRun).preview.contains("persist.sys.foo"))
        assertTrue(guard(listOf("setprop", "persist.sys.foo", "bar"), confirm = true) is RootSafetyGuard.GuardDecision.Allow)
        assertTrue(guard(listOf("prop", "set", "persist.sys.foo", "bar")) is RootSafetyGuard.GuardDecision.DryRun)
    }

    @Test
    fun `pm uninstall 默认 dry-run confirm 后放行`() = runTest {
        val dryRun = guard(listOf("pm", "uninstall", "-k", "com.example.app"))
        assertTrue(dryRun is RootSafetyGuard.GuardDecision.DryRun)
        assertTrue((dryRun as RootSafetyGuard.GuardDecision.DryRun).preview.contains("com.example.app"))
        assertTrue(
            guard(listOf("pm", "uninstall", "com.example.app"), confirm = true)
                is RootSafetyGuard.GuardDecision.Allow
        )
    }

    @Test
    fun `其他命令直接放行`() = runTest {
        assertTrue(guard(listOf("ls", "/data/local/tmp")) is RootSafetyGuard.GuardDecision.Allow)
        assertTrue(guard(listOf("getprop", "ro.build.version.release")) is RootSafetyGuard.GuardDecision.Allow)
        assertTrue(shell.executed.isEmpty())
    }
}