// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.froggerpro.assistant.core.ApkUpdatePolicy
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Receives Android PackageInstaller session results and launches the system user confirmation
 * prompt when STATUS_PENDING_USER_ACTION is returned. Never exported.
 */
class ApkInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, "Kaeru app update installed.", Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Toast.makeText(context, "Kaeru app update cancelled.", Toast.LENGTH_SHORT).show()
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty().take(120)
                Toast.makeText(
                    context,
                    if (msg.isNotBlank()) "Update failed: $msg" else "Update failed (status $status).",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}

/**
 * Offline verifier and PackageInstaller handoff for individual first-party Kaeru APK updates.
 * Enforces package allowlist, non-debuggable, exact signing certificate match, monotonic versionCode,
 * anti-TOCTOU staging hash verification, and explicit user confirmation.
 */
internal object AppUpdater {
    private const val MAX_APK_BYTES = 256L * 1024 * 1024

    data class StagedUpdate(
        val stagedFile: File,
        val packageName: String,
        val installedVersionName: String,
        val installedVersionCode: Long,
        val candidateVersionName: String,
        val candidateVersionCode: Long,
        val signerFingerprint: String,
        val apkSha256: String,
        val sizeBytes: Long,
        val summary: String,
    )

    sealed class CheckResult {
        data class Ready(val update: StagedUpdate) : CheckResult()
        data class Rejected(val reason: String) : CheckResult()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun signerDigests(info: PackageInfo): Set<String> {
        val signingInfo = info.signingInfo ?: return emptySet()
        val certs = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        }
        return certs.orEmpty().mapTo(LinkedHashSet()) { sha256Hex(it.toByteArray()) }
    }

    private fun queryInstalled(pm: PackageManager, pkg: String): ApkUpdatePolicy.InstalledPackage? {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, flags)
            }
        }.getOrNull() ?: return null
        return ApkUpdatePolicy.InstalledPackage(
            packageName = info.packageName,
            versionCode = info.longVersionCode,
            versionName = info.versionName ?: "?",
            signerDigests = signerDigests(info),
        )
    }

    private fun parseArchive(pm: PackageManager, path: String): PackageInfo? {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        return runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(path, flags)
            }
        }.getOrNull()
    }

    /** Copies and verifies a user-picked APK against the installed Kaeru app of the same flavour. */
    suspend fun stageAndVerify(ctx: Context, uri: Uri): CheckResult = runInterruptible(Dispatchers.IO) {
        if (uri.scheme != "content") return@runInterruptible CheckResult.Rejected("Unsupported URI scheme.")
        val appCtx = ctx.applicationContext
        val dir = File(appCtx.cacheDir, "apk-updates").apply { mkdirs() }
        // Clean up any leftover staged APKs from prior aborted prompts.
        dir.listFiles()?.forEach { it.delete() }
        val staged = File.createTempFile("kaeru-update-", ".apk", dir)
        var keepStaged = false
        try {
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val input = appCtx.contentResolver.openInputStream(uri)
                ?: return@runInterruptible CheckResult.Rejected("Could not open the selected APK.")
            input.use { src ->
                staged.outputStream().use { dst ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n == -1) break
                        total += n
                        if (total > MAX_APK_BYTES) {
                            return@runInterruptible CheckResult.Rejected("APK exceeds 256 MiB limit.")
                        }
                        md.update(buf, 0, n)
                        dst.write(buf, 0, n)
                    }
                }
            }
            val apkSha = md.digest().joinToString("") { "%02x".format(it) }
            val pm = appCtx.packageManager
            val archive = parseArchive(pm, staged.absolutePath)
                ?: return@runInterruptible CheckResult.Rejected("Selected file is not a valid signed Android APK.")
            val ai = archive.applicationInfo
            val candidate = ApkUpdatePolicy.CandidateApk(
                packageName = archive.packageName,
                versionCode = archive.longVersionCode,
                versionName = archive.versionName ?: "?",
                signerDigests = signerDigests(archive),
                debuggable = ai != null && (ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
                sha256 = apkSha,
                sizeBytes = total,
            )
            val installed = queryInstalled(pm, candidate.packageName)
            when (val verdict = ApkUpdatePolicy.verify(installed, candidate, appCtx.standalone)) {
                is ApkUpdatePolicy.Verdict.Rejected -> CheckResult.Rejected(verdict.reason)
                is ApkUpdatePolicy.Verdict.Approved -> {
                    keepStaged = true
                    val inst = requireNotNull(installed)
                    val fp = candidate.signerDigests.sorted().first().take(16)
                    CheckResult.Ready(
                        StagedUpdate(
                            stagedFile = staged,
                            packageName = candidate.packageName,
                            installedVersionName = inst.versionName,
                            installedVersionCode = inst.versionCode,
                            candidateVersionName = candidate.versionName,
                            candidateVersionCode = candidate.versionCode,
                            signerFingerprint = fp,
                            apkSha256 = apkSha,
                            sizeBytes = total,
                            summary = verdict.summary,
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            CheckResult.Rejected("Could not inspect the selected APK.")
        } finally {
            if (!keepStaged) staged.delete()
        }
    }

    fun discard(staged: StagedUpdate?) {
        runCatching { staged?.stagedFile?.delete() }
    }

    /**
     * Hands the already-verified staged APK to Android PackageInstaller after re-checking its SHA-256.
     * Android always presents its own system confirmation dialog before replacing the package.
     */
    suspend fun commitVerified(ctx: Context, staged: StagedUpdate): String = runInterruptible(Dispatchers.IO) {
        val appCtx = ctx.applicationContext
        try {
            if (!staged.stagedFile.isFile) return@runInterruptible "Staged APK is no longer present."
            if (sha256File(staged.stagedFile) != staged.apkSha256) {
                return@runInterruptible "Staged APK checksum changed before install; aborted."
            }
            val installer = appCtx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(staged.packageName)
                setSize(staged.sizeBytes)
            }
            val sessionId = installer.createSession(params)
            var committed = false
            try {
                installer.openSession(sessionId).use { session ->
                    session.openWrite("base.apk", 0, staged.sizeBytes).use { out ->
                        FileInputStream(staged.stagedFile).use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                            }
                        }
                        session.fsync(out)
                    }
                    val callbackIntent = Intent(appCtx, ApkInstallReceiver::class.java)
                    val pending = android.app.PendingIntent.getBroadcast(
                        appCtx,
                        sessionId,
                        callbackIntent,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE,
                    )
                    session.commit(pending.intentSender)
                    committed = true
                }
            } finally {
                if (!committed) runCatching { installer.abandonSession(sessionId) }
            }
            "Handed verified update to Android Package Installer for confirmation."
        } catch (_: SecurityException) {
            "Allow Crybaby to install updates in system settings, then retry."
        } catch (_: Exception) {
            "Could not start Android package installation."
        } finally {
            staged.stagedFile.delete()
        }
    }
}
