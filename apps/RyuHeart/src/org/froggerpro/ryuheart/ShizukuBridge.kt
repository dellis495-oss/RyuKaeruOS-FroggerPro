// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Direct Binder client for Shizuku v13 (moe.shizuku.server.IShizukuService) with zero
// external AAR/Maven dependencies. Enables non-root ADB-level (uid=2000) shell commands
// and userspace PRoot Linux chroots on unrooted Android devices.
package org.froggerpro.ryuheart

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.api.BinderContainer
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.TimeUnit

enum class ShizukuState { NOT_INSTALLED, STOPPED, NEED_PERMISSION, READY }

data class ShizukuStatus(
    val state: ShizukuState,
    val uid: Int = -1,
    val version: Int = -1,
    val seContext: String = "",
)

object ShizukuBridge {
    const val MANAGER_PKG = "moe.shizuku.privileged.api"
    const val USB_ADB_START_CMD = "adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh"
    const val PROOT_ROOT = "/data/local/tmp/kaeru-proot"

    private const val SERVICE_DESC = "moe.shizuku.server.IShizukuService"
    private const val PROCESS_DESC = "moe.shizuku.server.IRemoteProcess"
    private const val APP_DESC = "moe.shizuku.server.IShizukuApplication"

    // Exact AIDL transaction codes (IBinder.FIRST_CALL_TRANSACTION + explicit AIDL id).
    private const val TX_GET_VERSION = IBinder.FIRST_CALL_TRANSACTION + 2
    private const val TX_GET_UID = IBinder.FIRST_CALL_TRANSACTION + 3
    private const val TX_NEW_PROCESS = IBinder.FIRST_CALL_TRANSACTION + 7
    private const val TX_GET_SELINUX_CONTEXT = IBinder.FIRST_CALL_TRANSACTION + 8
    private const val TX_REQUEST_PERMISSION = IBinder.FIRST_CALL_TRANSACTION + 14
    private const val TX_CHECK_SELF_PERMISSION = IBinder.FIRST_CALL_TRANSACTION + 15
    private const val TX_ATTACH_APPLICATION = IBinder.FIRST_CALL_TRANSACTION + 17

    private const val TX_APP_BIND = IBinder.FIRST_CALL_TRANSACTION + 1
    private const val TX_APP_PERM_RESULT = IBinder.FIRST_CALL_TRANSACTION + 2

    private const val TX_PROC_OUTPUT = IBinder.FIRST_CALL_TRANSACTION + 0
    private const val TX_PROC_INPUT = IBinder.FIRST_CALL_TRANSACTION + 1
    private const val TX_PROC_ERROR = IBinder.FIRST_CALL_TRANSACTION + 2
    private const val TX_PROC_WAIT_FOR = IBinder.FIRST_CALL_TRANSACTION + 3
    private const val TX_PROC_DESTROY = IBinder.FIRST_CALL_TRANSACTION + 5
    private const val TX_PROC_WAIT_TIMEOUT = IBinder.FIRST_CALL_TRANSACTION + 7

    @Volatile private var binder: IBinder? = null
    @Volatile private var serverVersion: Int = -1
    @Volatile private var serverUid: Int = -1
    @Volatile private var serverSeContext: String = ""
    @Volatile private var permissionGranted: Boolean = false

