// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// RyuHeart's access service: the shell user's rights for RyuHeart and for the apps the user allows.
// Speaks the Shizuku API, so apps made for Shizuku work with it. The protocol and the behaviour
// follow Shizuku and Shizuku-Next (Apache-2.0, RikkaApps and contributors); the code is our own.
package org.froggerpro.ryuheart

import android.annotation.SuppressLint
import android.app.Application
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Parcelable
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.system.Os
import android.system.OsConstants
import android.util.Log
import moe.shizuku.api.BinderContainer
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

private const val TAG = "RyuHeartAccess"

/**
 * Started through app_process, never inside the app:
 * - `start <package>`: replaces a running service with a new one and says whether it came up
 * - `serve <package>`: the service itself
 * - `service --token= --package= --class= --uid=`: hosts one user service of an allowed app
 */
object AccessMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val pkg = args.getOrNull(1).orEmpty()
        when (args.firstOrNull()) {
            "start" -> exitProcess(start(pkg))
            "serve" -> try {
                Looper.prepareMainLooper()
                AccessServer(pkg)
                Looper.loop()
            } catch (t: Throwable) {
                println("failed: ${t.javaClass.simpleName}: ${t.message}")
                Log.e(TAG, "The service stopped", t)
                exitProcess(1)
            }
            "service" -> hostUserService(args.drop(1))
            else -> {
                System.err.println("Usage: AccessMain start <package>")
                exitProcess(2)
            }
        }
    }

    private fun start(pkg: String): Int {
        val uid = Process.myUid()
        if (uid != 0 && uid != 2000) {
            println("Must run through adb shell or root.")
            return 2
        }
        val info = AccessPlatform.appInfo(pkg, 0)
        if (info == null) {
            println("$pkg is not installed.")
            return 2
        }
        stopOthers()
        val process = spawn(info.sourceDir, listOf("serve", pkg), quiet = false)
        val line = process.inputStream.bufferedReader().readLine()
        if (line == READY) {
            println("RyuHeart access is on.")
            return 0
        }
        println("RyuHeart access did not start. ${line.orEmpty()}")
        return 1
    }

    const val READY = "ready"

    private fun stopOthers() {
        val me = Process.myPid()
        val old = File("/proc").listFiles().orEmpty().mapNotNull { it.name.toIntOrNull() }.filter { pid ->
            pid != me && runCatching {
                File("/proc/$pid/cmdline").readText().substringBefore('\u0000') == AccessCommand.PROCESS_NAME
            }.getOrDefault(false)
        }
        if (old.isEmpty()) return
        old.forEach { runCatching { Os.kill(it, OsConstants.SIGTERM) } }
        Thread.sleep(300)
        old.forEach { runCatching { Os.kill(it, OsConstants.SIGKILL) } }
    }

    /** Runs this class again in its own session, so it outlives the shell that started it. */
    fun spawn(apk: String, args: List<String>, quiet: Boolean, name: String = AccessCommand.PROCESS_NAME, bits32: Boolean = false): java.lang.Process {
        val runner = if (bits32 && File("/system/bin/app_process32").exists()) "/system/bin/app_process32" else "/system/bin/app_process"
        val builder = ProcessBuilder(
            listOf("/system/bin/setsid", runner, "/system/bin", "--nice-name=$name", AccessCommand.MAIN) + args,
        )
        builder.environment()["CLASSPATH"] = apk
        builder.directory(File("/"))
        val nowhere = File("/dev/null")
        builder.redirectInput(nowhere).redirectError(nowhere)
        if (quiet) builder.redirectOutput(nowhere)
        return builder.start()
    }

    /** Loads the app's own class with the shell user's rights, in a process of its own. */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
    private fun hostUserService(args: List<String>) {
        fun arg(name: String) = args.firstOrNull { it.startsWith("--$name=") }?.substringAfter('=').orEmpty()
        Looper.prepareMainLooper()
        try {
            val pkg = arg("package")
            val thread = Class.forName("android.app.ActivityThread")
            val main = thread.getMethod("systemMain").invoke(null)
            val system = thread.getMethod("getSystemContext").invoke(main) as Context
            val context = Context::class.java.getMethod(
                "createPackageContextAsUser", String::class.java, Int::class.javaPrimitiveType, UserHandle::class.java,
            ).invoke(
                system, pkg, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY,
                UserHandle.getUserHandleForUid(arg("uid").toInt()),
            ) as Context
            val application = runCatching {
                val loaded = context.javaClass.getDeclaredField("mPackageInfo").apply { isAccessible = true }.get(context)!!
                val app = loaded.javaClass.getDeclaredMethod("makeApplication", Boolean::class.javaPrimitiveType, Instrumentation::class.java)
                    .apply { isAccessible = true }.invoke(loaded, true, null) as Application
                thread.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(main, app)
                app
            }.getOrNull()
            val loader = application?.classLoader ?: context.classLoader
            val cls = loader.loadClass(arg("class"))
            val service = try {
                cls.getConstructor(Context::class.java).newInstance(application ?: context)
            } catch (_: NoSuchMethodException) {
                cls.getConstructor().newInstance()
            } as IBinder
            var reply: Bundle? = null
            for (attempt in 1..5) {
                reply = AccessPlatform.deliver(arg("manager"), 0, "ryuUserService", service) { putString(ARG_TOKEN, arg("token")) }
                if (reply != null) break
                Thread.sleep(200)
            }
            reply?.classLoader = BinderContainer::class.java.classLoader
            @Suppress("DEPRECATION")
            val server = checkNotNull(reply?.getParcelable<BinderContainer>(ShizukuApi.EXTRA_BINDER)?.binder) { "no answer" }
            serverHeld = server
            server.linkToDeath({ exitProcess(0) }, 0)
        } catch (t: Throwable) {
            Log.w(TAG, "A user service did not start", t)
            exitProcess(1)
        }
        Looper.loop()
    }

    @Suppress("unused") private var serverHeld: IBinder? = null // a dropped proxy loses its death link
}

