package com.aicode.core.util.selfdev

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * 取消路径上的收尾执行：未取消时在 NonCancellable 下挂起执行，已取消时就地阻塞执行。
 * 已取消的协程在 finally/catch 里再做 withContext 挂起，恢复点可能被取消异常覆盖并触发
 * ART 解释器异常状态问题；收尾逻辑统一走这里。
 */
suspend fun runSelfDevCancellationSafeTail(block: suspend () -> Unit) {
    if (currentCoroutineContext().isActive) {
        withContext(NonCancellable) { block() }
    } else {
        runBlocking(NonCancellable) { block() }
    }
}
