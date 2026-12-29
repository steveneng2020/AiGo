package com.aicode.feature.device.a11y

/** Bounds used to reject a coordinate click that would hit AiGo's own mutating controls. */
data class SelfProtectionBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    fun contains(x: Float, y: Float): Boolean = x >= left && x <= right && y >= top && y <= bottom
}

/**
 * PhoneControl runs inside AiGo itself. Clicking the visible stop button of the
 * active chat would cancel the very tool call that is doing the verification.
 * Keep the rule pure so it can be covered by JVM unit tests without a device.
 */
object SelfDevGuiSelfProtection {
    fun shouldBlockStopClick(
        foregroundPackage: String?,
        ownPackage: String,
        x: Float,
        y: Float,
        stopBounds: SelfProtectionBounds?,
    ): Boolean = foregroundPackage == ownPackage && stopBounds?.contains(x, y) == true

    fun shouldBlockStopNodeClick(
        foregroundPackage: String?,
        ownPackage: String,
        locatorText: String?,
        stopLabel: String,
    ): Boolean = foregroundPackage == ownPackage && locatorText?.trim() == stopLabel
}
