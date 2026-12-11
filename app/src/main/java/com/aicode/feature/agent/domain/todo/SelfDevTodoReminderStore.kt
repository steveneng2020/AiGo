package com.aicode.feature.agent.domain.todo

import com.aicode.feature.agent.data.local.dao.TodoItemDao
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 轮末待办提醒：把「还有未完成项」的事实带到下一轮系统提示里。
 *
 * 上游没有这层，只靠提示词纪律；模型一旦忘了更新，清单会一直挂着。
 * 这里不修改待办、也不阻止请求，只主动提示模型“该更新或清空”，
 * 让它每轮都必须面对清单状态。
 *
 * 用内存缓存而不是在提示词构建时查库：构建是同步的，DAO 是挂起接口。
 */
@Singleton
class SelfDevTodoReminderStore @Inject constructor(
    private val todoItemDao: TodoItemDao
) {
    private val reminders = ConcurrentHashMap<String, String>()

    suspend fun refresh(sessionId: String) {
        val items = runCatching { todoItemDao.getBySessionOnce(sessionId) }.getOrNull().orEmpty()
        val pending = items.filter { it.status == "PENDING" || it.status == "IN_PROGRESS" }
        if (pending.isEmpty()) {
            reminders.remove(sessionId)
            return
        }
        val listed = pending.take(5).joinToString("\n") { "- ${it.subject}" }
        reminders[sessionId] = buildString {
            appendLine("## 待办未闭环提醒")
            appendLine("上一轮结束时待办清单仍有 ${pending.size} 项未完成：")
            appendLine(listed)
            append("请先用 `todo` 更新实际进度；本轮工作全部完成时提交 `todo(items=[])` 清空。")
        }
    }

    fun render(sessionId: String?): String? = sessionId?.let { reminders[it] }
}
