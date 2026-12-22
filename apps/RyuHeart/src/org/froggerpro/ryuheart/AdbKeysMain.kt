// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.annotation.SuppressLint
import android.os.IBinder
import kotlin.system.exitProcess

/**
 * Lists and revokes the computers allowed to debug this phone. Runs as root or shell through
 * app_process, never inside the app, because Android's ADB service only accepts those callers.
 *
 * Android keeps the keys in memory and rewrites its files from there, so editing /data/misc/adb does
 * not revoke anything reliably. Method names are looked up at run time: they are stable across
 * versions, while the transaction numbers are not.
 *
 * Usage: `app_process / org.froggerpro.ryuheart.AdbKeysMain list|revoke <fingerprint>|revoke-all`
 */
object AdbKeysMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            run(args)
        } catch (e: ReflectiveOperationException) {
            val cause = e.cause
            System.err.println(
                if (cause is SecurityException) "Android refused access to the ADB service."
                else "This Android version does not offer the ADB key list (${e.javaClass.simpleName}).",
            )
            3
        }
        exitProcess(code)
    }

    private fun run(args: Array<String>): Int {
        val service = adbService()
        when (args.firstOrNull()) {
            "list" -> {
                val devices = service.javaClass.getMethod("getPairedDevices").invoke(service)
                println(AdbCore.KEYS_OK)
                (devices as? Array<*>)?.filterNotNull()?.forEach { entry ->
                    val fingerprint = field(entry, "keyFingerprint")?.toString().orEmpty()
                    val device = field(entry, "device")
                    val name = device?.let { field(it, "name") }?.toString().orEmpty()
                        .map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
                    val connected = device?.let { field(it, "connected") } == true
                    println("${if (connected) 1 else 0}\t$fingerprint\t$name")
                }
            }
            "revoke" -> {
                val fingerprint = args.getOrNull(1).orEmpty()
                if (!AdbCore.validFingerprint(fingerprint)) return 2
                service.javaClass.getMethod("unpairDevice", String::class.java).invoke(service, fingerprint)
            }
            "revoke-all" -> service.javaClass.getMethod("clearDebuggingKeys").invoke(service)
            else -> return 2
        }
        return 0
    }

    @SuppressLint("PrivateApi")
    private fun adbService(): Any {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "adb") as? IBinder
            ?: throw ClassNotFoundException("adb service")
        return Class.forName("android.debug.IAdbManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            ?: throw ClassNotFoundException("IAdbManager")
    }

    private fun field(target: Any, name: String): Any? = target.javaClass.getField(name).get(target)
}