private const val ARG_TOKEN = "shizuku:user-service-arg-token"
private const val RETRY_MS = 60_000L
private const val PREFIX = "shizuku:user-service-arg-"

private class AccessClient(val uid: Int, val pid: Int, val pkg: String, val app: IBinder, val api: Int, @Volatile var allowed: Boolean) {
    fun answer(requestCode: Int, ok: Boolean) = oneway(app, ShizukuApi.APPLICATION, ShizukuApi.APP_PERMISSION_RESULT) {
        writeInt(requestCode)
        writeArgs(Bundle().apply { putBoolean("shizuku:request-permission-reply-allowed", ok) })
    }
}

/** An AIDL `in Bundle`: a marker, then the content. Parcel.writeBundle leaves the marker out. */
private fun Parcel.writeArgs(b: Bundle) {
    writeInt(1)
    b.writeToParcel(this, 0)
}

private fun Parcel.readArgs(): Bundle? = if (readInt() != 0) Bundle.CREATOR.createFromParcel(this) else null

private fun oneway(target: IBinder, descriptor: String, code: Int, write: Parcel.() -> Unit = {}) {
    val data = Parcel.obtain()
    try {
        data.writeInterfaceToken(descriptor)
        data.write()
        target.transact(code, data, null, IBinder.FLAG_ONEWAY)
    } catch (e: Exception) {
        Log.w(TAG, "An app did not take a call: ${e.javaClass.simpleName}")
    } finally {
        data.recycle()
    }
}

private class AccessServer(private val manager: String) : Binder() {
    private val work = HandlerThread("clients").apply { start() }.let { Handler(it.looper) }
    private val main = Handler(Looper.getMainLooper())
    private val clients = mutableListOf<AccessClient>()
    private val delivered = mutableSetOf<Int>()

    /** Handing over starts an app's process, so one that crashes at start would be woken without end. */
    private val failedAt = mutableMapOf<Int, Long>()

    /** Questions shown to the user: which app asked, so an answer cannot be made up. */
    private data class Question(val uid: Int, val pid: Int, val code: Int)
    private val questions = mutableSetOf<Question>()

