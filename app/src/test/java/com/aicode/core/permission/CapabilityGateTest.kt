package com.aicode.core.permission

import android.content.Context
import android.content.SharedPreferences
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用 MockK 内存桩而非 Robolectric：Robolectric 在 Android PRoot 容器里会被
 * RobolectricEnvGuard 整类跳过，内存桩让默认值/往返/拒绝文案在任何环境都真跑。
 * 桩同时钉死存储契约：prefs 名必须是 capability_gate、模式 MODE_PRIVATE、按 cap.key 存取。
 */
class CapabilityGateTest {

    private fun contextWithStore(): Context {
        val store = mutableMapOf<String, Boolean>()
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putBoolean(any(), any()) } answers {
            store[firstArg()] = secondArg()
            editor
        }
        every { editor.apply() } just Runs
        val prefs = mockk<SharedPreferences>()
        every { prefs.getBoolean(any(), any()) } answers { store[firstArg()] ?: secondArg() }
        every { prefs.edit() } returns editor
        val context = mockk<Context>()
        every { context.getSharedPreferences("capability_gate", Context.MODE_PRIVATE) } returns prefs
        return context
    }

    @Test
    fun defaultsAllDisabled() {
        val context = contextWithStore()
        CapabilityGate.all().forEach { cap ->
            assertFalse("${cap.key} 默认必须关闭", CapabilityGate.isEnabled(context, cap))
        }
    }

    @Test
    fun setGetRoundTrip() {
        val context = contextWithStore()
        CapabilityGate.all().forEach { cap ->
            CapabilityGate.setEnabled(context, cap, true)
            assertTrue("${cap.key} 开启后应读到 true", CapabilityGate.isEnabled(context, cap))
            CapabilityGate.setEnabled(context, cap, false)
            assertFalse("${cap.key} 关闭后应读回 false", CapabilityGate.isEnabled(context, cap))
        }
    }

    @Test
    fun enablingOneDoesNotAffectOthers() {
        val context = contextWithStore()
        CapabilityGate.setEnabled(context, Capability.GUI_CONTROL, true)
        assertTrue(CapabilityGate.isEnabled(context, Capability.GUI_CONTROL))
        CapabilityGate.all().filter { it != Capability.GUI_CONTROL }.forEach { cap ->
            assertFalse("${cap.key} 不应被连带开启", CapabilityGate.isEnabled(context, cap))
        }
    }

    @Test
    fun requireRejectsWithKeyAndGuide() {
        val context = contextWithStore()
        CapabilityGate.all().forEach { cap ->
            val denial = CapabilityGate.require(context, cap)
            assertNotNull("${cap.key} 未授权必须拒绝", denial)
            assertTrue("拒绝文案须含能力标识", denial!!.contains(cap.key))
            assertTrue("拒绝文案须含能力名称", denial.contains(cap.label))
            assertTrue("拒绝文案须含开启指引", denial.contains("设置 → 权限与后台 → 权限与能力 → 能力授权"))
        }
    }

    @Test
    fun requirePassesWhenEnabled() {
        val context = contextWithStore()
        CapabilityGate.all().forEach { cap ->
            CapabilityGate.setEnabled(context, cap, true)
            assertNull("${cap.key} 已授权应放行", CapabilityGate.require(context, cap))
        }
    }

    @Test
    fun allCoversEveryCapability() {
        assertEquals(Capability.entries.toList(), CapabilityGate.all())
    }
}
