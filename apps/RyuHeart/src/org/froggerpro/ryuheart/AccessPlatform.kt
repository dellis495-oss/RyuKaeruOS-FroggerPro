// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import moe.shizuku.api.BinderContainer
import java.lang.reflect.InvocationTargetException
import java.security.MessageDigest

/**
 * The platform calls the access service needs, for a process that is the shell user and not an app.
 * They are not in the SDK and their parameters change between versions, so each is looked up by
 * name and tried with every known argument list, newest first. A refusal by Android is passed on;
 * only a wrong shape is tried again.
 */
@SuppressLint("PrivateApi", "BlockedPrivateApi", "DiscouragedPrivateApi")
internal object AccessPlatform {
    private const val SHELL_PKG = "com.android.shell"

    private fun service(name: String, stub: String): Any {
        val sm = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
        var binder = sm.invoke(null, name) as? IBinder
        var tries = 0
        while (binder == null && tries++ < 60) { // right after a restart of the phone
            Thread.sleep(1000)
            binder = sm.invoke(null, name) as? IBinder
        }
        checkNotNull(binder) { "$name is not running" }
        return Class.forName("$stub\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    private val activity by lazy { service("activity", "android.app.IActivityManager") }
    private val packages by lazy { service("package", "android.content.pm.IPackageManager") }
    private val users by lazy { service("user", "android.os.IUserManager") }

    private fun args(vararg a: Any?): Array<out Any?> = a

    private fun call(target: Any, name: String, vararg shapes: Array<out Any?>): Any? {
        val iface = target.javaClass.interfaces.firstOrNull() ?: target.javaClass
        val methods = iface.methods.filter { it.name == name }
        for (shape in shapes) for (m in methods) {
            if (m.parameterTypes.size != shape.size) continue
            try {
                return m.invoke(target, *shape)
            } catch (_: IllegalArgumentException) {
                continue
            } catch (e: InvocationTargetException) {
                throw e.cause ?: e
            }
        }
        throw NoSuchMethodException("$name of ${iface.simpleName}")
    }

    fun userOf(uid: Int) = uid / 100000
    fun appOf(uid: Int) = uid % 100000

    fun packagesOf(uid: Int): List<String> = runCatching {
        (call(packages, "getPackagesForUid", args(uid)) as? Array<*>)?.filterIsInstance<String>()
    }.getOrNull().orEmpty()

    // An Int widens to a long parameter by itself, so one shape serves every version.
    fun packageInfo(pkg: String, flags: Int, user: Int): PackageInfo? =
        runCatching { call(packages, "getPackageInfo", args(pkg, flags, user)) as? PackageInfo }.getOrNull()

    fun appInfo(pkg: String, user: Int): ApplicationInfo? =
        runCatching { call(packages, "getApplicationInfo", args(pkg, 0, user)) as? ApplicationInfo }.getOrNull()

    fun installed(flags: Int, user: Int): List<PackageInfo> = runCatching {
        val slice = call(packages, "getInstalledPackages", args(flags, user))
        (slice?.javaClass?.getMethod("getList")?.invoke(slice) as? List<*>)?.filterIsInstance<PackageInfo>()
    }.getOrNull().orEmpty()

    fun userIds(): List<Int> = runCatching {
        (call(users, "getUsers", args(true), args(true, true, true)) as? List<*>)
            ?.mapNotNull { u -> u?.javaClass?.getField("id")?.getInt(u) }
    }.getOrNull().orEmpty().ifEmpty { listOf(0) }

    fun isClient(pkg: String, user: Int): Boolean =
        packageInfo(pkg, PackageManager.GET_PERMISSIONS, user)?.let(::isClient) == true

    fun isClient(info: PackageInfo): Boolean =
        info.requestedPermissions?.contains(ShizukuApi.PERMISSION) == true

    /** SHA-256 of the current signing certificate, or "" when it cannot be read. */
    @Suppress("DEPRECATION")
    fun certificate(pkg: String, user: Int): String {
        val signers = if (Build.VERSION.SDK_INT >= 28) {
            packageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES, user)?.signingInfo?.apkContentsSigners
        } else {
            packageInfo(pkg, PackageManager.GET_SIGNATURES, user)?.signatures
        }
        if (signers.isNullOrEmpty()) return ""
        val sha = MessageDigest.getInstance("SHA-256")
        signers.map { it.toByteArray() }.sortedBy { it.contentHashCode() }.forEach(sha::update)
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    fun certificates(uid: Int): Map<String, String> =
        packagesOf(uid).associateWith { certificate(it, userOf(uid)) }

    fun isRunning(info: PackageInfo, user: Int): Boolean {
        runCatching {
            // PROCESS_STATE_NONEXISTENT is 20 and not in the SDK.
            return call(activity, "getPackageProcessState", args(info.packageName, user, SHELL_PKG), args(info.packageName, SHELL_PKG)) != 20
        }
        return (info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_STOPPED == 0
    }

    fun forceStop(pkg: String, user: Int) {
        runCatching { call(activity, "forceStopPackage", args(pkg, user)) }
    }

    /** Sends [intent] from a process that is not an app to Android, as `am broadcast` does. */
    fun broadcast(intent: Intent) {
        val user = userOf(Process.myUid())
        call(
            activity, "broadcastIntent",
            args(null, intent, null, null, 0, null, null, null, -1, null, true, false, user),
        )
    }

    fun checkPermission(permission: String, pid: Int, uid: Int): Int =
        call(activity, "checkPermission", args(permission, pid, uid)) as? Int ?: PackageManager.PERMISSION_DENIED

    fun property(name: String, fallback: String?): String? =
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
            .invoke(null, name, fallback) as? String

    fun setProperty(name: String, value: String?) {
        try {
            Class.forName("android.os.SystemProperties").getMethod("set", String::class.java, String::class.java)
                .invoke(null, name, value)
        } catch (e: InvocationTargetException) {
            throw IllegalStateException(e.cause?.message)
        }
    }

    /** Calls [method] of an app's `<package>.shizuku` provider with [binder]. Null if it did not answer. */
    fun deliver(pkg: String, user: Int, method: String, binder: IBinder, extra: Bundle.() -> Unit = {}): Bundle? {
        val name = "$pkg.shizuku"
        var held = false
        try {
            val holder = call(
                activity, "getContentProviderExternal",
                args(name, user, null, name), args(name, user, null),
            ) ?: return null
            held = true
            val provider = holder.javaClass.getField("provider").apply { isAccessible = true }.get(holder) ?: return null
            val data = Bundle().apply {
                putParcelable(ShizukuApi.EXTRA_BINDER, BinderContainer(binder))
                extra()
            }
            val shapes = buildList {
                if (Build.VERSION.SDK_INT >= 31) {
                    add(args(AttributionSource.Builder(Process.myUid()).build(), name, method, null, data))
                }
                add(args(null, null, name, method, null, data)) // 11
                add(args(null, name, method, null, data)) // 10
                add(args(null, method, null, data)) // 8 and 9
            }
            return call(provider, "call", *shapes.toTypedArray()) as? Bundle
        } finally {
            if (held) runCatching { call(activity, "removeContentProviderExternal", args(name, null)) }
        }
    }

    /**
     * Tells [started] and [gone] about apps that come to life or end. The observer interface is not
     * in the SDK, so this answers its calls by hand; the numbers are read from the platform.
     */
    fun observeUids(started: (Int) -> Unit, gone: (Int) -> Unit) {
        val iface = "android.app.IUidObserver"
        val stub = Class.forName("$iface\$Stub")
        fun code(name: String): Int = runCatching {
            stub.getDeclaredField("TRANSACTION_$name").apply { isAccessible = true }.getInt(null)
        }.getOrDefault(-1)
        val onGone = code("onUidGone")
        val onActive = code("onUidActive")
        val onIdle = code("onUidIdle")
        val onCached = code("onUidCachedChanged")
        check(onGone > 0 && onActive > 0) { "IUidObserver is different on this Android version" }
        val binder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code !in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(iface)
                when (code) {
                    onGone -> gone(data.readInt())
                    onActive, onIdle -> started(data.readInt())
                    onCached -> {
                        val uid = data.readInt()
                        if (data.readInt() == 0) started(uid)
                    }
                }
                return true
            }
        }
        // Not attached to its descriptor, so asInterface() wraps it instead of casting it.
        val observer = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        observerHeld = binder
        val which = (1 shl 1) or (1 shl 2) or (1 shl 3) or (if (Build.VERSION.SDK_INT >= 27) 1 shl 4 else 0)
        call(activity, "registerUidObserver", args(observer, which, -1, SHELL_PKG))
    }

    @Suppress("unused") private var observerHeld: Binder? = null
}