    private val dir = File("/data/local/tmp/ryuheart-access")
    private val file = File(dir, "$manager.grants")
    private val grants: AccessGrants
    private val services = UserServices(manager) { apk }
    private var apk: String
    private val managerApp: Int
    private var watch: FileObserver? = null

    init {
        attachInterface(null, ShizukuApi.SERVICE)
        val info = checkNotNull(AccessPlatform.appInfo(manager, 0)) { "$manager is not installed" }
        apk = info.sourceDir
        managerApp = AccessPlatform.appOf(info.uid)
        dir.mkdirs()
        runCatching { Os.chmod(dir.path, 0b111_000_000) }
        grants = AccessGrants.parse(runCatching { file.readText() }.getOrDefault(""))
        watchApk()
        AccessPlatform.observeUids(
            started = { uid -> work.post { started(uid) } },
            gone = { uid -> work.post { delivered.remove(uid) } },
        )
        work.post {
            deliverToManager()
            for (user in AccessPlatform.userIds()) {
                for (p in AccessPlatform.installed(PackageManager.GET_PERMISSIONS, user)) {
                    val uid = p.applicationInfo?.uid ?: continue
                    if (AccessPlatform.isClient(p) && AccessPlatform.isRunning(p, user)) started(uid)
                }
            }
        }
        println(AccessMain.READY)
        System.out.flush()
        // Nobody reads our output from here on.
        runCatching {
            val nowhere = Os.open("/dev/null", OsConstants.O_RDWR, 0)
            Os.dup2(nowhere, 1)
            Os.dup2(nowhere, 2)
        }
    }

    // ---- Handing the service to apps -------------------------------------------------------

    private fun isManager(uid: Int) = AccessPlatform.appOf(uid) == managerApp

    private fun deliverToManager() {
        val ok = runCatching { AccessPlatform.deliver(manager, 0, "ryuAccess", this) }.getOrNull() != null
        if (!ok) Log.w(TAG, "RyuHeart did not take the service")
    }

    private fun started(uid: Int) {
        if (AccessPlatform.appOf(uid) < Process.FIRST_APPLICATION_UID) return
        failedAt[uid]?.let { if (SystemClock.elapsedRealtime() - it < RETRY_MS) return else failedAt.remove(uid) }
        if (!delivered.add(uid)) return
        if (isManager(uid)) return deliverToManager()
        val user = AccessPlatform.userOf(uid)
        for (pkg in AccessPlatform.packagesOf(uid)) {
            if (pkg == manager || !AccessPlatform.isClient(pkg, user)) continue
            val taken = runCatching { AccessPlatform.deliver(pkg, user, "sendBinder", this) { putBoolean("ryuheart", true) } }.getOrNull() != null
            if (!taken) {
                Log.w(TAG, "$pkg did not take the service")
                failedAt[uid] = SystemClock.elapsedRealtime()
            }
            return
        }
    }

    /** An update replaces the APK: carry on from the new one. A removal ends the service. */
    private fun watchApk() {
        @Suppress("DEPRECATION") // the File constructor is Android 10
        watch = object : FileObserver(apk, DELETE_SELF or MOVE_SELF or ATTRIB) {
            override fun onEvent(event: Int, path: String?) {
                main.removeCallbacks(recheck)
                main.postDelayed(recheck, 2000)
            }
        }.apply { startWatching() }
    }

    private val recheck = object : Runnable {
        private var missing = 0
        override fun run() {
            val info = AccessPlatform.appInfo(manager, 0)
            when {
                info == null && missing++ < 5 -> main.postDelayed(this, 2000) // between old and new
                info == null -> {
                    file.delete() // removed for good: its answers go too
                    exitProcess(0)
                }
                info.sourceDir != apk || !File(apk).exists() -> {
                    AccessMain.spawn(info.sourceDir, listOf("serve", manager), quiet = true)
                    exitProcess(0)
                }
                else -> missing = 0
            }
        }
    }

    // ---- Who may do what -------------------------------------------------------------------

    private fun client(uid: Int, pid: Int) = synchronized(clients) { clients.firstOrNull { it.uid == uid && it.pid == pid } }

