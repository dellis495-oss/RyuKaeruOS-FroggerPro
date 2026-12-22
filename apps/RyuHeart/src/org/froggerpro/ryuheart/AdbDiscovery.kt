// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/** Finds debugging services that Android phones announce on the local network (mDNS). */
object AdbDiscovery {
    enum class Kind(val service: String, val label: String) {
        CONNECT("_adb-tls-connect._tcp", "Wireless debugging"),
        PAIRING("_adb-tls-pairing._tcp", "Waiting to pair"),
        PLAIN("_adb._tcp", "ADB over TCP"),
    }

    data class Found(val name: String, val kind: Kind, val address: AdbCore.Address, val isThisPhone: Boolean)

    /** Emits the current list each time it changes, until collection stops. Needs [LanAccess]. */
    fun watch(ctx: Context): Flow<List<Found>> = callbackFlow {
        val nsd = ctx.applicationContext.getSystemService(NsdManager::class.java)
        if (nsd == null) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val lock = Any()
        val found = linkedMapOf<Pair<Kind, String>, Found>()
        // Android resolves one service at a time, so the rest wait here.
        val waiting = ArrayDeque<Pair<Kind, NsdServiceInfo>>()
        var resolving = false
        val own = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }.mapNotNull { it.hostAddress }.toSet()
        }.getOrDefault(emptySet())

        fun publish() = trySend(synchronized(lock) { found.values.sortedWith(compareBy({ it.kind }, { it.name })) })

        fun resolveNext() {
            val (kind, info) = synchronized(lock) {
                if (resolving) return
                val next = waiting.removeFirstOrNull() ?: return
                resolving = true
                next
            }
            fun finish() {
                synchronized(lock) { resolving = false }
                resolveNext()
            }
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(service: NsdServiceInfo, error: Int) = finish()

                @Suppress("DEPRECATION")
                override fun onServiceResolved(service: NsdServiceInfo) {
                    val host = service.host
                    // An IPv6 link-local address needs an interface name that adb in Linux may not know.
                    if (host is Inet4Address) {
                        val ip = host.hostAddress.orEmpty()
                        synchronized(lock) {
                            found[kind to info.serviceName] =
                                Found(info.serviceName, kind, AdbCore.Address(ip, service.port), ip in own)
                        }
                        publish()
                    }
                    finish()
                }
            }
            @Suppress("DEPRECATION")
            runCatching { nsd.resolveService(info, listener) }.onFailure { finish() }
        }

        val listeners = Kind.values().map { kind ->
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit
                override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
                override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
                override fun onServiceFound(service: NsdServiceInfo) {
                    synchronized(lock) { waiting.addLast(kind to service) }
                    resolveNext()
                }
                override fun onServiceLost(service: NsdServiceInfo) {
                    synchronized(lock) {
                        found.remove(kind to service.serviceName)
                        waiting.removeAll { it.first == kind && it.second.serviceName == service.serviceName }
                    }
                    publish()
                }
            }.also { listener ->
                runCatching { nsd.discoverServices(kind.service, NsdManager.PROTOCOL_DNS_SD, listener) }
            }
        }
        publish()
        awaitClose { listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } } }
    }
}
