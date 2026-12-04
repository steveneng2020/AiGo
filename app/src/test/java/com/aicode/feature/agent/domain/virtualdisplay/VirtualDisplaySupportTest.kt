package com.aicode.feature.agent.domain.virtualdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [VirtualDisplaySupport] 的标志位测试。
 *
 * 这是虚拟屏能否「不打扰用户」的判定核心，两套位容易混淆，必须用测试钉住：
 * - `VirtualDisplayConfig` 的 flags（建屏请求）里 TRUSTED = `1 shl 10`
 * - `Display.getFlags()`（系统实况）里 TRUSTED = `1 shl 7`
 *
 * 混用会导致校验永远失败（或永远通过），且现象很难查——屏幕建出来了，
 * 但用户正在用的应用会莫名跳到后台。
 */
class VirtualDisplaySupportTest {

    @Test
    fun `完整的受信任标志能通过校验`() {
        val displayFlags = VirtualDisplaySupport.DISPLAY_FLAG_TRUSTED or
            VirtualDisplaySupport.DISPLAY_FLAG_OWN_FOCUS or
            VirtualDisplaySupport.DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED
        assertTrue(VirtualDisplaySupport.hasRequiredDisplayFlags(displayFlags))
    }

    @Test
    fun `缺 TRUSTED 的标志被拒`() {
        val flags = VirtualDisplaySupport.DISPLAY_FLAG_OWN_FOCUS or
            VirtualDisplaySupport.DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED
        assertFalse(VirtualDisplaySupport.hasRequiredDisplayFlags(flags))
        assertTrue(
            VirtualDisplaySupport.missingDisplayFlagsDescription(flags).contains("TRUSTED")
        )
    }

    @Test
    fun `缺 OWN_FOCUS 的标志被拒`() {
        val flags = VirtualDisplaySupport.DISPLAY_FLAG_TRUSTED or
            VirtualDisplaySupport.DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED
        assertFalse(VirtualDisplaySupport.hasRequiredDisplayFlags(flags))
    }

    @Test
    fun `缺 STEAL_TOP_FOCUS_DISABLED 的标志被拒`() {
        // 缺这一位意味着虚拟屏会抢主屏焦点——用户正在用的应用会跳走，
        // 这是最不能容忍的失败模式，必须挡住。
        val flags = VirtualDisplaySupport.DISPLAY_FLAG_TRUSTED or
            VirtualDisplaySupport.DISPLAY_FLAG_OWN_FOCUS
        assertFalse(VirtualDisplaySupport.hasRequiredDisplayFlags(flags))
        assertTrue(
            VirtualDisplaySupport.missingDisplayFlagsDescription(flags)
                .contains("STEAL_TOP_FOCUS_DISABLED")
        )
    }

    @Test
    fun `全零标志被拒且列出全部缺失项`() {
        assertFalse(VirtualDisplaySupport.hasRequiredDisplayFlags(0))
        val desc = VirtualDisplaySupport.missingDisplayFlagsDescription(0)
        assertTrue(desc.contains("TRUSTED"))
        assertTrue(desc.contains("OWN_FOCUS"))
        assertTrue(desc.contains("STEAL_TOP_FOCUS_DISABLED"))
    }

    @Test
    fun `建屏请求的标志位包含全部必需位`() {
        // 这里校验的是 VirtualDisplayConfig 那一套位（1 shl 10 等），
        // 与上面 Display.getFlags() 那一套是独立的。
        val flags = VirtualDisplaySupport.TRUSTED_INTERACTIVE_FLAGS
        assertTrue("需要 TRUSTED", flags and VirtualDisplaySupport.FLAG_TRUSTED != 0)
        assertTrue("需要 OWN_FOCUS", flags and VirtualDisplaySupport.FLAG_OWN_FOCUS != 0)
        assertTrue("需要 SUPPORTS_TOUCH", flags and VirtualDisplaySupport.FLAG_SUPPORTS_TOUCH != 0)
        assertTrue(
            "需要 STEAL_TOP_FOCUS_DISABLED",
            flags and VirtualDisplaySupport.FLAG_STEAL_TOP_FOCUS_DISABLED != 0
        )
    }

    @Test
    fun `建屏标志不含 ROTATES_WITH_CONTENT`() {
        // 跟随旋转会导致跨应用跳转时重建 Surface，而 Surface 侧没有接管方，
        // 重建会让截图链路失效。锁死画幅是刻意的。
        assertTrue(
            VirtualDisplaySupport.TRUSTED_INTERACTIVE_FLAGS and (1 shl 7) == 0
        )
    }

    @Test
    fun `画幅常量在合理范围`() {
        assertEquals(1080, VirtualDisplaySupport.DEFAULT_WIDTH)
        assertEquals(2400, VirtualDisplaySupport.DEFAULT_HEIGHT)
        assertTrue(VirtualDisplaySupport.MIN_SIZE < VirtualDisplaySupport.DEFAULT_WIDTH)
        assertTrue(VirtualDisplaySupport.DEFAULT_WIDTH < VirtualDisplaySupport.MAX_SIZE)
    }
}