    private fun enforceManager() {
        if (!isManager(getCallingUid())) throw SecurityException("Only RyuHeart may do this")
    }

    private fun enforceAllowed() {
        val uid = getCallingUid()
        if (uid == Process.myUid() || isManager(uid)) return
        if (client(uid, getCallingPid())?.allowed != true) throw SecurityException("Not allowed in RyuHeart")
    }

    private fun save() {
        val tmp = File(dir, "${file.name}.new")
        runCatching {
            tmp.writeText(grants.serialize())
            Os.chmod(tmp.path, 0b110_000_000)
            Os.rename(tmp.path, file.path)
        }.onFailure { Log.w(TAG, "The answer was not saved", it) }
    }

    private fun decide(uid: Int, allowed: Boolean?) {
        val certs = AccessPlatform.certificates(uid)
        synchronized(grants) {
            if (allowed == null) grants.forget(uid) else grants.set(uid, certs, allowed)
            save()
        }
        val running = synchronized(clients) { clients.filter { it.uid == uid }.onEach { it.allowed = allowed == true } }
        if (allowed == true) return
        for (pkg in certs.keys) services.removeAll(pkg)
        // What the app already holds stays usable until its process ends.
        for (pkg in running.map { it.pkg }.distinct()) AccessPlatform.forceStop(pkg, AccessPlatform.userOf(uid))
    }

