package com.aicode.feature.agent.domain.a11y

import android.graphics.Rect

/**
 * 语义定位器：优先按 resourceId，其次文本/描述，最后退回坐标。
 *
 * 坐标兜底是必要的：虚拟屏上的节点树可能读不到（ROM 对覆盖型副屏的限制），
 * 但点击仍然可用。降级顺序写在 [A11yNodeLocator] 的解析实现里，不散落在调用方。
 */
data class A11yNodeLocator(
    val resourceId: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    /** 坐标兜底（屏幕像素）。 */
    val bounds: Rect? = null,
) {
    fun describe(): String = buildList {
        resourceId?.takeIf { it.isNotBlank() }?.let { add("id=$it") }
        text?.takeIf { it.isNotBlank() }?.let { add("text=$it") }
        contentDescription?.takeIf { it.isNotBlank() }?.let { add("desc=$it") }
        bounds?.let { add("bounds=$it") }
    }.joinToString(",").ifEmpty { "empty" }

    companion object {
        fun ofText(text: String): A11yNodeLocator = A11yNodeLocator(text = text)

        fun ofBounds(x: Float, y: Float): A11yNodeLocator =
            A11yNodeLocator(bounds = Rect(x.toInt(), y.toInt(), x.toInt(), y.toInt()))
    }
}

/** 语义动作：记录「做了什么」而不是「点了哪里」。 */
data class A11ySemanticAction(
    val kind: Kind,
    val locator: A11yNodeLocator? = null,
    /** SET_TEXT 的新文本。 */
    val text: String? = null,
    /** SET_TEXT 之前的文本，用于撤销。 */
    val previousText: String? = null,
    /** 动作所在 display（虚拟屏时为其 displayId）。 */
    val displayId: Int = 0,
    val timestamp: Long = System.currentTimeMillis(),
) {
    enum class Kind { CLICK, SET_TEXT, BACK, HOME, RECENTS }

    val reversible: Boolean
        get() = kind == Kind.SET_TEXT && previousText != null

    fun describe(): String = buildString {
        append(kind.name)
        locator?.let { append(" (").append(it.describe()).append(')') }
        text?.let { append(" text=").append(it.take(40)) }
    }
}
