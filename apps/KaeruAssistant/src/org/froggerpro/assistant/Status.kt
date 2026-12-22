// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build

/** Read device status locally. It is shown in the app and is never added to an engine prompt. */
internal fun localPhoneStatus(context: Context): String {
    val capacity = context.getSystemService(BatteryManager::class.java)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    val battery = if (capacity != null && capacity in 0..100) "$capacity%" else "Unavailable"
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val network = connectivity?.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
    val transport = when {
        network == null -> "Offline"
        network.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
        network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        network.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> "Connected"
    }
    val validation = if (network != null &&
        !network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    ) " (Internet unverified)" else ""
    return buildString {
        appendLine("Battery  $battery")
        appendLine("Connection  $transport$validation")
        appendLine("Android  ${Build.VERSION.RELEASE}")
        append("Security patch  ${Build.VERSION.SECURITY_PATCH.ifBlank { "Unavailable" }}")
    }
}