    // ---- Calls -----------------------------------------------------------------------------

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code !in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
        data.enforceInterface(ShizukuApi.SERVICE)
        if (code == ShizukuApi.TRANSACT) {
            forward(data, reply, flags)
            return true
        }
        val out = reply ?: return code == ShizukuApi.EXIT // everything else has an answer
        when (code) {
            ShizukuApi.GET_VERSION -> answer(out) { writeInt(ShizukuApi.VERSION) }
            ShizukuApi.GET_UID -> answer(out) { writeInt(Process.myUid()) }
            ShizukuApi.CHECK_PERMISSION -> answer(out) {
                writeInt(AccessPlatform.checkPermission(data.readString().orEmpty(), Process.myPid(), Process.myUid()))
            }
            ShizukuApi.GET_SELINUX_CONTEXT -> answer(out) { writeString(selinux) }
            ShizukuApi.GET_PROPERTY -> answer(out) { writeString(AccessPlatform.property(data.readString().orEmpty(), data.readString())) }
            ShizukuApi.SET_PROPERTY -> answer(out) { AccessPlatform.setProperty(data.readString().orEmpty(), data.readString()) }
            ShizukuApi.NEW_PROCESS -> {
                enforceAllowed()
                val process = newProcess(data.createStringArray(), data.createStringArray(), data.readString())
                out.writeNoException()
                out.writeStrongBinder(process)
            }
            ShizukuApi.ADD_USER_SERVICE -> {
                enforceAllowed()
                val conn = checkNotNull(data.readStrongBinder())
                val args = checkNotNull(data.readArgs())
                val api = client(getCallingUid(), getCallingPid())?.api ?: ShizukuApi.VERSION
                val result = services.add(conn, args, getCallingUid(), api)
                out.writeNoException()
                out.writeInt(result)
            }
            ShizukuApi.REMOVE_USER_SERVICE -> {
                enforceAllowed()
                val conn = data.readStrongBinder()
                val result = services.remove(conn, checkNotNull(data.readArgs()), getCallingUid())
                out.writeNoException()
                out.writeInt(result)
            }
            ShizukuApi.ATTACH_APPLICATION -> {
                attach(checkNotNull(data.readStrongBinder()), checkNotNull(data.readArgs()))
                out.writeNoException()
            }
            ShizukuApi.ATTACH_APPLICATION_V12 -> {
                val app = checkNotNull(data.readStrongBinder())
                attach(app, Bundle().apply {
                    putString("shizuku:attach-package-name", data.readString())
                    putInt("shizuku:attach-api-version", -1)
                })
                out.writeNoException()
            }
            ShizukuApi.REQUEST_PERMISSION -> {
                ask(data.readInt())
                out.writeNoException()
            }
            ShizukuApi.CHECK_SELF_PERMISSION -> {
                val uid = getCallingUid()
                val ok = uid == Process.myUid() || isManager(uid) || attached().allowed
                out.writeNoException()
                out.writeInt(if (ok) 1 else 0)
            }
            ShizukuApi.SHOULD_SHOW_RATIONALE -> {
                val uid = getCallingUid()
                attached()
                val denied = synchronized(grants) { grants.decide(uid, AccessPlatform.certificates(uid)) } == false
                out.writeNoException()
                out.writeInt(if (denied) 1 else 0)
            }
            ShizukuApi.EXIT -> {
                enforceManager()
                out.writeNoException()
                main.postDelayed({ exitProcess(0) }, 100)
            }
            ShizukuApi.ATTACH_USER_SERVICE -> {
                enforceManager()
                val service = checkNotNull(data.readStrongBinder())
                services.attach(service, checkNotNull(data.readArgs()).getString(ARG_TOKEN).orEmpty())
                out.writeNoException()
            }
            ShizukuApi.RYU_PENDING -> {
                enforceManager()
                val q = Question(data.readInt(), data.readInt(), data.readInt())
                val pkg = if (synchronized(questions) { q in questions }) client(q.uid, q.pid)?.pkg else null
                out.writeNoException()
                out.writeString(pkg)
            }
            ShizukuApi.RYU_ANSWER -> {
                enforceManager()
                val q = Question(data.readInt(), data.readInt(), data.readInt())
                val allowed = data.readInt() != 0
                val remember = data.readInt() != 0
                if (synchronized(questions) { questions.remove(q) }) client(q.uid, q.pid)?.let { c ->
                    c.allowed = allowed
                    if (remember) {
                        synchronized(grants) {
                            grants.set(q.uid, AccessPlatform.certificates(q.uid), allowed)
                            save()
                        }
                        synchronized(clients) { clients.filter { it.uid == q.uid }.forEach { it.allowed = allowed } }
                    }
                    c.answer(q.code, allowed)
                }
                out.writeNoException()
            }
            ShizukuApi.RYU_APPS -> {
                enforceManager()
                val list = apps()
                out.writeNoException()
                out.writeArgs(list)
            }
            ShizukuApi.RYU_SET -> {
                enforceManager()
                val uid = data.readInt()
                val value = data.readInt()
                if (!isManager(uid) && AccessPlatform.appOf(uid) >= Process.FIRST_APPLICATION_UID) {
                    decide(uid, when (value) { 1 -> true; 2 -> false; else -> null })
                }
                out.writeNoException()
            }
            else -> return super.onTransact(code, data, reply, flags)
        }
        return true
    }

    private val selinux by lazy { runCatching { File("/proc/self/attr/current").readText().trim('\u0000', '\n') }.getOrDefault("") }

    private inline fun answer(out: Parcel, write: Parcel.() -> Unit) {
        enforceAllowed()
        // Compute first: an exception must not land behind a "no exception" marker.
        val p = Parcel.obtain()
        try {
            p.write()
            out.writeNoException()
            out.appendFrom(p, 0, p.dataSize())
        } finally {
            p.recycle()
        }
    }

    private fun attached(): AccessClient =
        client(getCallingUid(), getCallingPid()) ?: throw IllegalStateException("Not attached")

    /** Passes one call of an allowed app on to a system service, with this process as the caller. */
    private fun forward(data: Parcel, reply: Parcel?, flags: Int) {
        enforceAllowed()
        val target = checkNotNull(data.readStrongBinder())
        val code = data.readInt()
        val c = client(getCallingUid(), getCallingPid())
        val api = c?.api ?: if (isManager(getCallingUid())) ShizukuApi.VERSION else -1
        val targetFlags = if (api >= 13) data.readInt() else flags
        val copy = Parcel.obtain()
        val identity = clearCallingIdentity()
        try {
            copy.appendFrom(data, data.dataPosition(), data.dataAvail())
            target.transact(code, copy, reply, targetFlags)
        } finally {
            restoreCallingIdentity(identity)
            copy.recycle()
        }
    }

    private fun attach(app: IBinder, args: Bundle) {
        val uid = getCallingUid()
        val pid = getCallingPid()
        val pkg = args.getString("shizuku:attach-package-name").orEmpty()
        val api = args.getInt("shizuku:attach-api-version", -1)
        val certs = AccessPlatform.certificates(uid)
        if (pkg !in certs) throw SecurityException("The package does not belong to the caller")
        val allowed = isManager(uid) || synchronized(grants) { grants.decide(uid, certs) } == true
        synchronized(clients) {
            if (clients.none { it.uid == uid && it.pid == pid }) {
                val c = AccessClient(uid, pid, pkg, app, api, allowed)
                clients += c
                app.linkToDeath({
                    synchronized(clients) { clients.remove(c) }
                    synchronized(questions) { questions.removeAll { it.uid == uid && it.pid == pid } }
                }, 0)
            }
        }
        val now = client(uid, pid)?.allowed ?: allowed
        oneway(app, ShizukuApi.APPLICATION, ShizukuApi.APP_BIND) {
            writeArgs(Bundle().apply {
                putInt("shizuku:attach-reply-uid", Process.myUid())
                // Clients of API 12.2 say nothing about their version and misread a server of 13.
                putInt("shizuku:attach-reply-version", if (api == -1) 12 else ShizukuApi.VERSION)
                putInt("shizuku:attach-reply-patch-version", ShizukuApi.PATCH)
                putString("shizuku:attach-reply-secontext", selinux)
                putBoolean("shizuku:attach-reply-permission-granted", now)
                putBoolean("shizuku:attach-reply-should-show-request-permission-rationale", false)
            })
        }
    }

    private fun ask(requestCode: Int) {
        val uid = getCallingUid()
        if (uid == Process.myUid() || isManager(uid)) return
        val c = attached()
        if (c.allowed) return c.answer(requestCode, true)
        if (synchronized(grants) { grants.decide(uid, AccessPlatform.certificates(uid)) } == false) return c.answer(requestCode, false)
        val q = Question(uid, c.pid, requestCode)
        synchronized(questions) {
            if (questions.any { it.uid == uid }) questions.removeAll { it.uid == uid }
            questions += q
        }
        work.post {
            deliverToManager() // also starts RyuHeart when it is not running
            val sent = runCatching {
                ProcessBuilder(
                    "/system/bin/am", "start", "--user", "0", "-n", "$manager/org.froggerpro.ryuheart.AccessRequestActivity",
                    "--ei", "uid", "$uid", "--ei", "pid", "${q.pid}", "--ei", "code", "$requestCode",
                ).redirectErrorStream(true).redirectOutput(File("/dev/null")).start().waitFor()
            }.getOrDefault(-1)
            if (sent != 0) {
                synchronized(questions) { questions.remove(q) }
                c.answer(requestCode, false)
            }
        }
    }

    /** Every app that can ask for access, in all profiles. */
    private fun apps(): Bundle {
        val names = ArrayList<String>()
        val uids = ArrayList<Int>()
        val states = ArrayList<Int>()
        val running = synchronized(clients) { clients.map { it.uid to it.allowed } }
        for (user in AccessPlatform.userIds()) for (p in AccessPlatform.installed(PackageManager.GET_PERMISSIONS, user)) {
            val uid = p.applicationInfo?.uid ?: continue
            if (!AccessPlatform.isClient(p) || isManager(uid)) continue
            names += p.packageName
            uids += uid
            states += when (synchronized(grants) { grants.decide(uid, AccessPlatform.certificates(uid)) }) {
                true -> 1
                false -> 2
                null -> if (running.any { it.first == uid && it.second }) 3 else 0 // 3: this time only
            }
        }
        // Apps that came through `rish`: they do not say in advance that they may ask.
        val answered = synchronized(grants) { grants.uids }
        for (uid in answered + running.filter { it.second }.map { it.first }) {
            if (uid in uids || isManager(uid) || AccessPlatform.appOf(uid) < Process.FIRST_APPLICATION_UID) continue
            val certs = AccessPlatform.certificates(uid)
            names += certs.keys.firstOrNull() ?: continue
            uids += uid
            states += when (synchronized(grants) { grants.decide(uid, certs) }) {
                true -> 1
                false -> 2
                null -> if (running.any { it.first == uid && it.second }) 3 else 0
            }
        }
        return Bundle().apply {
            putStringArrayList("names", names)
            putIntArray("uids", uids.toIntArray())
            putIntArray("states", states.toIntArray())
        }
    }

    private fun newProcess(cmd: Array<String>?, env: Array<String>?, dir: String?): IBinder {
        val process = try {
            Runtime.getRuntime().exec(cmd, env, dir?.let(::File))
        } catch (e: java.io.IOException) {
            throw IllegalStateException(e.message)
        }
        return RemoteProcess(process, client(getCallingUid(), getCallingPid())?.app)
    }
}

