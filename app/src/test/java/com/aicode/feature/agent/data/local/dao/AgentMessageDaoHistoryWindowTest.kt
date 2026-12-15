package com.aicode.feature.agent.data.local.dao

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aicode.core.testenv.RobolectricEnvGuard
import com.aicode.feature.agent.data.local.database.AgentDatabase
import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 翻历史时冻结消息窗口依赖的上界分页查询：流式追加新消息不得改变已冻结窗口的内容。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class AgentMessageDaoHistoryWindowTest {

    private lateinit var db: AgentDatabase
    private lateinit var dao: AgentMessageDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AgentDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = db.agentMessageDao()
    }

    @After
    fun tearDown() = db.close()

    private fun message(id: String, timestamp: Long) = AgentMessageEntity(
        id = id,
        sessionId = SESSION,
        role = "USER",
        content = id,
        timestamp = timestamp
    )

    @Test
    fun pagedUntilKeepsWindowStableWhileNewMessagesArrive() = runTest {
        dao.insertAll((1..10).map { message("m$it", it.toLong()) })
        val bound = 8L

        val frozen = dao.getMessagesBySessionPagedUntil(SESSION, 4, bound).first().map { it.id }
        assertEquals(listOf("m5", "m6", "m7", "m8"), frozen)

        // 新消息继续落库：未冻结的「最新 N 条」窗口整体前滑，冻结窗口保持不变。
        dao.insertAll((11..14).map { message("m$it", it.toLong()) })
        assertEquals(
            frozen,
            dao.getMessagesBySessionPagedUntil(SESSION, 4, bound).first().map { it.id }
        )
        assertEquals(
            listOf("m11", "m12", "m13", "m14"),
            dao.getMessagesBySessionPaged(SESSION, 4).first().map { it.id }
        )

        // 抬高上限只向更早方向扩，不把冻结后的新消息拉进来。
        assertEquals(
            listOf("m1", "m2", "m3", "m4", "m5", "m6", "m7", "m8"),
            dao.getMessagesBySessionPagedUntil(SESSION, 8, bound).first().map { it.id }
        )
    }

    private companion object {
        const val SESSION = "session-history-window"

        @JvmStatic
        @BeforeClass
        fun guardEnvironment() = RobolectricEnvGuard.skipOnAndroidContainer()
    }
}
