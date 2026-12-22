// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import java.security.SecureRandom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Runs commands inside the installed Termux app's environment (its bash, $PREFIX, pkg) through
 * Termux's documented RUN_COMMAND service, and streams the result back into the launcher, so the
 * user never leaves the home screen. Termux must have `allow-external-apps = true` in
 * ~/.termux/termux.properties and the launcher needs the runtime com.termux.permission.RUN_COMMAND.
 * The working directory is carried between commands so `cd` behaves like a normal shell.
 */
internal object TermuxBridge {
    const val PACKAGE = "com.termux"
    const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    private const val SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN = "com.termux.RUN_COMMAND"
    private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_PENDING = "com.termux.RUN_COMMAND_PENDING_INTENT"
    private const val ACTION_RESULT = "org.froggerpro.launcher.terminal.TERMUX_RESULT"
    private const val EXTRA_ID = "kaeru_id"
    private const val PREFIX = "/data/data/com.termux/files/usr"
    private const val HOME = "/data/data/com.termux/files/home"
    private const val CWD_MARK = '\u001f'
    private const val MAX_LINES = 2000

    val lines = mutableStateListOf<String>()
    var cwd by mutableStateOf(HOME)
        private set
    var running by mutableStateOf(0)
        private set

    private var nextId = 1
    private val pending = HashMap<Int, PendingIntent>()
    private var receiver: BroadcastReceiver? = null

    fun installed(context: Context) = try {
        context.packageManager.getPackageInfo(PACKAGE, 0); true
    } catch (_: PackageManager.NameNotFoundException) { false }

    fun permitted(context: Context) =
        context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun clear() = lines.clear()

    fun wipe() {
        pending.values.forEach(PendingIntent::cancel)
        pending.clear()
        running = 0
        cwd = HOME
        clear()
    }

    /**
     * Live interactive helper: asks Termux to start a one-shot `socat` listener on a random
     * 127.0.0.1 port that hands a PTY running `bash -l` to the first client presenting a random
     * token, then opens a local PTY whose shell relays raw bytes to it with toybox `nc`.
     * Requires `pkg install socat` in Termux. Window resizes after connect are not forwarded.
     */
    fun openInteractive(context: Context, id: Int): HomeShellClient {
        val app = context.applicationContext
        val rng = SecureRandom()
        val port = 40000 + rng.nextInt(20000)
        val token = ByteArray(24).also(rng::nextBytes).joinToString("") { "%02x".format(it) }
        val server = """
            command -v socat >/dev/null || exit 127
            mkdir -p "${'$'}PREFIX/tmp" || exit 1
            dir=${'$'}(mktemp -d "${'$'}PREFIX/tmp/kaeru-login.XXXXXXXX") || exit 1
            trap 'rm -rf -- "${'$'}dir"' EXIT
            login="${'$'}dir/login"
            cat > "${'$'}login" <<'EOF'
            stty -echo
            read -r -t 10 t r c || exit 1
            stty echo
            [ "${'$'}t" = "${'$'}KAERU_TOKEN" ] || exit 1
            unset KAERU_TOKEN
            stty rows "${'$'}r" cols "${'$'}c" 2>/dev/null
            cd ~; exec bash -l
            EOF
            export KAERU_TOKEN="${'$'}2"
            socat TCP-LISTEN:${'$'}1,bind=127.0.0.1,reuseaddr,accept-timeout=30 \
              EXEC:"bash ${'$'}login",pty,setsid,ctty,stderr,sane
        """.trimIndent()
        val intent = Intent(ACTION_RUN).setComponent(ComponentName(PACKAGE, SERVICE))
            .putExtra(EXTRA_PATH, "$PREFIX/bin/bash")
            .putExtra(EXTRA_ARGS, arrayOf("-c", server, "kaeru", port.toString(), token))
            .putExtra(EXTRA_WORKDIR, HOME)
            .putExtra(EXTRA_BACKGROUND, true)
        val started = try { app.startForegroundService(intent); true } catch (e: Exception) { false }
        val client = """
            if [ "${'$'}KS" != 1 ]; then
              echo "Could not reach Termux (permission / allow-external-apps?)"
              exit 1
            fi
            echo "Connecting to Termux..."; sleep 1.5
            sz=${'$'}(stty size) || exit 1
            saved_tty=${'$'}(stty -g) || exit 1
            writer=
            relay=
            cleanup() {
              if [ -n "${'$'}writer" ]; then
                kill "${'$'}writer" 2>/dev/null
                wait "${'$'}writer" 2>/dev/null
              fi
              if [ -n "${'$'}relay" ]; then
                kill "${'$'}relay" 2>/dev/null
                wait "${'$'}relay" 2>/dev/null
              fi
              stty "${'$'}saved_tty"
            }
            trap cleanup EXIT
            trap 'exit 1' HUP INT TERM
            stty raw -echo || exit 1
            exec 3<&0
            # mksh's co-process supplies anonymous pipes, allowed in the launcher SELinux domain.
            toybox nc -w 5 127.0.0.1 "${'$'}KP" |&
            relay=${'$'}!
            exec 4>&p 5<&p
            ( printf '%s %s\n' "${'$'}KT" "${'$'}sz"; exec cat <&3 ) >&4 4>&- 5<&- &
            writer=${'$'}!
            exec 3<&- 4>&-
            cat <&5 5<&-
            wait "${'$'}relay"
            relay_status=${'$'}?
            relay=
            if [ "${'$'}relay_status" != 0 ]; then
              printf '\r\nNo helper answered. In Termux run: pkg install socat\r\n'
            fi
            exit "${'$'}relay_status"
        """.trimIndent()
        return HomeShellClient(app, id, arrayOf("sh", "-c", client),
            arrayOf("KT=$token", "KP=$port", "KS=${if (started) 1 else 0}"),
            closeProcessGroup = true)
    }

