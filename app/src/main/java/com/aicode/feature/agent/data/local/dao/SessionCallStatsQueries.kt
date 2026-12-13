package com.aicode.feature.agent.data.local.dao

import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 会话级调用汇总，供上下文用量面板使用。
 *
 * 与 `AgentEvent.ContextUsage` 的分工：后者是「这一次请求的实时占用」，
 * 由 workflow 在发请求前算出；本类是会话累计统计（缓存命中、TTFB、重试、压缩代价），
 * 只能从历史记录里聚合。
 */
data class SessionCallSummary(
    val calls: Int,
    val chatCalls: Int,
    val compactionCalls: Int,
    val inputTokens: Long,
    val outputTokens: Long,
    val cachedInputTokens: Long,
    val cacheCreationTokens: Long,
    val errors: Int,
    /** 被用户中断的调用数。单独可见：中断既不算成功也不算失败，混在别处会被忽略。 */
    val cancelledCalls: Int = 0,
    val avgTtfbMillis: Double?,
    /**
     * 与 [avgHeadersMillis] **同批样本**的首 token 平均耗时。
     *
     * 不能复用 [avgTtfbMillis]：后者含全部历史调用（多数没有 headers 埋点），
     * 两者相减会得出负数或倒挂的拆分值。
     */
    val avgTtfbWithHeadersMillis: Double? = null,
    /** 响应头到达平均耗时；与 [avgTtfbWithHeadersMillis] 相减才是模型侧耗时。 */
    val avgHeadersMillis: Double? = null,
    val avgDurationMillis: Double?,
    /**
     * 所有调用耗时之和。
     *
     * 不能用 `avgDurationMillis × calls`：durationMillis 可空，AVG 跳过 NULL 行
     * 而 COUNT(*) 不跳，相乘会把总耗时算大。
     */
    val totalDurationMillis: Long = 0,
    val reasoningTokens: Long = 0,
    val retryCount: Long,
    /** 单次请求的最大输入 token，作为当前上下文占用的实测上界。 */
    val maxContextTokens: Long = 0,
    val lastCompactionInputTokens: Long = 0,
    val lastCompactionCachedTokens: Long = 0,
    val compactionOutputTokens: Long = 0,
    /**
     * 纯生成耗时合计：逐行取 `durationMillis − ttfbMillis` 后求和。
     *
     * 不能「AVG(duration) − AVG(ttfb)」：两个均值各自跳过 NULL 行，样本集不同，
     * 相减结果偏大，速度被系统性低估。
     */
    val decodeMillis: Long = 0,
    /** 与 [decodeMillis] 同批样本的输出 token 合计。 */
    val decodeTokens: Long = 0,
    /**
     * 所有压缩调用的输入 token 合计。
     *
     * 「压缩代价」必须把输入与输出相加：压缩是读入整段上下文再写摘要，
     * 只报输出会低估一个数量级。
     */
    val compactionInputTokens: Long = 0
)

/** 子代理（含多级派生）用量汇总。 */
data class SubagentCallSummary(
    val subagentCount: Int,
    val promptTokens: Long,
    val cachedTokens: Long,
    val outputTokens: Long
)

