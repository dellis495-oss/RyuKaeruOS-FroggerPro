// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The live ADB shell: for RyuHeart's own terminal and, as `rish`, for every other terminal app.
package org.froggerpro.ryuheart

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Hands the access service to a shell started by a terminal app. Any app may ask: holding the
 * service gives nothing, it answers only to apps the user allowed.
 */
class AccessShellReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val asker = intent.getBundleExtra(DATA)?.getBinder(DATA) ?: return
        val helper = helper(ctx)
        val pending = goAsync()
        BridgeScope.launch {
            try {
                PhoneAccess.awaitRunning(4)
                val data = Parcel.obtain()
                try {
                    data.writeStrongBinder(ShizukuBridge.ownBinder())
                    data.writeString(helper)
                    asker.transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY)
                } catch (_: android.os.RemoteException) { // it has ended
                } finally {
                    data.recycle()
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "org.froggerpro.ryuheart.action.SHELL"
        const val DATA = "data"

        /** The terminal helper of `native-pty/`, or "" when this build has none. */
        private fun helper(ctx: Context): String =
            listOf(ctx.applicationInfo.nativeLibraryDir, "/system_ext/lib64")
                .map { File(it, "libryupty.so") }.firstOrNull { it.exists() }?.path.orEmpty()
    }
}

/**
 * Started by a terminal app through app_process, as that app's user:
 * `AccessShell <RyuHeart package> [arguments for sh]`.
 */
