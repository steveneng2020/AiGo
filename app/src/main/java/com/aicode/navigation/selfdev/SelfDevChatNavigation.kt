package com.aicode.navigation.selfdev

import androidx.navigation.NavHostController

/**
 * 返回聊天根页：栈里已有 chat 时只回退到它，不再追加第二个 chat 条目；
 * 仅在 chat 不存在时新建，并使用 launchSingleTop 防止重复入栈。
 */
internal fun NavHostController.navigateToChatRoot() {
    if (!popBackStack("chat", inclusive = false)) {
        navigate("chat") { launchSingleTop = true }
    }
}

/** 聊天/编辑器局部状态 key 带上返回栈条目标识，重复条目同时组合时也不会共用同一 key。 */
internal fun selfDevHomeStateKey(entryId: String, surface: String): String = "home-$surface:$entryId"
