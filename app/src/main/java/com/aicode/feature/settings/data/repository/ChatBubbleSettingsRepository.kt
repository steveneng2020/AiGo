package com.aicode.feature.settings.data.repository

import android.content.Context
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.R
import com.aicode.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.chatBubbleDataStore by preferencesDataStore(
    name = "chat_bubble_prefs",
    corruptionHandler = preferencesCorruptionHandler
)

/**
 * 聊天气泡样式：内置若干套配色/形状，在「通用设置 → 聊天气泡」切换。
 *
 * 只影响**用户消息**的外观。助手正文是文档流（直接铺在页面底色上），
 * 套气泡会把长段回复切成一堆卡片，反而更难读。
 *
 * 名称走资源而不是写死在枚举里：枚举是数据层，硬编码中文会让英文界面
 * 的选择器里出现中文选项。
 */
enum class ChatBubbleStyle(
    val id: String,
    @param:StringRes val nameRes: Int
) {
    /** 白底描边气泡。 */
    CLASSIC("classic", R.string.chat_bubble_classic),

    /** 白底 + 投影，字形更圆润。 */
    SHADOW("shadow", R.string.chat_bubble_shadow),

    /** 纯白无描边，极简。 */
    MINIMAL("minimal", R.string.chat_bubble_minimal),

    /** 黑底白字。 */
    DARK("dark", R.string.chat_bubble_dark),

    /** 墨线方格 + 右侧箭头，漫画风。 */
    SQUARE("square", R.string.chat_bubble_square),

    /** 微信绿气泡。 */
    GREEN("green", R.string.chat_bubble_green),

    /** 心动时刻：柔和描边 + 心形配色。 */
    VALENTINE("valentine", R.string.chat_bubble_valentine),

    /** 原版 AiCode 气泡：主题容器色底、无描边、小圆角。 */
    ORIGINAL("original", R.string.chat_bubble_original);

    companion object {
        fun fromId(id: String?): ChatBubbleStyle =
            entries.firstOrNull { it.id == id } ?: CLASSIC
    }
}

/**
 * 聊天气泡样式的持久化：只存一个样式 id，渲染细节由 [ChatBubbleStyle] 决定。
 *
 * 不存颜色值：颜色随主题/深色模式/莫奈取色变化，存下来就会和当前主题打架。
 */
@Singleton
class ChatBubbleSettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val STYLE_KEY = stringPreferencesKey("chat_bubble_style")
    }

    val styleFlow: Flow<ChatBubbleStyle> = context.chatBubbleDataStore.data.map { prefs ->
        ChatBubbleStyle.fromId(prefs[STYLE_KEY])
    }

    suspend fun setStyle(style: ChatBubbleStyle) {
        context.chatBubbleDataStore.edit { it[STYLE_KEY] = style.id }
    }
}