/** One running command, as the app that started it sees it. It ends when the app does. */
private class RemoteProcess(private val process: java.lang.Process, owner: IBinder?) : Binder() {
    init {
        attachInterface(null, ShizukuApi.PROCESS)
        runCatching { owner?.linkToDeath({ process.destroy() }, 0) }
    }

    private val output by lazy { pipe { write, read -> copy(read, process.outputStream); write } }
    private val input by lazy { pipe { write, read -> copy(process.inputStream, write); read } }
    private val error by lazy { pipe { write, read -> copy(process.errorStream, write); read } }

    private inline fun pipe(use: (ParcelFileDescriptor, ParcelFileDescriptor) -> ParcelFileDescriptor): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createPipe()
        return use(write, read)
    }

    private fun copy(from: ParcelFileDescriptor, to: OutputStream) =
        copy(ParcelFileDescriptor.AutoCloseInputStream(from), to)

    private fun copy(from: InputStream, to: ParcelFileDescriptor) =
        copy(from, ParcelFileDescriptor.AutoCloseOutputStream(to))

    private fun copy(from: InputStream, to: OutputStream) {
        Thread {
            runCatching {
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    to.write(buffer, 0, n)
                    to.flush()
                }
            }
            runCatching { to.close() }
            runCatching { from.close() }
        }.apply { isDaemon = true; start() }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code !in ShizukuApi.PROC_OUTPUT..ShizukuApi.PROC_WAIT_TIMEOUT) return super.onTransact(code, data, reply, flags)
        data.enforceInterface(ShizukuApi.PROCESS)
        val out = reply ?: return true
        fun hand(pfd: ParcelFileDescriptor) {
            out.writeNoException()
            out.writeInt(1)
            pfd.writeToParcel(out, Parcelable.PARCELABLE_WRITE_RETURN_VALUE) // closes our copy
        }
        fun number(n: Int) {
            out.writeNoException()
            out.writeInt(n)
        }
        when (code) {
            ShizukuApi.PROC_OUTPUT -> hand(output)
            ShizukuApi.PROC_INPUT -> hand(input)
            ShizukuApi.PROC_ERROR -> hand(error)
            ShizukuApi.PROC_WAIT -> number(process.waitFor())
            ShizukuApi.PROC_EXIT_VALUE -> number(process.exitValue()) // IllegalThreadStateException is an IllegalArgumentException: passed on
            ShizukuApi.PROC_DESTROY -> {
                process.destroy()
                out.writeNoException()
            }
            ShizukuApi.PROC_ALIVE -> number(if (process.isAlive) 1 else 0)
            ShizukuApi.PROC_WAIT_TIMEOUT -> {
                val time = data.readLong()
                number(if (process.waitFor(time, TimeUnit.valueOf(data.readString().orEmpty()))) 1 else 0)
            }
        }
        return true
    }
}

