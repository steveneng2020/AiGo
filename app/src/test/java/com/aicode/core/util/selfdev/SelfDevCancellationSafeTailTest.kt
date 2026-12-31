package com.aicode.core.util.selfdev

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevCancellationSafeTailTest {
    @Test
    fun runsWhenCoroutineIsActive() = runBlocking {
        var ran = false
        runSelfDevCancellationSafeTail { ran = true }
        assertTrue(ran)
    }

    @Test
    fun runsWhenCoroutineAlreadyCancelled() = runBlocking {
        var ran = false
        val job = launch {
            try {
                awaitCancellation()
            } finally {
                runSelfDevCancellationSafeTail { ran = true }
            }
        }
        yield()
        job.cancelAndJoin()
        assertTrue(ran)
    }
}
