package com.aicode.feature.agent.domain.virtualdisplay

import org.junit.Assert.assertEquals
import org.junit.Test

/** 空间路由策略的分支覆盖：优先级顺序与兜底行为。 */
class VirtualDisplayRoutePolicyTest {

    @Test
    fun `用户显式要求优先于安全窗口`() {
        val decision = VirtualDisplayRoutePolicy.decide(
            RouteSignals(isSecureWindow = true, userRequestedPresent = true)
        )
        assertEquals(RouteDecision.PresentToUser("user_request"), decision)
    }

    @Test
    fun `安全窗口推到主屏`() {
        val decision = VirtualDisplayRoutePolicy.decide(RouteSignals(isSecureWindow = true))
        assertEquals(RouteDecision.PresentToUser("secure_window"), decision)
    }

    @Test
    fun `密码框推到主屏`() {
        val decision = VirtualDisplayRoutePolicy.decide(RouteSignals(isPasswordField = true))
        assertEquals(RouteDecision.PresentToUser("password_field"), decision)
    }

    @Test
    fun `验证关键词推到主屏`() {
        val decision = VirtualDisplayRoutePolicy.decide(
            RouteSignals(hasVerificationKeyword = true)
        )
        assertEquals(RouteDecision.PresentToUser("verification"), decision)
    }

    @Test
    fun `前台应用消失时交回`() {
        val decision = VirtualDisplayRoutePolicy.decide(RouteSignals(hasForegroundApp = false))
        assertEquals(RouteDecision.HandBack, decision)
    }

    @Test
    fun `无信号时留在虚拟屏`() {
        val decision = VirtualDisplayRoutePolicy.decide(RouteSignals())
        assertEquals(RouteDecision.Stay, decision)
    }

    @Test
    fun `用户要求交回时即使有安全窗口也交回`() {
        val decision = VirtualDisplayRoutePolicy.decide(
            RouteSignals(isSecureWindow = true, userRequestedHandBack = true)
        )
        assertEquals(RouteDecision.HandBack, decision)
    }
}