    fun run(context: Context, command: String) {
        val app = context.applicationContext
        ensureReceiver(app)
        append("${shortCwd()} $ $command")
        val id = nextId++
        // `cd` into the tracked dir, eval the line, then report the new $PWD after a marker.
        val script = "cd \"${'$'}1\" 2>/dev/null || cd ~; eval \"${'$'}2\"; s=${'$'}?; " +
            "printf '\\n$CWD_MARK%s' \"${'$'}PWD\"; exit ${'$'}s"
        val result = Intent(ACTION_RESULT).setPackage(app.packageName).putExtra(EXTRA_ID, id)
        val pi = PendingIntent.getBroadcast(app, id, result,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_MUTABLE)
        pending[id] = pi
        val intent = Intent(ACTION_RUN).setComponent(ComponentName(PACKAGE, SERVICE))
            .putExtra(EXTRA_PATH, "$PREFIX/bin/bash")
            .putExtra(EXTRA_ARGS, arrayOf("-lc", script, "kaeru", cwd, command))
            .putExtra(EXTRA_WORKDIR, HOME)
            .putExtra(EXTRA_BACKGROUND, true)
            .putExtra(EXTRA_PENDING, pi)
        try {
            app.startForegroundService(intent)
            running++
        } catch (e: Exception) {
            pending.remove(id)?.cancel()
            append("termux: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun ensureReceiver(app: Context) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val id = intent.getIntExtra(EXTRA_ID, -1)
                if (pending.remove(id) == null) return
                running = (running - 1).coerceAtLeast(0)
                onResult(intent.getBundleExtra("result"))
            }
        }
        // PendingIntent broadcasts are sent as this app, so the receiver need not be exported.
        app.registerReceiver(r, IntentFilter(ACTION_RESULT), Context.RECEIVER_NOT_EXPORTED)
        receiver = r
    }

    private fun onResult(result: Bundle?) {
        if (result == null) { append("termux: no result"); return }
        var out = result.getString("stdout").orEmpty()
        val mark = out.lastIndexOf(CWD_MARK)
        if (mark >= 0) {
            out.substring(mark + 1).trim().takeIf { it.startsWith("/") }?.let { cwd = it }
            out = out.substring(0, mark).removeSuffix("\n")
        }
        val err = result.getString("stderr").orEmpty()
        val errmsg = result.getString("errmsg").orEmpty()
        if (out.isNotEmpty()) out.lines().forEach(::append)
        if (err.isNotEmpty()) err.trimEnd().lines().forEach(::append)
        if (errmsg.isNotEmpty()) append("termux: $errmsg")
        val code = result.getInt("exitCode", 0)
        if (code != 0) append("[exit $code]")
    }

    private fun shortCwd() = if (cwd.startsWith(HOME)) "~" + cwd.removePrefix(HOME) else cwd

    fun prompt() = "${shortCwd()} $"

    private fun append(line: String) {
        lines.add(line)
        if (lines.size > MAX_LINES) lines.removeRange(0, lines.size - MAX_LINES)
    }
}
