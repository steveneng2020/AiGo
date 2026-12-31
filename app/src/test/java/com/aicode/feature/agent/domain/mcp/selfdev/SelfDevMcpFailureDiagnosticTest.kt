package com.aicode.feature.agent.domain.mcp.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevMcpFailureDiagnosticTest {

    @Test
    fun commandOrPackageMissing_isClassified() {
        assertEquals(
            McpFailureKind.COMMAND_NOT_FOUND,
            SelfDevMcpFailureDiagnostic.classify("uvx not found")
        )
        assertEquals(
            McpFailureKind.COMMAND_NOT_FOUND,
            SelfDevMcpFailureDiagnostic.classify("sh: npx: command not found")
        )
        assertEquals(
            McpFailureKind.COMMAND_NOT_FOUND,
            SelfDevMcpFailureDiagnostic.classify("npm ERR! code E404\nnpm ERR! 404 Not Found")
        )
        assertEquals(
            McpFailureKind.COMMAND_NOT_FOUND,
            SelfDevMcpFailureDiagnostic.classify("启动子进程失败: uvx: not found")
        )
    }

    @Test
    fun authRequired_isClassified() {
        assertEquals(
            McpFailureKind.AUTH_REQUIRED,
            SelfDevMcpFailureDiagnostic.classify("HTTP 401 Unauthorized")
        )
        assertEquals(
            McpFailureKind.AUTH_REQUIRED,
            SelfDevMcpFailureDiagnostic.classify("OAuth token missing")
        )
        assertEquals(
            McpFailureKind.AUTH_REQUIRED,
            SelfDevMcpFailureDiagnostic.classify("auth failed")
        )
    }

    @Test
    fun connectionFailure_isClassified() {
        assertEquals(
            McpFailureKind.CONNECTION_FAILED,
            SelfDevMcpFailureDiagnostic.classify("connect timeout")
        )
        assertEquals(
            McpFailureKind.CONNECTION_FAILED,
            SelfDevMcpFailureDiagnostic.classify("Connection refused")
        )
        assertEquals(
            McpFailureKind.CONNECTION_FAILED,
            SelfDevMcpFailureDiagnostic.classify("SSE disconnected")
        )
        assertEquals(
            McpFailureKind.CONNECTION_FAILED,
            SelfDevMcpFailureDiagnostic.classify("Network is unreachable")
        )
        assertEquals(
            McpFailureKind.CONNECTION_FAILED,
            SelfDevMcpFailureDiagnostic.classify("请求 initialize 超时（120000ms）")
        )
    }

    @Test
    fun processExit_isClassified() {
        assertEquals(
            McpFailureKind.PROCESS_EXITED,
            SelfDevMcpFailureDiagnostic.classify("Process exited with exit code 1")
        )
        assertEquals(
            McpFailureKind.PROCESS_EXITED,
            SelfDevMcpFailureDiagnostic.classify("stdout closed")
        )
        assertEquals(
            McpFailureKind.PROCESS_EXITED,
            SelfDevMcpFailureDiagnostic.classify("server stdout 已关闭")
        )
    }

    @Test
    fun unknownOrBlank_isUnknown() {
        assertEquals(McpFailureKind.UNKNOWN, SelfDevMcpFailureDiagnostic.classify(null))
        assertEquals(McpFailureKind.UNKNOWN, SelfDevMcpFailureDiagnostic.classify(""))
        assertEquals(McpFailureKind.UNKNOWN, SelfDevMcpFailureDiagnostic.classify("   "))
        assertEquals(McpFailureKind.UNKNOWN, SelfDevMcpFailureDiagnostic.classify("something odd happened"))
        assertEquals(McpFailureKind.UNKNOWN, SelfDevMcpFailureDiagnostic.classify("Method not found"))
    }

    @Test
    fun authTakesPrecedenceOverConnection_whenMessageContainsBoth() {
        assertEquals(
            McpFailureKind.AUTH_REQUIRED,
            SelfDevMcpFailureDiagnostic.classify("Failed to connect: 401 Unauthorized")
        )
    }

    @Test
    fun diagnose_neverEchoesCredentialsOrRawExceptionText() {
        val fakeToken = "sk-test-not-a-real-token"
        val samples = listOf(
            "command not found: Authorization: Bearer $fakeToken token=abc987",
            "401 Unauthorized Authorization: Bearer $fakeToken",
            "connection timeout token=abc987 https://user:userpass456@example.com/mcp?api_key=leak-me",
            "exit code 2 Authorization: Bearer $fakeToken",
            "unknown failure token=abc987 https://user:userpass456@example.com/mcp?api_key=leak-me"
        )

        samples.forEach { raw ->
            val result = SelfDevMcpFailureDiagnostic.diagnose(raw)
            assertFalse(result.summary.contains(fakeToken))
            assertFalse(result.summary.contains("abc987"))
            assertFalse(result.summary.contains("leak-me"))
            assertFalse(result.summary.contains("Authorization"))
            assertFalse(result.summary.contains("Bearer"))
            assertTrue(result.summary.length <= 64)
            assertFalse(result.summary.contains('\n'))
        }
    }

    @Test
    fun summary_matchesKind() {
        assertEquals(
            SelfDevMcpFailureDiagnostic.diagnose("uvx not found").summary,
            SelfDevMcpFailureDiagnostic.summary("npm 404")
        )
        assertEquals(
            SelfDevMcpFailureDiagnostic.diagnose("401 unauthorized").summary,
            SelfDevMcpFailureDiagnostic.summary("OAuth required")
        )
        assertEquals(
            SelfDevMcpFailureDiagnostic.diagnose("request timed out").summary,
            SelfDevMcpFailureDiagnostic.summary("SSE disconnected")
        )
        assertEquals(
            SelfDevMcpFailureDiagnostic.diagnose("exit code 1").summary,
            SelfDevMcpFailureDiagnostic.summary("stdout closed")
        )
        assertEquals(
            SelfDevMcpFailureDiagnostic.diagnose("random error").summary,
            SelfDevMcpFailureDiagnostic.summary(null)
        )
    }
}
