// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

internal object ToolboxCore {
    fun validPackage(name: String) = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+").matches(name)

    fun rateList(old: String, pkg: String, low: Boolean): String {
        require(validPackage(pkg))
        val names = old.trim().takeUnless { it == "null" }.orEmpty().split(",")
            .map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        require(names.all(::validPackage))
        if (low) names.add(pkg) else names.remove(pkg)
        return names.joinToString(",")
    }

    fun sampleFps(previous: Long, frames: Long, elapsed: Long): Int? =
        if (previous < 0 || frames <= previous || elapsed < 250) null
        else ((frames - previous) * 1000 / elapsed).toInt().takeIf { it in 1..240 }

    fun history(previous: String, time: Long, level: Int, temp: Int): String {
        if (level !in 0..100) return previous
        val lines = previous.lines().filter { it.isNotBlank() }
        val last = lines.lastOrNull()?.substringBefore(',')?.toLongOrNull()
        if (last != null && time - last in 0L until 300000L) return previous
        return (lines.takeLast(287) + "$time,$level,$temp").joinToString("\n")
    }

    fun trigger(kind: String, charging: Boolean, bluetooth: Boolean, clock: String,
                targetTime: String, foreground: String, pkg: String) = when (kind) {
        "Charging" -> charging
        "Bluetooth" -> bluetooth
        "Time" -> clock == targetTime
        "App" -> validPackage(pkg) && foreground == pkg
        else -> false
    }
}