/** 只读的会话统计；Room 通过 LlmCallRecordDao 实现这些查询。 */
interface SessionCallStatsQueries {
    /**
     * 汇总本会话的全部调用。
     *
     * `maxContextTokens` 取 `MAX(inputTokens)` 而不是最后一次：上下文只增不减
     * （压缩除外），最大值即当前占用的上界；取最后一次会被压缩调用（输入仅摘要）拉低。
     *
     * 压缩调用按 `kind='compaction'` 单独计数，不混进 [SessionCallSummary.chatCalls]。
     */
    @Query(
        """
        SELECT COUNT(*) AS calls,
               SUM(CASE WHEN kind = 'chat' THEN 1 ELSE 0 END) AS chatCalls,
               SUM(CASE WHEN kind = 'compaction' THEN 1 ELSE 0 END) AS compactionCalls,
               COALESCE(SUM(inputTokens), 0) AS inputTokens,
               COALESCE(SUM(outputTokens), 0) AS outputTokens,
               COALESCE(SUM(cachedInputTokens), 0) AS cachedInputTokens,
               COALESCE(SUM(cacheCreationTokens), 0) AS cacheCreationTokens,
               SUM(CASE WHEN status = 'error' THEN 1 ELSE 0 END) AS errors,
               SUM(CASE WHEN status = 'cancelled' THEN 1 ELSE 0 END) AS cancelledCalls,
               AVG(ttfbMillis) AS avgTtfbMillis,
               -- 首 token 拆解必须落在同一批样本上：两个独立 AVG 各自跳过 NULL 行时，
               -- 缺 headers 埋点的历史调用会把 avgTtfb 拉到与 avgHeaders 不可比的量级，
               -- 相减出现「网络排队 > 首 token 平均」的倒挂。
               -- 条件必须双重且对称：只判 headersMillis 非空时，若某行 headers 有值
               -- 而 ttfb 为 NULL，第一个 AVG 跳过它、第二个不跳，样本集仍不一致。
               AVG(CASE WHEN headersMillis IS NOT NULL AND ttfbMillis IS NOT NULL
                        THEN ttfbMillis END) AS avgTtfbWithHeadersMillis,
               AVG(CASE WHEN headersMillis IS NOT NULL AND ttfbMillis IS NOT NULL
                        THEN headersMillis END) AS avgHeadersMillis,
               AVG(durationMillis) AS avgDurationMillis,
               COALESCE(SUM(durationMillis), 0) AS totalDurationMillis,
               COALESCE(SUM(retryCount), 0) AS retryCount,
               COALESCE(SUM(reasoningTokens), 0) AS reasoningTokens,
               COALESCE(MAX(CASE WHEN kind = 'chat' THEN inputTokens ELSE 0 END), 0) AS maxContextTokens,
               -- 最近一次压缩的输入规模与缓存命中必须取同一行：
               -- 曾写成两个独立 MAX(...)，而 MAX 取的是「最大值」不是「最近一次」，
               -- 两个 MAX 还可能落在不同行，相除得到的命中率不对应任何一次真实压缩。
               COALESCE((SELECT inputTokens FROM llm_call_records
                         WHERE sessionId = :sessionId AND kind = 'compaction'
                         ORDER BY id DESC LIMIT 1), 0) AS lastCompactionInputTokens,
               COALESCE((SELECT cachedInputTokens FROM llm_call_records
                         WHERE sessionId = :sessionId AND kind = 'compaction'
                         ORDER BY id DESC LIMIT 1), 0) AS lastCompactionCachedTokens,
               COALESCE(SUM(CASE WHEN kind = 'compaction' THEN outputTokens ELSE 0 END), 0) AS compactionOutputTokens,
               COALESCE(SUM(CASE WHEN kind = 'compaction' THEN inputTokens ELSE 0 END), 0) AS compactionInputTokens,
               -- 生成耗时与生成 token 条件完全一致（duration 与 ttfb 都非空），
               -- 保证 TPS 的分子分母来自同一批调用。
               COALESCE(SUM(CASE WHEN durationMillis IS NOT NULL AND ttfbMillis IS NOT NULL
                                 THEN (durationMillis - ttfbMillis) ELSE 0 END), 0) AS decodeMillis,
               COALESCE(SUM(CASE WHEN durationMillis IS NOT NULL AND ttfbMillis IS NOT NULL
                                 THEN outputTokens ELSE 0 END), 0) AS decodeTokens
        FROM llm_call_records
        WHERE sessionId = :sessionId
        """
    )
    fun getSessionSummary(sessionId: String): Flow<SessionCallSummary>