/** The "user services" of the Shizuku API: an app's own class, run with the shell user's rights. */
private class UserServices(private val manager: String, private val apk: () -> String) {
    private class Record(val key: String, val pkg: String, val version: Int, var daemon: Boolean) {
        val token: String = UUID.randomUUID().toString()
        val connections = mutableSetOf<IBinder>()
        var service: IBinder? = null
        var starting = true
    }

    private val records = mutableMapOf<String, Record>()
    private val starter = Executors.newSingleThreadExecutor()
    private val timer = Handler(Looper.getMainLooper())

    private fun component(args: Bundle, uid: Int): ComponentName {
        @Suppress("DEPRECATION")
        val c = checkNotNull(args.getParcelable<ComponentName>("${PREFIX}component")) { "component is null" }
        if (c.packageName !in AccessPlatform.packagesOf(uid)) throw SecurityException("The class is not the caller's")
        return c
    }

    private fun key(c: ComponentName, args: Bundle, uid: Int) =
        "${AccessPlatform.userOf(uid)}/${c.packageName}:${args.getString("${PREFIX}tag") ?: c.className}"

    @Synchronized
    fun add(conn: IBinder, args: Bundle, uid: Int, api: Int): Int {
        val c = component(args, uid)
        val key = key(c, args, uid)
        val version = args.getInt("${PREFIX}version-code", 1)
        val daemon = args.getBoolean("${PREFIX}daemon", true)
        var r = records[key]
        val alive = r?.service?.pingBinder() == true
        if (args.getBoolean("${PREFIX}no-create", false)) {
            if (r != null && alive) {
                connect(r, conn)
                return if (api >= 13) r.version else 0
            }
            return if (api >= 13) -1 else 1
        }
        if (r != null && (r.version != version || (!alive && !r.starting))) {
            drop(r)
            r = null
        }
        if (r != null) {
            r.daemon = daemon
            connect(r, conn)
            return 0
        }
        val made = Record(key, c.packageName, version, daemon)
        records[key] = made
        connect(made, conn)
        val suffix = args.getString("${PREFIX}process-name").orEmpty()
        starter.execute {
            runCatching {
                AccessMain.spawn(
                    apk(),
                    listOf("service", "--manager=$manager", "--token=${made.token}", "--package=${c.packageName}", "--class=${c.className}", "--uid=$uid"),
                    quiet = true, name = "${c.packageName}:$suffix",
                    bits32 = args.getBoolean("${PREFIX}use-32-bit-app-process", false),
                )
            }.onFailure { Log.w(TAG, "A user service did not start", it) }
        }
        timer.postDelayed({ synchronized(this) { if (made.starting) drop(made) } }, 30_000)
        return 0
    }

