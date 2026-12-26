package com.aicode.core.permission

import android.content.Context

/**
 * 能力级授权类目：把高危能力按「类」收口，各执行入口统一经 [CapabilityGate.require] 校验。
 * [key] 是持久化键与拒绝文案里的稳定标识，不随文案本地化变化。
 */
enum class Capability(val key: String, val label: String, val description: String) {
    GUI_CONTROL("cap.gui", "GUI 控制", "无障碍点击/滑动/输入"),
    ROOT("cap.root", "Root 系统操作", "su 执行系统级命令"),
    VIRTUAL_DISPLAY("cap.virtual_display", "后台虚拟屏", "后台受信任虚拟屏静默执行"),
    PERSONAL_DATA("cap.personal", "个人数据检索", "通知/短信/通话/剪贴板等")
}

/**
 * 能力授权总线：SharedPreferences 键值存储（非数据库），设置页与各执行入口共享同一份开关。
 * 默认全关——高危能力必须用户在设置里显式开启后才可用。
 */
object CapabilityGate {

    private const val PREFS_NAME = "capability_gate"

    fun isEnabled(context: Context, cap: Capability): Boolean =
        prefs(context).getBoolean(cap.key, false)

    fun setEnabled(context: Context, cap: Capability, on: Boolean) {
        prefs(context).edit().putBoolean(cap.key, on).apply()
    }

    /** 已授权返回 null；未授权返回含能力 key 与开启指引的中文拒绝文案，可直接展示给用户或回传给模型。 */
    fun require(context: Context, cap: Capability): String? {
        if (isEnabled(context, cap)) return null
        return "能力 ${cap.key}（${cap.label}）未授权。请前往「设置 → 权限与后台 → 权限与能力 → 能力授权」开启「${cap.label}」开关后重试。"
    }

    fun all(): List<Capability> = Capability.entries.toList()

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}