package com.aicode.feature.settings.selfdev.skillmarket

/** 对话内试用技能（自研）：把技能条目转成聊天输入区的快捷提示词。 */
internal object SelfDevSkillTrial {
    fun prompt(entry: SelfDevSkillMarketEntry): String {
        val skills = entry.skills.ifEmpty { listOf(entry.name) }
        return "我想试用技能「${entry.name}」（包含：${skills.joinToString("、")}）。" +
            "请说明它适合什么场景、如何触发，并给一个能马上开始的具体例子。"
    }
}
