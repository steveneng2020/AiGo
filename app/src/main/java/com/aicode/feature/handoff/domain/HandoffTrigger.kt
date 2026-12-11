package com.aicode.feature.handoff.domain

import javax.inject.Inject
import javax.inject.Singleton

/**
 * 判断「该不该提示交接」。
 *
 * 单独抽出来是为了可测试：这段逻辑有四个互相牵制的条件，
 * 混在 ViewModel 里只能靠手点验证，容易漏掉某个分支。
 *
 * ## 四个条件
 *
 * 1. 用户开启了自动交接
 * 2. 会话累计输入 tokens ≥ 阈值
 * 3. 没点过「不再提醒」，或点过但之后又涨了足够多
 * 4. 当前没有正在执行的轮次（必须等一轮结束，否则会打断工作）
 *
 * 条件 4 由调用方保证（只在轮末调用），本类不重复判断。
 */
@Singleton
class HandoffTrigger @Inject constructor() {

    /** 「不再提醒」之后又增长多少才重新提醒：阈值的 20%。 */
    private companion object {
        const val RESNOOZE_RATIO = 0.2
    }

    /**
     * @param enabled 用户是否开启
     * @param totalInputTokens 当前会话累计输入 tokens
     * @param threshold 用户设置的阈值
     * @param snoozeUntil 用户点「不再提醒」时的 token 水位；0 表示没点过
     * @param alreadyHandedOff 本会话是否已经交接过一次，避免重复生成文档
     */
    fun shouldPrompt(
        enabled: Boolean,
        totalInputTokens: Long,
        threshold: Long,
        snoozeUntil: Long,
        alreadyHandedOff: Boolean,
    ): Boolean {
        if (!enabled) return false
        if (alreadyHandedOff) return false
        if (totalInputTokens < threshold) return false
        if (snoozeUntil <= 0) return true
        // 已经超过水位，但涨得还不够多——说明用户刚点过「不再提醒」，
        // 这时再弹就是骚扰。等再增长阈值的 20% 才重新问。
        // 重新提醒的门槛：从「用户点不再提醒时的水位」再涨 20% 阈值，而不是从阈值本身涨 20%。
        // 旧规则在阈值 2000M、水位 1.66B 时要到 2.4B 才提醒，用户会以为阈值失效。
        val rearm = maxOf(threshold, snoozeUntil + (threshold * RESNOOZE_RATIO).toLong())
        return totalInputTokens >= rearm && totalInputTokens > snoozeUntil
    }
}
