package com.aicode.feature.agent.domain.session

import com.aicode.feature.agent.domain.model.AgentMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class SessionHistoryCacheTest {
    @Test
    fun `queued read observes current start while other sessions can build independently`() = runTest {
        val cache = SessionHistoryCache()
        var start = 0L
        val release = CompletableDeferred<Unit>()
        val old = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrBuild("s", 0L, "pending", { start }) { policy ->
                release.await()
                history(policy.contextStartAt)
            }
        }
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrBuild("s", 0L, "pending", { start }) { history(it.contextStartAt) }
        }
        assertFalse(queued.isCompleted)
        start = 10
        assertEquals(history(20), cache.getOrBuild("other", 0L, "pending", { 20L }) { history(it.contextStartAt) })
        release.complete(Unit)
        assertEquals(history(0), old.await())
        assertEquals(history(10), queued.await())
        assertSame(queued.await(), cache.getOrBuild("s", 0L, "pending", { start }) { error("cache miss") })
    }

    @Test
    fun `in-flight build cannot repopulate an invalidated slot`() = runTest {
        val cache = SessionHistoryCache()
        for (invalidate in listOf<() -> Unit>({ cache.invalidate("s") }, cache::invalidateAll)) {
            cache.invalidateAll()
            val release = CompletableDeferred<Unit>()
            val old = async(start = CoroutineStart.UNDISPATCHED) {
                cache.getOrBuild("s", 0L, "pending", { 0L }) { release.await(); history(1) }
            }
            invalidate()
            val fresh = cache.getOrBuild("s", 0L, "pending", { 0L }) { history(2) }
            release.complete(Unit)
            assertEquals(history(1), old.await())
            assertSame(fresh, cache.getOrBuild("s", 0L, "pending", { 0L }) { error("cache miss") })
        }
    }

    private fun history(value: Long) = listOf(AgentMessage.UserMessage(id = "row", content = value.toString()))
}
