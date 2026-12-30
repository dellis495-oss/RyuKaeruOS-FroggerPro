// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

/**
 * Names and numbers of the Shizuku API, version 13, so apps written for Shizuku work with
 * RyuHeart unchanged. From Shizuku-API (Apache-2.0, RikkaApps and the Shizuku-Next authors).
 */
internal object ShizukuApi {
    const val SERVICE = "moe.shizuku.server.IShizukuService"
    const val APPLICATION = "moe.shizuku.server.IShizukuApplication"
    const val PROCESS = "moe.shizuku.server.IRemoteProcess"
    const val CONNECTION = "moe.shizuku.server.IShizukuServiceConnection"
    const val PERMISSION = "moe.shizuku.manager.permission.API_V23"
    const val EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER"
    const val VERSION = 13
    const val PATCH = 6

    // IBinder.FIRST_CALL_TRANSACTION (1) + the id in the AIDL file.
    const val TRANSACT = 1
    const val GET_VERSION = 3
    const val GET_UID = 4
    const val CHECK_PERMISSION = 5
    const val NEW_PROCESS = 8
    const val GET_SELINUX_CONTEXT = 9
    const val GET_PROPERTY = 10
    const val SET_PROPERTY = 11
    const val ADD_USER_SERVICE = 12
    const val REMOVE_USER_SERVICE = 13
    const val ATTACH_APPLICATION_V12 = 14
    const val REQUEST_PERMISSION = 15
    const val CHECK_SELF_PERMISSION = 16
    const val SHOULD_SHOW_RATIONALE = 17
    const val ATTACH_APPLICATION = 18
    const val EXIT = 101
    const val ATTACH_USER_SERVICE = 102

    // RyuHeart's own calls, answered only to RyuHeart.
    const val RYU_PENDING = 201
    const val RYU_ANSWER = 202
    const val RYU_APPS = 203
    const val RYU_SET = 204

    const val APP_BIND = 2
    const val APP_PERMISSION_RESULT = 3
    const val CONN_CONNECTED = 1
    const val CONN_DIED = 2
    const val PROC_OUTPUT = 1
    const val PROC_INPUT = 2
    const val PROC_ERROR = 3
    const val PROC_WAIT = 4
    const val PROC_EXIT_VALUE = 5
    const val PROC_DESTROY = 6
    const val PROC_ALIVE = 7
    const val PROC_WAIT_TIMEOUT = 8
    const val USER_SERVICE_DESTROY = 16777115
}

/**
 * Which apps may use RyuHeart's access, by uid. An answer counts only while the uid still belongs
 * to the same package with the same signing certificate: Android reuses the uid of an app that was
 * removed, and the next owner must be asked for afresh.
 */
internal class AccessGrants {
    data class Entry(val allowed: Boolean, val packages: Map<String, String>)

    private val entries = sortedMapOf<Int, Entry>()

    val size get() = entries.size
    val uids: Set<Int> get() = entries.keys.toSet()

    /** true: allowed, false: denied, null: never answered. [current] maps package to certificate. */
    fun decide(uid: Int, current: Map<String, String>): Boolean? {
        val e = entries[uid] ?: return null
        val same = e.packages.any { (pkg, cert) -> cert.isNotEmpty() && current[pkg] == cert }
        return if (same) e.allowed else null
    }

    /** Remembers an answer. Without a readable certificate there is nothing to tie it to: not kept. */
    fun set(uid: Int, current: Map<String, String>, allowed: Boolean): Boolean {
        val usable = current.filter { (pkg, cert) -> PACKAGE.matches(pkg) && CERT.matches(cert) }
        if (usable.isEmpty()) {
            entries.remove(uid)
            return false
        }
        entries[uid] = Entry(allowed, usable)
        return true
    }

    fun forget(uid: Int): Boolean = entries.remove(uid) != null

    fun serialize(): String = buildString {
        append(HEADER).append('\n')
        for ((uid, e) in entries) {
            append(uid).append('\t').append(if (e.allowed) "allow" else "deny").append('\t')
            append(e.packages.entries.joinToString(",") { "${it.key}=${it.value}" }).append('\n')
        }
    }

    companion object {
        private const val HEADER = "ryuheart-access 1"
        private val PACKAGE = Regex("[A-Za-z0-9_.]{1,255}")
        private val CERT = Regex("[0-9a-f]{64}")

        /** Anything unreadable is dropped, so a damaged file can only take access away. */
        fun parse(text: String): AccessGrants {
            val out = AccessGrants()
            val lines = text.lines()
            if (lines.firstOrNull() != HEADER) return out
            for (line in lines.drop(1)) {
                val f = line.split('\t')
                if (f.size != 3) continue
                val uid = f[0].toIntOrNull()?.takeIf { it >= 10000 } ?: continue
                val allowed = when (f[1]) { "allow" -> true; "deny" -> false; else -> continue }
                val packages = f[2].split(',').mapNotNull { p ->
                    val kv = p.split('=')
                    if (kv.size == 2 && PACKAGE.matches(kv[0]) && CERT.matches(kv[1])) kv[0] to kv[1] else null
                }.toMap()
                if (packages.isNotEmpty()) out.entries[uid] = Entry(allowed, packages)
            }
            return out
        }
    }
}

/** The command lines that start the access service. */
internal object AccessCommand {
    const val PROCESS_NAME = "ryuheart_access" // 15 characters, the most a process name can have
    const val MAIN = "org.froggerpro.ryuheart.AccessMain"

    /** To run inside the phone's own shell. */
    fun onPhone(apk: String, pkg: String): String =
        "CLASSPATH=${Root.q(apk)} exec app_process /system/bin $MAIN start ${Root.q(pkg)}"

    /** To type on a computer. No quotes, so it is the same in every shell, Windows included. */
    fun fromComputer(apk: String, pkg: String): String =
        "adb shell CLASSPATH=$apk app_process /system/bin $MAIN start $pkg"

    const val SHELL = "org.froggerpro.ryuheart.AccessShell"

    /** A live ADB shell, to run in RyuHeart's own terminal. */
    fun shell(apk: String, pkg: String): String =
        "CLASSPATH=${Root.q(apk)} exec app_process /system/bin --nice-name=rish $SHELL ${Root.q(pkg)}"

    /** `rish` for other terminal apps. It looks RyuHeart up each time, so updates do not break it. */
    fun rish(pkg: String): String = """
        #!/system/bin/sh
        # A shell with ADB rights, through RyuHeart's App access. One command: rish -c 'command'
        unset LD_PRELOAD LD_LIBRARY_PATH
        apk=${'$'}(/system/bin/pm path $pkg 2>/dev/null </dev/null | /system/bin/head -n 1)
        apk=${'$'}{apk#package:}
        [ -n "${'$'}apk" ] || { echo "RyuHeart was not found." >&2; exit 1; }
        CLASSPATH=${'$'}apk exec /system/bin/app_process /system/bin --nice-name=rish $SHELL $pkg "${'$'}@"
    """.trimIndent() + "\n"

    /** To paste into another terminal app, such as Termux. */
    fun installRish(pkg: String): String =
        "mkdir -p \"\${PREFIX:-\$HOME}/bin\" && cat > \"\${PREFIX:-\$HOME}/bin/rish\" <<'RISH' && chmod 700 \"\${PREFIX:-\$HOME}/bin/rish\"\n" +
            rish(pkg) + "RISH\n"
}
