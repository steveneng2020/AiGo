package com.aicode.feature.agent.domain.mcp.selfdev

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.roundToInt

/** 设备只读上下文的纯映射逻辑：不依赖 Android 框架，方便单测覆盖 JSON 字段与降级输出。 */
object SelfDevLocalMcpDeviceContext {
    private const val STATUS_UNKNOWN = 1
    private const val STATUS_CHARGING = 2
    private const val STATUS_DISCHARGING = 3
    private const val STATUS_NOT_CHARGING = 4
    private const val STATUS_FULL = 5

    fun batteryFromValues(
        level: Int? = null,
        scale: Int? = null,
        status: Int? = null,
        plugged: Int? = null,
        temperatureTenthsC: Int? = null,
        voltageMv: Int? = null,
        health: Int? = null,
        technology: String? = null
    ): String = buildBattery(
        available = true,
        levelPercent = batteryPercent(level, scale),
        status = status,
        plugged = plugged,
        temperatureTenthsC = temperatureTenthsC,
        voltageMv = voltageMv,
        health = health,
        technology = technology,
        error = null
    )

    fun batteryUnavailable(reason: String): String = buildBattery(
        available = false,
        levelPercent = null,
        status = null,
        plugged = null,
        temperatureTenthsC = null,
        voltageMv = null,
        health = null,
        technology = null,
        error = reason
    )

    fun networkFromCapabilities(
        connected: Boolean,
        transports: List<Int> = emptyList(),
        hasInternet: Boolean? = null,
        validated: Boolean? = null,
        metered: Boolean? = null,
        vpn: Boolean? = null
    ): String = buildNetwork(
        available = true,
        connected = connected,
        transports = transports,
        hasInternet = hasInternet,
        validated = validated,
        metered = metered,
        vpn = vpn,
        error = null
    )

    fun networkUnavailable(reason: String): String = buildNetwork(
        available = false,
        connected = false,
        transports = emptyList(),
        hasInternet = null,
        validated = null,
        metered = null,
        vpn = null,
        error = reason
    )

    fun transportName(code: Int): String = when (code) {
        0 -> "cellular"
        1 -> "wifi"
        2 -> "bluetooth"
        3 -> "ethernet"
        4 -> "vpn"
        5 -> "wifi_aware"
        6 -> "lowpan"
        7 -> "usb"
        9 -> "thread"
        10 -> "satellite"
        else -> "transport_$code"
    }

    private fun buildBattery(
        available: Boolean,
        levelPercent: Int?,
        status: Int?,
        plugged: Int?,
        temperatureTenthsC: Int?,
        voltageMv: Int?,
        health: Int?,
        technology: String?,
        error: String?
    ): String = buildJsonObject {
        val pluggedLabel = plugged?.let { pluggedNames(it) }
        val charging = when {
            status == null && plugged == null -> null
            status == STATUS_CHARGING || status == STATUS_FULL -> true
            status == STATUS_DISCHARGING || status == STATUS_NOT_CHARGING -> false
            else -> plugged != null && plugged != 0
        }
        put("available", JsonPrimitive(available))
        put("levelPercent", levelPercent?.let { JsonPrimitive(it) } ?: JsonNull)
        put("charging", charging?.let { JsonPrimitive(it) } ?: JsonNull)
        put("status", status?.let { JsonPrimitive(batteryStatusName(it)) } ?: JsonNull)
        put("plugged", pluggedLabel?.let { JsonPrimitive(it) } ?: JsonNull)
        put(
            "temperatureC",
            temperatureTenthsC
                ?.takeIf { it != Int.MIN_VALUE }
                ?.let { JsonPrimitive(it / 10.0) }
                ?: JsonNull
        )
        put("voltageMv", voltageMv?.takeIf { it > 0 }?.let { JsonPrimitive(it) } ?: JsonNull)
        put("health", health?.let { JsonPrimitive(batteryHealthName(it)) } ?: JsonNull)
        put("technology", technology?.trim()?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull)
        put("error", error?.let { JsonPrimitive(it) } ?: JsonNull)
    }.toString()

    private fun buildNetwork(
        available: Boolean,
        connected: Boolean,
        transports: List<Int>,
        hasInternet: Boolean?,
        validated: Boolean?,
        metered: Boolean?,
        vpn: Boolean?,
        error: String?
    ): String = buildJsonObject {
        put("available", JsonPrimitive(available))
        put("connected", JsonPrimitive(connected))
        put("transports", buildJsonArray {
            transports.map { transportName(it) }.distinct().forEach { add(JsonPrimitive(it)) }
        })
        put("hasInternet", hasInternet?.let { JsonPrimitive(it) } ?: JsonNull)
        put("validated", validated?.let { JsonPrimitive(it) } ?: JsonNull)
        put("metered", metered?.let { JsonPrimitive(it) } ?: JsonNull)
        put("vpn", vpn?.let { JsonPrimitive(it) } ?: JsonNull)
        put("error", error?.let { JsonPrimitive(it) } ?: JsonNull)
    }.toString()

    private fun batteryPercent(level: Int?, scale: Int?): Int? {
        if (level == null || scale == null || scale <= 0 || level < 0) return null
        return ((level.toDouble() / scale.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
    }

    private fun batteryStatusName(status: Int): String = when (status) {
        STATUS_CHARGING -> "charging"
        STATUS_DISCHARGING -> "discharging"
        STATUS_NOT_CHARGING -> "not_charging"
        STATUS_FULL -> "full"
        STATUS_UNKNOWN -> "unknown"
        else -> "unknown"
    }

    private fun batteryHealthName(health: Int): String = when (health) {
        2 -> "good"
        3 -> "overheat"
        4 -> "dead"
        5 -> "over_voltage"
        6 -> "failure"
        7 -> "cold"
        else -> "unknown"
    }

    private fun pluggedNames(plugged: Int): String {
        if (plugged == 0) return "none"
        val names = mutableListOf<String>()
        if (plugged and 1 != 0) names += "ac"
        if (plugged and 2 != 0) names += "usb"
        if (plugged and 4 != 0) names += "wireless"
        if (plugged and 8 != 0) names += "dock"
        return if (names.isEmpty()) "other" else names.joinToString("+")
    }
}
