package com.aicode.feature.agent.domain.virtualdisplay

/**
 * 空间路由信号：由调用方（工具层 / 设置页 / 无障碍观察）采集后交给策略。
 *
 * 纯数据，不含 Android 类型，便于单测覆盖所有分支。
 */
data class RouteSignals(
    /** 虚拟屏上是否有前台应用；没有说明任务已结束，应把用户交回。 */
    val hasForegroundApp: Boolean = true,
    /** 当前焦点是否密码框。 */
    val isPasswordField: Boolean = false,
    /** 当前窗口是否 FLAG_SECURE。 */
    val isSecureWindow: Boolean = false,
    /** 页面文本是否命中验证码/支付/授权等关键词。 */
    val hasVerificationKeyword: Boolean = false,
    /** 用户显式要求「显示到主屏」。 */
    val userRequestedPresent: Boolean = false,
    /** 用户显式要求「交回虚拟屏」。 */
    val userRequestedHandBack: Boolean = false,
)

sealed interface RouteDecision {
    data object Stay : RouteDecision
    data class PresentToUser(val reason: String) : RouteDecision
    data object HandBack : RouteDecision
}

/**
 * 「原地延续 / 台前呈现」的判定规则。
 *
 * 顺序即优先级：用户显式操作 > 必须人工确认的界面 > 任务已结束 > 继续留在虚拟屏。
 * 自动判定只做保守的「必须人工确认」三类（安全窗口、密码框、验证关键词），
 * 其余交给用户显式按钮，避免 AI 来回搬屏造成抖动。
 */
object VirtualDisplayRoutePolicy {

    fun decide(signals: RouteSignals): RouteDecision = when {
        signals.userRequestedPresent -> RouteDecision.PresentToUser("user_request")
        signals.userRequestedHandBack -> RouteDecision.HandBack
        signals.isSecureWindow -> RouteDecision.PresentToUser("secure_window")
        signals.isPasswordField -> RouteDecision.PresentToUser("password_field")
        signals.hasVerificationKeyword -> RouteDecision.PresentToUser("verification")
        !signals.hasForegroundApp -> RouteDecision.HandBack
        else -> RouteDecision.Stay
    }
}
