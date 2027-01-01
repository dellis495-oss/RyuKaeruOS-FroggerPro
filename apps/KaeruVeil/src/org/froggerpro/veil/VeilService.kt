// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.veil

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.service.quicksettings.TileService
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import org.froggerpro.common.LanAccess
import org.froggerpro.veil.core.Command
import org.froggerpro.veil.core.Endpoint
import org.froggerpro.veil.core.Mode
import org.froggerpro.veil.core.Server
import org.froggerpro.veil.core.Stage
import org.froggerpro.veil.core.Status
import org.froggerpro.veil.core.Tunnel
import org.json.JSONObject

/**
 * Keeps the tunnel open from the first tap until Off. Whatever goes wrong behind it, apps can only
 * send into the tunnel, so a fault means "no internet", never "unprotected".
 */
class VeilService : VpnService() {
    /** Everything that changes the state below runs here, one thing at a time. */
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var tunnel: ParcelFileDescriptor? = null
    private var shape: Tunnel? = null
    private var engine: Engine? = null
    private var mode = Mode.OFF
    private var profile: String? = null
    private var server: Server? = null
    private var resolved = emptyMap<String, String>()
    private var retry: ScheduledFuture<*>? = null
    private var serverCheck: ScheduledFuture<*>? = null
    private var fails = 0
    private var network: Network? = null
    private var watching = false
    /** What was shown when the phone lost its network; the engine keeps its connections for a short gap. */
    private var beforeLoss: Status? = null
    /** Something the owner should keep seeing, also once the connection works. */
    private var notice: String? = null

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) = later {
            if (n != network) {
                network = n
                val before = beforeLoss
                beforeLoss = null
                if (before != null && engine != null) { show(before); moved() }
                else if (mode != Mode.OFF) if (engine == null || status.value.stage == Stage.WAITING) apply() else moved()
            }
        }
        override fun onLost(n: Network) = later {
            if (n == network) {
                network = null
                if (status.value.stage == Stage.ON) { beforeLoss = status.value; show(Status(mode, Stage.WAITING)) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val saved = prefs(this)
        // No mode in the intent: Android itself starts Veil (always-on, or after memory was short).
        val wanted = Mode.of(intent?.getStringExtra(MODE)) ?: Mode.of(saved.getString(MODE, null)) ?: Mode.TOR
        if (intent?.action == NEW_IDENTITY) {
            later { engine?.send(Command.NEW_IDENTITY) }
            return START_STICKY
        }
        startForeground(1, note(Status(wanted, Stage.CONNECTING)), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        if (wanted == Mode.OFF) {
            later { finish(startId) }
            return START_NOT_STICKY
        }
        saved.edit().putString(MODE, wanted.id).apply()
        later { change(wanted) }
        return START_STICKY
    }

    private fun later(work: () -> Unit) {
        runCatching { worker.execute { runCatching(work).onFailure { failed(it) } } }
    }

    private fun change(wanted: Mode) {
        mode = wanted
        fails = 0
        notice = null
        beforeLoss = null
        if (!watching) {
            watching = true
            getSystemService(ConnectivityManager::class.java).run {
                network = activeNetwork // Veil is outside its own tunnel, so this is the real one.
                // Not the default network: for the app that owns a VPN Android counts its own tunnel as that,
                // and the tunnel never gets lost. This request leaves VPNs out.
                registerBestMatchingNetworkCallback(
                    NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                    networks, Handler(Looper.getMainLooper()))
            }
            serverCheck = worker.scheduleWithFixedDelay({ runCatching { checkServer() } }, 60, 60, TimeUnit.SECONDS)
        }
        profile = Profile(this).load()
        server = profile?.let { Profile.check(this, it).getOrNull() }?.takeIf { it.problem == null }
        if (mode.needsServer && server == null) {
            noServer()
            return
        }
        message.value = null
        apply()
    }

    /** Opens the tunnel if needed, or replaces it without a gap when the server's addresses changed. */
    private fun openTunnel() {
        try {
            openTunnel(Tunnel.of(server))
        } catch (e: Exception) {
            // Android refused something in the server's file. Tor does not need it, and until it is fixed the
            // plain tunnel at least keeps everything in.
            if (tunnel == null) openTunnel(Tunnel.of(null))
            if (mode.needsServer) throw e
        }
    }

    /** Keep blocking: the owner asked for protection. */
    private fun noServer() {
        openTunnel()
        engine?.send(Command.mode(Mode.OFF, null, emptyMap()))
        show(Status(mode, Stage.RETRYING))
        message.value = "Add your server first."
    }

    private fun openTunnel(want: Tunnel) {
        if (tunnel != null && shape == want) return
        val b = Builder().setSession(getString(R.string.app_name)).setMtu(Tunnel.MTU).setMetered(false)
            .setConfigureIntent(open(this)).addRoute("0.0.0.0", 0)
            .addDisallowedApplication(packageName) // The engine's own connections must not loop back in.
        want.addresses.forEach { (ip, bits) -> b.addAddress(ip, bits) }
        want.dns.forEach { b.addDnsServer(it) }
        if (want.v6) b.addRoute("::", 0)
        val fresh = b.establish() ?: throw IllegalStateException("Android has not allowed Veil to make a VPN yet.")
        engine?.stop()
        engine = null
        tunnel?.close()
        tunnel = fresh
        shape = want
    }

    private fun apply() {
        retry?.cancel(false)
        if (mode.needsServer && server == null) return noServer()
        openTunnel()
        if (engine?.alive != true) {
            engine = null
            lateinit var mine: Engine
            mine = Engine.start(this, tunnel!!, onEvent = { e -> later { heard(e) } },
                onExit = { later { if (engine === mine) { engine = null; failed(IllegalStateException("The engine stopped.")) } } })
            engine = mine
        }
        show(Status(mode, Stage.CONNECTING))
        if (mode.needsServer) {
            resolved = lookUp() ?: run {
                engine?.send(Command.mode(Mode.OFF, null, emptyMap()))
                show(Status(mode, Stage.WAITING))
                again()
                return
            }
        }
        // Started by the tile or by Android itself there is no screen to ask on.
        if (mode.needsServer && !LanAccess.granted(this) && resolved.values.any { Endpoint.isHome(Endpoint.hostOf(it)) })
            message.value = "Android does not let Veil reach your server at home yet. Tap ${mode.title} below to allow it."
        engine?.send(Command.mode(mode, profile, resolved))
    }

    /** Veil is outside its own tunnel, so this asks the network's name server. Null when there is no answer. */
    private fun lookUp(): Map<String, String>? = runCatching {
        server!!.endpoints.associateWith { e ->
            val (host, port) = Endpoint.split(e)
            val all = InetAddress.getAllByName(host)
            // A name can have several addresses in changing order; stay with the one in use.
            val old = resolved[e]?.let { Endpoint.split(it).first }
            Endpoint.join((all.firstOrNull { it.hostAddress == old } ?: all.firstOrNull { it is Inet4Address } ?: all.first()).hostAddress!!, port)
        }
    }.getOrNull()

    private fun moved() {
        engine?.send(Command.NETWORK)
        checkServer()
    }

    /** Home internet addresses change now and then. If the name points somewhere new, go there. */
    private fun checkServer() {
        if (!mode.needsServer || engine == null || status.value.stage == Stage.ON && mode == Mode.VPN) return
        val now = lookUp() ?: return
        if (now != resolved) {
            resolved = now
            engine?.send(Command.mode(mode, profile, now))
        }
    }

    private fun heard(e: JSONObject) {
        val text = e.optString("message").ifEmpty { null }
        when (e.optString("event")) {
            "state" -> {
                val stage = Stage.of(e.optString("stage")) ?: return
                if (Mode.of(e.optString("mode")) != mode) return // Late news about the previous mode.
                if (stage == Stage.ON) { fails = 0; message.value = notice }
                beforeLoss = null
                show(Status(mode, stage, e.optInt("progress")))
            }
            "stats" -> traffic.value = e.optLong("rx") to e.optLong("tx")
            "notice" -> { notice = text; message.value = text }
            "error" -> message.value = text
        }
    }

    private fun failed(why: Throwable) {
        if (mode == Mode.OFF) return
        message.value = why.message
        show(Status(mode, if (tunnel == null) Stage.EXPOSED else Stage.RETRYING))
        again()
    }

    private fun again() {
        retry?.cancel(false)
        val wait = minOf(60L, 2L shl minOf(fails++, 5))
        retry = worker.schedule({ runCatching { if (mode != Mode.OFF) apply() }.onFailure { failed(it) } }, wait, TimeUnit.SECONDS)
    }

    private fun show(wanted: Status) {
        // Without any network it is not the server or Tor that fails.
        val offline = network == null && (wanted.stage == Stage.CONNECTING || wanted.stage == Stage.RETRYING)
        val s = if (offline) Status(wanted.mode, Stage.WAITING) else wanted
        if (status.value == s) return
        status.value = s
        getSystemService(NotificationManager::class.java).notify(1, note(s))
        TileService.requestListeningState(this, android.content.ComponentName(this, VeilTile::class.java))
    }

    /** With a [startId] the service stays when it was switched on again in the meantime. */
    private fun finish(startId: Int? = null) {
        mode = Mode.OFF
        retry?.cancel(false)
        serverCheck?.cancel(false)
        serverCheck = null
        if (watching) runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks) }
        watching = false
        engine?.stop()
        engine = null
        tunnel?.close()
        tunnel = null
        status.value = Status()
        message.value = null
        traffic.value = 0L to 0L
        TileService.requestListeningState(this, android.content.ComponentName(this, VeilTile::class.java))
        if (startId != null && !stopSelfResult(startId)) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Another VPN app took over, or the owner removed Veil in Android's settings. */
    override fun onRevoke() = later { finish() }

    override fun onCreate() {
        super.onCreate()
        live = this
    }

    override fun onDestroy() {
        live = null
        later { if (tunnel != null) finish() }
        worker.shutdown()
        super.onDestroy()
    }

    private fun note(s: Status): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("state", "Veil is on", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val off = PendingIntent.getForegroundService(this, 1, intent(this, Mode.OFF), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "state").setSmallIcon(R.drawable.ic_veil).setContentTitle(s.headline)
            .setContentText(when {
                s.stage == Stage.EXPOSED -> "Veil could not start. Apps use your normal connection."
                s.blocking -> "Apps have no internet until this works."
                else -> s.mode.title
            })
            .setContentIntent(open(this)).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Turn off", off).setAuthenticationRequired(true).build())
            .build()
    }

    companion object {
        private const val MODE = "mode"
        private const val NEW_IDENTITY = "org.froggerpro.veil.NEW_IDENTITY"
        val status = MutableStateFlow(Status())
        val message = MutableStateFlow<String?>(null)
        val traffic = MutableStateFlow(0L to 0L)
        @Volatile private var live: VeilService? = null

        private fun prefs(ctx: Context) = ctx.getSharedPreferences("veil", MODE_PRIVATE)

        /** The mode used last, for the tile and for a restart of the phone. */
        fun lastMode(ctx: Context) = Mode.of(prefs(ctx).getString(MODE, null)) ?: Mode.TOR

        private fun intent(ctx: Context, mode: Mode) =
            Intent(ctx, VeilService::class.java).putExtra(MODE, mode.id)

        fun switch(ctx: Context, mode: Mode) { ctx.startForegroundService(intent(ctx, mode)) }

        fun newIdentity() { live?.run { later { engine?.send(Command.NEW_IDENTITY) } } }

        fun askTraffic() { live?.run { later { engine?.send(Command.STATS) } } }

        fun open(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    }
}