    /** Incremented on the main thread whenever Shizuku binder or permission state changes. */
    val revision = mutableStateOf(0)

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun bumpRevision() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            revision.value++
        } else {
            mainHandler.post { revision.value++ }
        }
    }

    fun refresh() = bumpRevision()

    private val appCallback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            return when (code) {
                TX_APP_BIND -> {
                    data.enforceInterface(APP_DESC)
                    if (data.readInt() != 0) {
                        val b = Bundle.CREATOR.createFromParcel(data)
                        serverVersion = b.getInt("shizuku:attach-reply-version", serverVersion)
                        serverUid = b.getInt("shizuku:attach-reply-uid", serverUid)
                        serverSeContext = b.getString("shizuku:attach-reply-secontext").orEmpty()
                        permissionGranted = b.getBoolean("shizuku:attach-reply-permission-granted", false)
                    }
                    bumpRevision()
                    true
                }
                TX_APP_PERM_RESULT -> {
                    data.enforceInterface(APP_DESC)
                    data.readInt() // requestCode
                    if (data.readInt() != 0) {
                        val b = Bundle.CREATOR.createFromParcel(data)
                        permissionGranted = b.getBoolean("shizuku:request-permission-reply-allowed", false)
                    }
                    bumpRevision()
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }

    internal fun onBinderReceived(newBinder: IBinder, packageName: String) {
        binder = newBinder
        runCatching {
            newBinder.linkToDeath({
                binder = null
                permissionGranted = false
                bumpRevision()
            }, 0)
        }
        runCatching { attachApplicationV13(newBinder, packageName) }
        bumpRevision()
    }

    internal fun currentBinder(): IBinder? = binder?.takeIf { it.pingBinder() }

    private fun attachApplicationV13(b: IBinder, packageName: String) {
        val args = Bundle().apply {
            putInt("shizuku:attach-api-version", 13)
            putString("shizuku:attach-package-name", packageName)
        }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE_DESC)
            data.writeStrongBinder(appCallback)
            data.writeInt(1)
            args.writeToParcel(data, 0)
            b.transact(TX_ATTACH_APPLICATION, data, reply, 0)
            reply.readException()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun isManagerInstalled(ctx: Context): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(MANAGER_PKG, 0)
        true
    }.getOrDefault(false)

    /** Fast snapshot from cached volatile fields (no synchronous Binder IPC during composition). */
    fun cachedStatus(ctx: Context): ShizukuStatus {
        if (binder == null) {
            return if (isManagerInstalled(ctx)) ShizukuStatus(ShizukuState.STOPPED)
            else ShizukuStatus(ShizukuState.NOT_INSTALLED)
        }
        return ShizukuStatus(
            state = if (permissionGranted) ShizukuState.READY else ShizukuState.NEED_PERMISSION,
            uid = serverUid,
            version = serverVersion,
            seContext = serverSeContext,
        )
    }

    /** Query live Shizuku binder state off the main thread. */
    suspend fun statusAsync(ctx: Context): ShizukuStatus = withContext(Dispatchers.IO) { status(ctx) }

    fun status(ctx: Context): ShizukuStatus {
        val b = currentBinder()
        if (b == null) {
            return if (isManagerInstalled(ctx)) ShizukuStatus(ShizukuState.STOPPED)
            else ShizukuStatus(ShizukuState.NOT_INSTALLED)
        }
        val ver = if (serverVersion >= 0) serverVersion else queryInt(b, TX_GET_VERSION)
        val uid = if (serverUid >= 0) serverUid else queryInt(b, TX_GET_UID)
        val se = serverSeContext.ifBlank { queryString(b, TX_GET_SELINUX_CONTEXT) }
        val granted = permissionGranted || querySelfPermission(b)
        permissionGranted = granted
        return ShizukuStatus(
            state = if (granted) ShizukuState.READY else ShizukuState.NEED_PERMISSION,
            uid = uid,
            version = ver,
            seContext = se,
        )
    }

    fun requestPermission(requestCode: Int = 1001): Boolean {
        val b = currentBinder() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SERVICE_DESC)
            data.writeInt(requestCode)
            b.transact(TX_REQUEST_PERMISSION, data, reply, 0)
            reply.readException()
            true
        } catch (_: Throwable) {
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun openManager(ctx: Context) {
        val launch = ctx.packageManager.getLaunchIntentForPackage(MANAGER_PKG)
        val intent = launch ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RikkaApps/Shizuku/releases"))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }
    }

    /** Execute a shell command inside Shizuku's privileged shell process (uid=2000 or 0). */
    suspend fun run(cmd: String, timeoutSec: Long = 180): Root.Result = withContext(Dispatchers.IO) {
        val b = currentBinder() ?: return@withContext Root.Result(127, "", "Shizuku binder not connected")
        val procBinder = newProcess(b, arrayOf("/system/bin/sh", "-c", cmd))
            ?: return@withContext Root.Result(127, "", "Shizuku newProcess failed (is permission granted?)")
        try {
            val stdinPfd = queryPfd(procBinder, TX_PROC_OUTPUT)
            val stdoutPfd = queryPfd(procBinder, TX_PROC_INPUT)
            val stderrPfd = queryPfd(procBinder, TX_PROC_ERROR)
            runCatching { stdinPfd?.close() }

            coroutineScope {
                val outJob = async {
                    stdoutPfd?.use { pfd -> FileInputStream(pfd.fileDescriptor).bufferedReader().readText() }.orEmpty()
                }
                val errJob = async {
                    stderrPfd?.use { pfd -> FileInputStream(pfd.fileDescriptor).bufferedReader().readText() }.orEmpty()
                }
                val finished = waitTimeout(procBinder, timeoutSec)
                val code = if (finished) {
                    queryInt(procBinder, TX_PROC_WAIT_FOR, PROCESS_DESC)
                } else {
                    transactVoid(procBinder, TX_PROC_DESTROY, PROCESS_DESC)
                    124
                }
                // A background child holding the pipes would block the readers forever.
                val o = withTimeoutOrNull(3000L) { outJob.await() }
                val e = withTimeoutOrNull(3000L) { errJob.await() }
                if (o == null || e == null) {
                    runCatching { stdoutPfd?.close() }
                    runCatching { stderrPfd?.close() }
                }
                val outText = o ?: runCatching { outJob.await() }.getOrDefault("")
                val errText = (e ?: runCatching { errJob.await() }.getOrDefault("")) + if (!finished) "\n(timed out)" else ""
                Root.Result(code, outText, errText)
            }
        } catch (t: Throwable) {
            Root.Result(127, "", t.message ?: t.toString())
        }
    }

    /** List non-root PRoot chroot directories under /data/local/tmp/kaeru-proot via Shizuku. */
    suspend fun listProotChroots(): Map<Chroot, String> {
        val res = run(
            "for c in blackarch kali alpine; do " +
                "d=$PROOT_ROOT/\$c; " +
                "if [ -d \"\$d/etc\" ]; then " +
                "  sz=\$(du -sh \"\$d\" 2>/dev/null | awk '{print \$1}'); " +
                "  echo \"\$c=\$sz\"; " +
                "fi; done",
            20,
        )
        if (!res.ok) return emptyMap()
        val out = linkedMapOf<Chroot, String>()
        for (line in res.out.lines()) {
            val idx = line.indexOf('=')
            if (idx <= 0) continue
            val id = line.substring(0, idx).trim()
            val c = Chroot.values().firstOrNull { it.id == id } ?: continue
            out[c] = line.substring(idx + 1).trim().ifBlank { "installed" }
        }
        return out
    }

    /**
     * Download and checksum-verify minimal Alpine (~4 MB), Kali Minimal (~120 MB), or Arch/BlackArch
     * (~790 MB) rootfs tarball over HTTPS, then re-verify SHA-256 and extract into
     * /data/local/tmp/kaeru-proot/<distro> via Shizuku (zero root!).
     */
    suspend fun bootstrapProotChroot(
        ctx: Context,
        chroot: Chroot,
        onProgress: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        var localFile: File? = null
        var sumFile: File? = null
        var handoff: File? = null
        try {
            if (currentBinder() == null) {
                return@withContext Result.failure(IllegalStateException("Shizuku is not connected"))
            }
            val stageDir = File(ctx.cacheDir, "proot-dl").apply { mkdirs() }
            val fname: String
            val url: String
            val isXz: Boolean
            val expectedHash: String
            val hashAlgo: String

            when (chroot) {
                Chroot.PARROT -> return@withContext Result.failure(IllegalStateException("Install Parrot under Linux > Environments (no Shizuku required)"))
                Chroot.ALPINE -> {
                    fname = "alpine-minirootfs-${StandaloneBootstrap.ALPINE_VER}-aarch64.tar.gz"
                    url = StandaloneBootstrap.ALPINE_URL
                    isXz = false
                    hashAlgo = "SHA-256"
                    sumFile = File(stageDir, "$fname.sha256")
                    onProgress("Downloading Alpine ${StandaloneBootstrap.ALPINE_VER} SHA-256…")
                    StandaloneBootstrap.downloadPublic("$url.sha256", sumFile)
                    expectedHash = sumFile.readText().trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
                        ?: return@withContext Result.failure(IllegalStateException("Invalid Alpine SHA-256 file"))
                }
                Chroot.KALI -> {
                    fname = StandaloneBootstrap.KALI_MINIMAL_NAME
                    url = StandaloneBootstrap.KALI_MINIMAL_URL
                    isXz = true
                    hashAlgo = "SHA-256"
                    sumFile = File(stageDir, "kali-SHA256SUMS")
                    onProgress("Downloading Kali NetHunter SHA256SUMS…")
                    StandaloneBootstrap.downloadPublic(StandaloneBootstrap.KALI_SHA256_URL, sumFile)
                    expectedHash = sumFile.readLines().map { it.trim() }
                        .firstOrNull { it.endsWith(" $fname") || it.endsWith("*$fname") }
                        ?.split(Regex("\\s+"))?.firstOrNull()?.lowercase()
                        ?: return@withContext Result.failure(IllegalStateException("Could not find $fname in SHA256SUMS"))
                }
                Chroot.BLACKARCH -> {
                    fname = StandaloneBootstrap.ARCH_TARBALL_NAME
                    isXz = false
                    hashAlgo = "MD5"
                    sumFile = File(stageDir, "$fname.md5")
                    onProgress("Downloading Arch Linux ARM MD5…")
                    url = try {
                        StandaloneBootstrap.downloadPublic("${StandaloneBootstrap.ARCH_URL_HTTPS}.md5", sumFile)
                        StandaloneBootstrap.ARCH_URL_HTTPS
                    } catch (_: Throwable) {
                        StandaloneBootstrap.downloadPublic("${StandaloneBootstrap.ARCH_URL_FALLBACK}.md5", sumFile)
                        StandaloneBootstrap.ARCH_URL_FALLBACK
                    }
                    expectedHash = sumFile.readText().trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
                        ?: return@withContext Result.failure(IllegalStateException("Invalid Arch MD5 file"))
                }
            }

            localFile = File(stageDir, fname)
            StandaloneBootstrap.downloadPublic(url, localFile) { got, total ->
                onProgress(StandaloneBootstrap.formatProgress("Downloading ${chroot.label} (non-root)", got, total))
            }

            onProgress("Verifying $hashAlgo…")
            val actualHash = StandaloneBootstrap.digestPublic(localFile, hashAlgo)
            if (actualHash != expectedHash) {
                return@withContext Result.failure(
                    IllegalStateException("$hashAlgo mismatch (expected $expectedHash, got $actualHash)")
                )
            }
            // Compute SHA-256 of the verified archive so Shizuku re-checks integrity after handoff (prevents TOCTOU).
            val handoffSha256 = if (hashAlgo == "SHA-256") actualHash else StandaloneBootstrap.digestPublic(localFile, "SHA-256")

            // Stage verified archive in app-specific external files dir so Shizuku uid=2000 can read it,
            // then re-verify SHA-256 inside Shizuku before extracting and delete immediately in finally.
            onProgress("Extracting ${chroot.label} into $PROOT_ROOT/${chroot.id} via Shizuku…")
            val pubDir = ctx.getExternalFilesDir(null) ?: ctx.cacheDir
            handoff = File(pubDir, fname)
            localFile.copyTo(handoff, overwrite = true)
            localFile.delete()

            val dst = "$PROOT_ROOT/${chroot.id}"
            val qHandoff = Root.q(handoff.absolutePath)
            val verifyInShell =
                "got=\$(sha256sum $qHandoff 2>/dev/null | awk '{print \$1}'); " +
                    "[ \"\$got\" = ${Root.q(handoffSha256)} ] || { echo 'ERROR: staged archive SHA-256 mismatch'; exit 1; }"
            val extractCmd = if (isXz) {
                "mkdir -p $PROOT_ROOT && rm -rf $dst && mkdir -p $dst && " +
                    "(command -v xz >/dev/null && xz -dc $qHandoff || /vendor/bin/xz -dc $qHandoff) | " +
                    "tar -xf - -C $PROOT_ROOT && " +
                    "([ -d $PROOT_ROOT/kali-arm64 ] && rm -rf $dst && mv $PROOT_ROOT/kali-arm64 $dst || true)"
            } else {
                "mkdir -p $dst && tar -xzf $qHandoff -C $dst"
            }
            val dnsConf = ProotRuntime.activeDnsConf(ctx)
            val exRes = run(
                "$verifyInShell && $extractCmd && printf '%s' ${Root.q(dnsConf)} > $dst/etc/resolv.conf && du -sh $dst",
                600,
            )
            if (!exRes.ok) {
                return@withContext Result.failure(IllegalStateException(exRes.err.ifBlank { exRes.out }.takeLast(300)))
            }
            Result.success("Non-root ${chroot.label} rootfs ready at $dst (${exRes.out.trim().lines().lastOrNull().orEmpty()})")
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { localFile?.delete() }
            runCatching { sumFile?.delete() }
            runCatching { handoff?.delete() }
        }
    }

    private fun queryInt(b: IBinder, tx: Int, desc: String = SERVICE_DESC): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(desc)
            b.transact(tx, data, reply, 0)
            reply.readException()
            reply.readInt()
        } catch (_: Throwable) {
            -1
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun queryString(b: IBinder, tx: Int): String {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SERVICE_DESC)
            b.transact(tx, data, reply, 0)
            reply.readException()
            reply.readString().orEmpty()
        } catch (_: Throwable) {
            ""
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun querySelfPermission(b: IBinder): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SERVICE_DESC)
            b.transact(TX_CHECK_SELF_PERMISSION, data, reply, 0)
            reply.readException()
            reply.readInt() != 0
        } catch (_: Throwable) {
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun newProcess(b: IBinder, cmd: Array<String>): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SERVICE_DESC)
            data.writeStringArray(cmd)
            data.writeStringArray(null)
            data.writeString(null)
            b.transact(TX_NEW_PROCESS, data, reply, 0)
            reply.readException()
            reply.readStrongBinder()
        } catch (_: Throwable) {
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun queryPfd(proc: IBinder, tx: Int): ParcelFileDescriptor? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PROCESS_DESC)
            proc.transact(tx, data, reply, 0)
            reply.readException()
            if (reply.readInt() != 0) ParcelFileDescriptor.CREATOR.createFromParcel(reply) else null
        } catch (_: Throwable) {
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun waitTimeout(proc: IBinder, timeoutSec: Long): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PROCESS_DESC)
            data.writeLong(timeoutSec)
            data.writeString(TimeUnit.SECONDS.name)
            proc.transact(TX_PROC_WAIT_TIMEOUT, data, reply, 0)
            reply.readException()
            reply.readInt() != 0
        } catch (_: Throwable) {
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun transactVoid(b: IBinder, tx: Int, desc: String) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(desc)
            b.transact(tx, data, reply, 0)
            reply.readException()
        } catch (e: RemoteException) {
            Log.w("RyuHeart", "Shizuku call $tx failed: ${e.javaClass.simpleName}")
        } catch (e: RuntimeException) {
            // Parcel.readException rethrows the server's exception. Its message is not logged.
            Log.w("RyuHeart", "Shizuku call $tx was refused: ${e.javaClass.simpleName}")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}

/** Exported ContentProvider that receives the live IShizukuService binder from Shizuku server. */
class ShizukuReceiverProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (extras == null) return null
        extras.classLoader = BinderContainer::class.java.classLoader
        return when (method) {
            "sendBinder" -> {
                @Suppress("DEPRECATION")
                val container = extras.getParcelable<BinderContainer>("moe.shizuku.privileged.api.intent.extra.BINDER")
                val pkg = context?.packageName ?: "org.froggerpro.ryuheart"
                container?.binder?.let { ShizukuBridge.onBinderReceived(it, pkg) }
                Bundle()
            }
            "getBinder" -> {
                val b = ShizukuBridge.currentBinder() ?: return null
                Bundle().apply { putParcelable("moe.shizuku.privileged.api.intent.extra.BINDER", BinderContainer(b)) }
            }
            else -> Bundle()
        }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}
