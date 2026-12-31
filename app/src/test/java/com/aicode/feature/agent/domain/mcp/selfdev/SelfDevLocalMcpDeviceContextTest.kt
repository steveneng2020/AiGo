package com.aicode.feature.agent.domain.mcp.selfdev

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevLocalMcpDeviceContextTest {

    private fun parseBattery(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private fun parseNetwork(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun batteryMapsLevelStatusPluggedTemperatureAndHealth() {
        val obj = parseBattery(
            SelfDevLocalMcpDeviceContext.batteryFromValues(
                level = 42,
                scale = 80,
                status = 2,
                plugged = 1,
                temperatureTenthsC = 325,
                voltageMv = 4120,
                health = 2,
                technology = " Li-ion "
            )
        )
        assertTrue(obj["available"]!!.jsonPrimitive.boolean)
        assertEquals(53, obj["levelPercent"]!!.jsonPrimitive.int)
        assertTrue(obj["charging"]!!.jsonPrimitive.boolean)
        assertEquals("charging", obj["status"]!!.jsonPrimitive.content)
        assertEquals("ac", obj["plugged"]!!.jsonPrimitive.content)
        assertEquals(32.5, obj["temperatureC"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(4120, obj["voltageMv"]!!.jsonPrimitive.int)
        assertEquals("good", obj["health"]!!.jsonPrimitive.content)
        assertEquals("Li-ion", obj["technology"]!!.jsonPrimitive.content)
        assertTrue(obj["error"] is JsonNull)
    }

    @Test
    fun batteryHandlesDischargingMultiplePluggedTypesAndMissingFields() {
        val obj = parseBattery(
            SelfDevLocalMcpDeviceContext.batteryFromValues(
                level = -1,
                scale = 0,
                status = 3,
                plugged = 1 or 2,
                health = 3
            )
        )
        assertTrue(obj["available"]!!.jsonPrimitive.boolean)
        assertTrue(obj["levelPercent"] is JsonNull)
        assertFalse(obj["charging"]!!.jsonPrimitive.boolean)
        assertEquals("discharging", obj["status"]!!.jsonPrimitive.content)
        assertEquals("ac+usb", obj["plugged"]!!.jsonPrimitive.content)
        assertEquals("overheat", obj["health"]!!.jsonPrimitive.content)
        assertTrue(obj["temperatureC"] is JsonNull)
        assertTrue(obj["voltageMv"] is JsonNull)
        assertTrue(obj["technology"] is JsonNull)
    }

    @Test
    fun batteryWithoutStatusOrPluggedLeavesChargingUnknown() {
        val obj = parseBattery(SelfDevLocalMcpDeviceContext.batteryFromValues(level = 50, scale = 100))
        assertEquals(50, obj["levelPercent"]!!.jsonPrimitive.int)
        assertTrue(obj["charging"] is JsonNull)
        assertTrue(obj["status"] is JsonNull)
        assertTrue(obj["plugged"] is JsonNull)
        assertTrue(obj["error"] is JsonNull)
    }

    @Test
    fun batteryUnavailableDegradesToNullFieldsAndError() {
        val obj = parseBattery(SelfDevLocalMcpDeviceContext.batteryUnavailable("battery status unavailable"))
        assertFalse(obj["available"]!!.jsonPrimitive.boolean)
        assertTrue(obj["levelPercent"] is JsonNull)
        assertTrue(obj["charging"] is JsonNull)
        assertTrue(obj["temperatureC"] is JsonNull)
        assertEquals("battery status unavailable", obj["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun networkMapsTransportsCapabilitiesAndMetering() {
        val obj = parseNetwork(
            SelfDevLocalMcpDeviceContext.networkFromCapabilities(
                connected = true,
                transports = listOf(1, 4),
                hasInternet = true,
                validated = false,
                metered = false,
                vpn = true
            )
        )
        assertTrue(obj["available"]!!.jsonPrimitive.boolean)
        assertTrue(obj["connected"]!!.jsonPrimitive.boolean)
        val transports = obj["transports"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("wifi", "vpn"), transports)
        assertTrue(obj["hasInternet"]!!.jsonPrimitive.boolean)
        assertFalse(obj["validated"]!!.jsonPrimitive.boolean)
        assertFalse(obj["metered"]!!.jsonPrimitive.boolean)
        assertTrue(obj["vpn"]!!.jsonPrimitive.boolean)
        assertTrue(obj["error"] is JsonNull)
    }

    @Test
    fun networkDisconnectedKeepsNullCapabilities() {
        val obj = parseNetwork(SelfDevLocalMcpDeviceContext.networkFromCapabilities(connected = false))
        assertTrue(obj["available"]!!.jsonPrimitive.boolean)
        assertFalse(obj["connected"]!!.jsonPrimitive.boolean)
        assertTrue(obj["transports"]!!.jsonArray.isEmpty())
        assertTrue(obj["hasInternet"] is JsonNull)
        assertTrue(obj["validated"] is JsonNull)
        assertTrue(obj["metered"] is JsonNull)
        assertTrue(obj["vpn"] is JsonNull)
        assertTrue(obj["error"] is JsonNull)
    }

    @Test
    fun networkUnavailableDegradesWithError() {
        val obj = parseNetwork(SelfDevLocalMcpDeviceContext.networkUnavailable("permission denied"))
        assertFalse(obj["available"]!!.jsonPrimitive.boolean)
        assertFalse(obj["connected"]!!.jsonPrimitive.boolean)
        assertTrue(obj["transports"]!!.jsonArray.isEmpty())
        assertTrue(obj["validated"] is JsonNull)
        assertEquals("permission denied", obj["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun transportNameMapsKnownCodesAndFallsBackForUnknown() {
        assertEquals("cellular", SelfDevLocalMcpDeviceContext.transportName(0))
        assertEquals("wifi", SelfDevLocalMcpDeviceContext.transportName(1))
        assertEquals("bluetooth", SelfDevLocalMcpDeviceContext.transportName(2))
        assertEquals("ethernet", SelfDevLocalMcpDeviceContext.transportName(3))
        assertEquals("vpn", SelfDevLocalMcpDeviceContext.transportName(4))
        assertEquals("wifi_aware", SelfDevLocalMcpDeviceContext.transportName(5))
        assertEquals("lowpan", SelfDevLocalMcpDeviceContext.transportName(6))
        assertEquals("usb", SelfDevLocalMcpDeviceContext.transportName(7))
        assertEquals("thread", SelfDevLocalMcpDeviceContext.transportName(9))
        assertEquals("satellite", SelfDevLocalMcpDeviceContext.transportName(10))
        assertEquals("transport_8", SelfDevLocalMcpDeviceContext.transportName(8))
    }
}