object AccessShell {
    private class Failed(message: String) : Exception(message)

    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            Looper.prepareMainLooper()
            shell(args.firstOrNull() ?: throw Failed("Usage: rish [-c command]"), args.drop(1))
        } catch (e: Failed) {
            System.err.println(e.message)
            1
        } catch (e: Throwable) {
            System.err.println("rish: ${e.message ?: e.javaClass.simpleName}")
            1
        }
        System.err.flush()
        exitProcess(code)
    }

    private fun shell(ryuheart: String, args: List<String>): Int {
        val (service, helper) = service(ryuheart)
        ask(service)
        val terminal = helper.isNotEmpty() && Os.isatty(FileDescriptor.`in`) && Os.isatty(FileDescriptor.out)
        val command = listOf("/system/bin/sh") + args
        return if (terminal) onTerminal(service, runnable(helper), command) else onPipes(service, command)
    }

    /** A file in /system/lib64 cannot be started by an app, but the linker can run it. */
    private fun runnable(helper: String) =
        if (helper.startsWith("/data/")) listOf(helper) else listOf("/system/bin/linker64", File(helper).canonicalPath)

    private fun service(ryuheart: String): Pair<IBinder, String> {
        val answered = CountDownLatch(1)
        var service: IBinder? = null
        var helper = ""
        val asker = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
                service = data.readStrongBinder()
                helper = data.readString().orEmpty()
                answered.countDown()
                return true
            }
        }
        AccessPlatform.broadcast(
            Intent(AccessShellReceiver.ACTION).setPackage(ryuheart).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                .putExtra(AccessShellReceiver.DATA, Bundle().apply { putBinder(AccessShellReceiver.DATA, asker) }),
        )
        if (!answered.await(10, TimeUnit.SECONDS)) throw Failed("RyuHeart did not answer. Open it once and try again.")
        return (service ?: throw Failed("App access is off. Turn it on in RyuHeart: Home > App access.")) to helper
    }

    private fun ask(service: IBinder) {
        val known = CountDownLatch(1)
        val answered = CountDownLatch(1)
        var allowed = false
        val app = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != ShizukuApi.APP_BIND && code != ShizukuApi.APP_PERMISSION_RESULT) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(ShizukuApi.APPLICATION)
                if (code == ShizukuApi.APP_PERMISSION_RESULT) data.readInt()
                val b = if (data.readInt() != 0) Bundle.CREATOR.createFromParcel(data) else Bundle()
                if (code == ShizukuApi.APP_BIND) {
                    allowed = b.getBoolean("shizuku:attach-reply-permission-granted")
                    known.countDown()
                } else {
                    allowed = b.getBoolean("shizuku:request-permission-reply-allowed")
                    answered.countDown()
                }
                return true
            }
        }
        appHeld = app
        val pkg = AccessPlatform.packagesOf(Process.myUid()).firstOrNull() ?: throw Failed("Only an app can use this.")
        call(service, ShizukuApi.SERVICE, ShizukuApi.ATTACH_APPLICATION, {
            writeStrongBinder(app)
            writeInt(1)
            Bundle().apply {
                putString("shizuku:attach-package-name", pkg)
                putInt("shizuku:attach-api-version", ShizukuApi.VERSION)
            }.writeToParcel(this, 0)
        }) {}
        if (!known.await(5, TimeUnit.SECONDS)) throw Failed("App access did not answer.")
        if (allowed) return
        System.err.println("Waiting for your answer in RyuHeart...")
        call(service, ShizukuApi.SERVICE, ShizukuApi.REQUEST_PERMISSION, { writeInt(1) }) {}
        if (!answered.await(2, TimeUnit.MINUTES)) throw Failed("There was no answer.")
        if (!allowed) throw Failed("Not allowed. You can change that in RyuHeart: Home > App access.")
    }

    @Suppress("unused") private var appHeld: Binder? = null // the service ends our shell when this goes

    private fun <T> call(target: IBinder, descriptor: String, code: Int, write: Parcel.() -> Unit = {}, read: Parcel.() -> T): T {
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

    private class Remote(service: IBinder, command: List<String>) {
        private val process = call(service, ShizukuApi.SERVICE, ShizukuApi.NEW_PROCESS, {
            writeStringArray(command.toTypedArray())
            writeStringArray(null)
            writeString("/")
        }) { readStrongBinder() } ?: throw Failed("The shell did not start.")

        private fun end(code: Int): ParcelFileDescriptor = call(process, ShizukuApi.PROCESS, code, {}) {
            if (readInt() != 0) ParcelFileDescriptor.CREATOR.createFromParcel(this) else null
        } ?: throw Failed("The shell did not start.")

        val input: OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(end(ShizukuApi.PROC_OUTPUT))
        val output: InputStream = ParcelFileDescriptor.AutoCloseInputStream(end(ShizukuApi.PROC_INPUT))
        fun errors(): InputStream = ParcelFileDescriptor.AutoCloseInputStream(end(ShizukuApi.PROC_ERROR))
        fun await(): Int = call(process, ShizukuApi.PROCESS, ShizukuApi.PROC_WAIT, {}) { readInt() }
    }

    private fun copy(from: InputStream, to: OutputStream, close: Boolean) {
        try {
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n)
            }
        } catch (_: java.io.IOException) { // one side has ended
        } finally {
            if (close) runCatching { to.close() }
        }
    }

    private fun onTerminal(service: IBinder, helper: List<String>, command: List<String>): Int {
        val remote = Remote(service, helper + listOf("host", System.getenv("TERM") ?: "xterm-256color") + command)
        val local = ProcessBuilder(helper + "tty")
            .redirectInput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            thread(isDaemon = true) { copy(local.inputStream, remote.input, close = true) }
            copy(remote.output, FileOutputStream(FileDescriptor.out), close = false)
            return remote.await()
        } finally {
            local.destroy() // gives the terminal its settings back
            local.waitFor()
        }
    }

    private fun onPipes(service: IBinder, command: List<String>): Int {
        val remote = Remote(service, command)
        thread(isDaemon = true) { copy(FileInputStream(FileDescriptor.`in`), remote.input, close = true) }
        val errors = thread { copy(remote.errors(), FileOutputStream(FileDescriptor.err), close = false) }
        copy(remote.output, FileOutputStream(FileDescriptor.out), close = false)
        errors.join()
        return remote.await()
    }
}
