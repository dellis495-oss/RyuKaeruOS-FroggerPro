// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import moe.shizuku.api.BinderContainer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Commands with ADB rights (uid 2000) through RyuHeart's App access, for work that does not need
 * root. The separate Shizuku app speaks the same language and works too.
 *
 * An app that uses this declares [KaeruAccessProvider] and the API_V23 permission in its manifest.
 * The service hands itself over when the app starts. The user is asked the first time a command
 * runs, so call [exec] from a tap, off the main thread.
 */
object KaeruAccess {
    private const val SERVICE = "moe.shizuku.server.IShizukuService"
    private const val APPLICATION = "moe.shizuku.server.IShizukuApplication"
    private const val PROCESS = "moe.shizuku.server.IRemoteProcess"
    private const val NEW_PROCESS = 8
    private const val REQUEST_PERMISSION = 15
    private const val ATTACH_APPLICATION = 18
    private const val APP_BIND = 2
    private const val APP_PERMISSION_RESULT = 3
    private const val PROC_OUTPUT = 1
    private const val PROC_INPUT = 2
    private const val PROC_WAIT = 4
    private const val PROC_DESTROY = 6
    private const val PROC_WAIT_TIMEOUT = 8

    const val HINT = "Turn on App access in RyuHeart and allow this app there, or allow root."

    @Volatile private var service: IBinder? = null
    @Volatile private var ryuheart = false
    @Volatile private var allowed = false
    @Volatile private var answer: CountDownLatch? = null
    // Separate lock so waiting on user permission never blocks connect() on Binder threads.
    private val permLock = Any()

    /** The service is running. Whether this app may use it is asked at the first command. */
    val available: Boolean get() = service?.pingBinder() == true

    private val app = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != APP_BIND && code != APP_PERMISSION_RESULT) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(APPLICATION)
            if (code == APP_PERMISSION_RESULT) data.readInt()
            val b = if (data.readInt() != 0) Bundle.CREATOR.createFromParcel(data) else Bundle()
            if (code == APP_BIND) {
                allowed = b.getBoolean("shizuku:attach-reply-permission-granted")
            } else {
                allowed = b.getBoolean("shizuku:request-permission-reply-allowed")
                answer?.countDown()
            }
            return true
        }
    }

    /** Takes the service from the provider. [own]: RyuHeart's, which is preferred when Shizuku runs too. */
    @Synchronized
    fun connect(binder: IBinder, pkg: String, own: Boolean) {
        if (service === binder || !own && ryuheart && available) return
        ryuheart = own
        allowed = false
        service = binder
        runCatching {
            binder.linkToDeath({
                if (service === binder) {
                    service = null
                    allowed = false
                    answer?.countDown()
                }
            }, 0)
            call(binder, SERVICE, ATTACH_APPLICATION, {
                writeStrongBinder(app)
                writeInt(1)
                Bundle().apply {
                    putString("shizuku:attach-package-name", pkg)
                    putInt("shizuku:attach-api-version", 13)
                }.writeToParcel(this, 0)
            }) {}
        }
    }

    /** Asks the user unless they have answered before. Blocks until there is an answer. */
    private fun mayUse(binder: IBinder): Boolean = synchronized(permLock) {
        if (service !== binder) return@synchronized false
        if (allowed) return@synchronized true
        val latch = CountDownLatch(1)
        answer = latch
        return@synchronized runCatching {
            call(binder, SERVICE, REQUEST_PERMISSION, { writeInt(1) }) {}
            latch.await(2, TimeUnit.MINUTES) && allowed && service === binder
        }.getOrDefault(false).also { answer = null }
    }

    /**
     * Runs [cmd] with ADB rights where the user allows that, else as root. Only for commands the
     * shell user can do; everything else belongs in [KaeruRoot.exec].
     */
    fun exec(cmd: String, timeoutSec: Long = 20, maxOut: Int = 1 shl 20): KaeruRoot.Out {
        shell(cmd, timeoutSec, maxOut)?.let { return it }
        val r = KaeruRoot.exec(cmd, timeoutSec, maxOut = maxOut)
        return if (r.code == KaeruRoot.EXIT_NO_ROOT) KaeruRoot.Out(r.code, HINT) else r
    }

    /** Null when the service is off or the user said no: nothing has run then. */
    fun shell(cmd: String, timeoutSec: Long = 20, maxOut: Int = 1 shl 20): KaeruRoot.Out? {
        val b = service?.takeIf { it.pingBinder() } ?: return null
        if (!mayUse(b)) return null
        val process = runCatching {
            call(b, SERVICE, NEW_PROCESS, {
                writeStringArray(arrayOf("/system/bin/sh", "-c", "exec 2>&1\n$cmd"))
                writeStringArray(null)
                writeString(null)
            }) { readStrongBinder() }
        }.getOrNull() ?: return null
        return try {
            pipe(process, PROC_OUTPUT)?.close()
            val out = pipe(process, PROC_INPUT) ?: return KaeruRoot.Out(1, "The command gave no output.")
            val text = StringBuilder()
            val reader = Thread {
                runCatching {
                    ParcelFileDescriptor.AutoCloseInputStream(out).bufferedReader().use { r ->
                        val chunk = CharArray(4096)
                        while (true) {
                            val n = r.read(chunk)
                            if (n < 0) break
                            synchronized(text) {
                                val remaining = maxOut - text.length
                                if (remaining > 0) text.append(chunk, 0, minOf(n, remaining))
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val ended = call(process, PROCESS, PROC_WAIT_TIMEOUT, {
                writeLong(timeoutSec)
                writeString(TimeUnit.SECONDS.name)
            }) { readInt() != 0 }
            if (!ended) runCatching { call(process, PROCESS, PROC_DESTROY, {}) {} }
            reader.join(if (ended) 3000 else 500) // something left in the background may hold the pipe
            val got = synchronized(text) { text.toString() }.trim()
            if (ended) KaeruRoot.Out(call(process, PROCESS, PROC_WAIT, {}) { readInt() }, got)
            else KaeruRoot.Out(KaeruRoot.EXIT_TIMEOUT, (got + "\nTimed out").trim())
        } catch (e: Exception) {
            runCatching { call(process, PROCESS, PROC_DESTROY, {}) {} }
            KaeruRoot.Out(1, "App access stopped during the command.")
        }
    }

    private fun pipe(process: IBinder, code: Int): ParcelFileDescriptor? = call(process, PROCESS, code, {}) {
        if (readInt() != 0) ParcelFileDescriptor.CREATOR.createFromParcel(this) else null
    }

    private fun <T> call(target: IBinder, descriptor: String, code: Int, write: Parcel.() -> Unit, read: Parcel.() -> T): T {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(descriptor)
            data.write()
            target.transact(code, data, reply, 0)
            reply.readException()
            return reply.read()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}

/**
 * Where the service hands itself to this app. The manifest guards it with a permission that only
 * the shell user and the system hold, so no other app can pose as the service.
 */
class KaeruAccessProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "sendBinder" || extras == null) return null
        extras.classLoader = BinderContainer::class.java.classLoader
        @Suppress("DEPRECATION")
        val b = extras.getParcelable<BinderContainer>("moe.shizuku.privileged.api.intent.extra.BINDER")?.binder ?: return null
        KaeruAccess.connect(b, context?.packageName ?: return null, own = extras.getBoolean("ryuheart"))
        return Bundle()
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}