    private fun connect(r: Record, conn: IBinder) {
        if (r.connections.add(conn)) {
            runCatching {
                conn.linkToDeath({
                    synchronized(this) {
                        r.connections.remove(conn)
                        if (!r.daemon && r.connections.isEmpty()) drop(r)
                    }
                }, 0)
            }
        }
        r.service?.let { s -> oneway(conn, ShizukuApi.CONNECTION, ShizukuApi.CONN_CONNECTED) { writeStrongBinder(s) } }
    }

    @Synchronized
    fun attach(service: IBinder, token: String) {
        val r = records.values.firstOrNull { it.token == token && it.starting }
        if (r == null) return destroy(service) // given up on meanwhile
        r.starting = false
        r.service = service
        runCatching { service.linkToDeath({ synchronized(this) { drop(r) } }, 0) }
        for (c in r.connections) oneway(c, ShizukuApi.CONNECTION, ShizukuApi.CONN_CONNECTED) { writeStrongBinder(service) }
    }

    @Synchronized
    fun remove(conn: IBinder?, args: Bundle, uid: Int): Int {
        val r = records[key(component(args, uid), args, uid)] ?: return 1
        if (args.getBoolean("shizuku:user-service-remove", true)) drop(r) else r.connections.remove(conn)
        return 0
    }

    @Synchronized
    fun removeAll(pkg: String) = records.values.filter { it.pkg == pkg }.forEach(::drop)

    private fun drop(r: Record) {
        if (!records.remove(r.key, r)) return
        r.starting = false
        r.service?.let(::destroy)
        for (c in r.connections) oneway(c, ShizukuApi.CONNECTION, ShizukuApi.CONN_DIED)
        r.connections.clear()
    }

    private fun destroy(service: IBinder) {
        if (!service.pingBinder()) return
        val descriptor = runCatching { service.interfaceDescriptor }.getOrNull().orEmpty()
        oneway(service, descriptor, ShizukuApi.USER_SERVICE_DESTROY)
    }
}
