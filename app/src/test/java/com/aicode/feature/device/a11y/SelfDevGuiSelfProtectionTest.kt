package com.aicode.feature.device.a11y

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevGuiSelfProtectionTest {

    private val stopBounds = SelfProtectionBounds(900, 2300, 1180, 2600)

    @Test
    fun `当前台是 AiGo 且坐标命中停止按钮时阻止点击`() {
        assertTrue(
            SelfDevGuiSelfProtection.shouldBlockStopClick(
                foregroundPackage = "com.aigo",
                ownPackage = "com.aigo",
                x = 1045f,
                y = 2475f,
                stopBounds = stopBounds,
            )
        )
    }

    @Test
    fun `非 AiGo 前台或停止按钮范围外不阻止`() {
        assertFalse(
            SelfDevGuiSelfProtection.shouldBlockStopClick(
                foregroundPackage = "com.android.settings",
                ownPackage = "com.aigo",
                x = 1045f,
                y = 2475f,
                stopBounds = stopBounds,
            )
        )
        assertFalse(
            SelfDevGuiSelfProtection.shouldBlockStopClick(
                foregroundPackage = "com.aigo",
                ownPackage = "com.aigo",
                x = 100f,
                y = 100f,
                stopBounds = stopBounds,
            )
        )
        assertFalse(
            SelfDevGuiSelfProtection.shouldBlockStopClick(
                foregroundPackage = "com.aigo",
                ownPackage = "com.aigo",
                x = 1045f,
                y = 2475f,
                stopBounds = null,
            )
        )
    }

    @Test
    fun `节点点击停止文案时阻止且其他文案不阻止`() {
        assertTrue(
            SelfDevGuiSelfProtection.shouldBlockStopNodeClick(
                foregroundPackage = "com.aigo",
                ownPackage = "com.aigo",
                locatorText = " 停止 ",
                stopLabel = "停止",
            )
        )
        assertFalse(
            SelfDevGuiSelfProtection.shouldBlockStopNodeClick(
                foregroundPackage = "com.aigo",
                ownPackage = "com.aigo",
                locatorText = "设置",
                stopLabel = "停止",
            )
        )
        assertFalse(
            SelfDevGuiSelfProtection.shouldBlockStopNodeClick(
                foregroundPackage = "com.android.settings",
                ownPackage = "com.aigo",
                locatorText = "停止",
                stopLabel = "停止",
            )
        )
    }
}
