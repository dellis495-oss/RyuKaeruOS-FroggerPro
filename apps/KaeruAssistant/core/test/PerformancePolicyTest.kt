// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun assertPerf(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

object PerformancePolicyTest {
    fun heatAndPowerSaveOverrideEverything() {
        val hot = PerformancePolicy.Signals(thermalStatus = 2, powerSave = false, batteryPct = 95, charging = true, foregroundIsGame = true)
        assertPerf(PerformancePolicy.resolveProfile("Gaming", hot) == PerformancePolicy.SystemProfile.SAVER, "heat must force saver")
        val saver = PerformancePolicy.Signals(thermalStatus = 0, powerSave = true, batteryPct = 95, charging = false, foregroundIsGame = true)
        assertPerf(PerformancePolicy.resolveProfile("Daily", saver) == PerformancePolicy.SystemProfile.SAVER, "power save must force saver")
    }

    fun autoDetectsGamesAndBatteryTiers() {
        val game = PerformancePolicy.Signals(thermalStatus = 0, powerSave = false, batteryPct = 70, charging = false, foregroundIsGame = true)
        assertPerf(PerformancePolicy.resolveProfile("Auto", game) == PerformancePolicy.SystemProfile.GAMING, "auto should pick gaming")
        val low = PerformancePolicy.Signals(thermalStatus = 0, powerSave = false, batteryPct = 15, charging = false)
        assertPerf(PerformancePolicy.resolveProfile("Auto", low) == PerformancePolicy.SystemProfile.SAVER, "low battery should pick saver")
        val travel = PerformancePolicy.Signals(thermalStatus = 0, powerSave = false, batteryPct = 30, charging = false)
        assertPerf(PerformancePolicy.resolveProfile("Auto", travel) == PerformancePolicy.SystemProfile.TRAVEL, "mid discharging should pick travel")
        val charging = PerformancePolicy.Signals(thermalStatus = 0, powerSave = false, batteryPct = 30, charging = true)
        assertPerf(PerformancePolicy.resolveProfile("Auto", charging) == PerformancePolicy.SystemProfile.DAILY, "charging should pick daily")
    }

    fun overrideRoundTripAndResolution() {
        val map = mapOf(
            "org.froggerpro.assistant" to PerformancePolicy.RefreshHint.STANDARD,
            "org.froggerpro.files" to PerformancePolicy.RefreshHint.HIGH,
            "org.froggerpro.dolphy" to PerformancePolicy.RefreshHint.AUTO,
        )
        val encoded = PerformancePolicy.encodeOverrides(map)
        val decoded = PerformancePolicy.decodeOverrides(encoded)
        assertPerf(decoded.size == 2, "AUTO should be omitted: $decoded")
        assertPerf(decoded["org.froggerpro.files"] == PerformancePolicy.RefreshHint.HIGH, "files override preserved")
        assertPerf(
            PerformancePolicy.resolveAppHint("org.froggerpro.files", PerformancePolicy.SystemProfile.DAILY, decoded, constrained = true) ==
                PerformancePolicy.RefreshHint.SAVER,
            "constrained must force saver",
        )
    }
}

fun main() {
    PerformancePolicyTest.heatAndPowerSaveOverrideEverything()
    PerformancePolicyTest.autoDetectsGamesAndBatteryTiers()
    PerformancePolicyTest.overrideRoundTripAndResolution()
}