    /**
     * 本会话的工具调用耗时（ms）：相邻两次模型调用之间、**确有工具消息**的空档之和。
     *
     * 口径从三项约束叠出来：
     *  1. 只算 chat 类调用（压缩穿插在轮次之间，计入会把压缩耗时算成工具耗时）；
     *  2. 空档内必须存在 TOOL 消息（`EXISTS` 子查询）——否则那是用户离开后的闲置，
     *     实测不加以限制会将几百分钟的隔夜闲置算进工具耗时，总值虚高到十几小时；
     *  3. 单次空档封顶 5 分钟。等待用户授权、后台任务这类确实能拖很久，
     *     但它们不是「工具在执行」，封顶后才能得到与用户直觉相符的量级
     *     （实测主会话：1231 次有工具介入的间隙，均值 8.8 秒）。
     *
     * 负数与异常值按 0 计：设备时间被改过、或上一轮被中断留下半个记录时差值会为负。
     */
    @Query(
        """
        SELECT COALESCE(SUM(
                   CASE WHEN a.gap > 0 THEN MIN(a.gap, 300000) ELSE 0 END
               ), 0)
        FROM (
            SELECT x.curStart, x.nextStart, (x.nextStart - x.curEnd) AS gap
            FROM (
                SELECT createdAt AS curStart,
                       (createdAt + COALESCE(durationMillis, 0)) AS curEnd,
                       LEAD(createdAt) OVER (ORDER BY createdAt, id) AS nextStart
                FROM llm_call_records
                WHERE sessionId = :sessionId AND kind = 'chat'
            ) AS x
            WHERE x.nextStart IS NOT NULL
        ) AS a
        WHERE EXISTS (
            SELECT 1 FROM agent_messages m
            WHERE m.sessionId = :sessionId
              AND m.role = 'TOOL'
              AND m.timestamp > a.curStart
              AND m.timestamp < a.nextStart
        )
        """
    )
    fun getSessionToolMillis(sessionId: String): Flow<Long>

    /**
     * 汇总本会话派生的**所有层级**子代理用量。
     *
     * 用递归 CTE 而不是单层 `parentId = ?`：子代理还能再派生孙代理，
     * 单层查询会漏掉它们，总用量偏小（面板上表现为「总数少一截」）。
     * 子代理会话与父会话是两条独立记录、token 分别计费，只有跨会话求和才是真实总额。
     */
    @Query(
        """
        WITH RECURSIVE descendants(id) AS (
            SELECT id FROM chat_sessions WHERE parentId = :parentSessionId
            UNION
            SELECT c.id FROM chat_sessions c
            JOIN descendants d ON c.parentId = d.id
        )
        SELECT COUNT(DISTINCT s.id) AS subagentCount,
               COALESCE(SUM(r.inputTokens), 0) AS promptTokens,
               COALESCE(SUM(r.cachedInputTokens), 0) AS cachedTokens,
               COALESCE(SUM(r.outputTokens), 0) AS outputTokens
        FROM chat_sessions s
        JOIN descendants d ON d.id = s.id
        LEFT JOIN llm_call_records r ON r.sessionId = s.id
        """
    )
    fun getSubagentSummary(parentSessionId: String): Flow<SubagentCallSummary>

    /**
     * 非增量未命中 token：**紧邻的上一次调用命中过缓存、本次却完全未命中**的输入量。
     *
     * 含义：前缀缓存本应继续命中却突然失效，通常是 TTL 过期、前缀被改动
     * （编辑了早期消息）、或换模型导致缓存键失效。这部分按全价计费，
     * 是最容易被忽视的浪费。
     *
     * 口径要点（每一处都是修正历史错误得来的）：
     * 1. 只看**紧邻的上一条**，不看历史上任意一条。否则一个会话最早期几百条
     *    「渠道不支持缓存」的调用，会在之后某次命中出现后全部被追溯认定为浪费。
     * 2. 内层子查询也限定 `kind='chat'`：否则「某次压缩命中过缓存」会成为
     *    其后所有未命中调用的证据。
     * 3. 不加 `inputTokens > 5000` 阈值：小额浪费也是浪费。
     */
    @Query(
        """
        SELECT COALESCE(SUM(r.inputTokens), 0)
        FROM llm_call_records r
        JOIN llm_call_records p
          ON p.sessionId = r.sessionId
         AND p.kind = 'chat'
         AND p.id = (
             SELECT MAX(x.id) FROM llm_call_records x
             WHERE x.sessionId = r.sessionId
               AND x.kind = 'chat'
               AND x.id < r.id
         )
        WHERE r.sessionId = :sessionId
          AND r.kind = 'chat'
          AND r.cachedInputTokens = 0
          AND p.cachedInputTokens > 0
        """
    )
    fun getNonIncrementalMissTokens(sessionId: String): Flow<Long>

    /** 会话内的 TTFT 样本数：用于区分「每次都慢」与「偶发一次慢」。 */
    @Query(
        """
        SELECT COUNT(*) FROM llm_call_records
        WHERE sessionId = :sessionId AND ttfbMillis IS NOT NULL AND kind = 'chat'
        """
    )
    fun getSessionTtfbSamples(sessionId: String): Flow<Int>
}
