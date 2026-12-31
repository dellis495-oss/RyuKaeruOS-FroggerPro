// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The app's side of RyuHeart's access service (AccessMain): starting it, and who may use it.
package org.froggerpro.ryuheart

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** native-adb/ryuadb_jni.cpp */
internal object BuiltInAdbNative {
    init { System.loadLibrary("ryuadb") }

    @JvmStatic external fun newKey(): ByteArray?
    @JvmStatic external fun pair(host: String, port: Int, code: String, key: ByteArray, name: String): Int
    @JvmStatic external fun shell(host: String, port: Int, key: ByteArray, command: String, timeoutMs: Int): ByteArray
}

/** RyuHeart's own ADB client. It only ever talks to this phone. */
internal object BuiltInAdb {
    /** In the order of ryuadb::Status. */
    enum class Code(val text: String) {
        OK("Done."),
        CANNOT_CONNECT("Wireless debugging did not answer. Check that it is on."),
        WRONG_CODE("That code was not accepted. Open \"Pair device with pairing code\" again and type the new code."),
        NOT_PAIRED("This phone does not know RyuHeart yet. Pair first."),
        BAD_KEY("RyuHeart's key could not be read. Pair again."),
        PROTOCOL("Wireless debugging gave an unexpected answer. Turn it off and on, then try again."),
        TIMED_OUT("The phone took too long to answer. Try again."),
    }

    private const val HOST = "127.0.0.1"
    private const val ALIAS = "ryuheart_adb"
    private const val PREFS = "phone_access"
    private const val KEY = "adb_key"

    fun code(n: Int) = Code.values().getOrElse(n) { Code.PROTOCOL }

    fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun wrappingKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build(),
            )
        }.generateKey()
    }

    /** The key this phone knows us by. It is stored encrypted by the phone's key store. */
    @Synchronized
    fun key(ctx: Context): ByteArray? {
        prefs(ctx).getString(KEY, null)?.let { saved ->
            runCatching {
                val raw = Base64.decode(saved, Base64.NO_WRAP)
                return Cipher.getInstance("AES/GCM/NoPadding").run {
                    init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, raw, 0, 12))
                    doFinal(raw, 12, raw.size - 12)
                }
            }
        }
        // None yet, or no longer readable: a new one, which has to be paired.
        val made = BuiltInAdbNative.newKey() ?: return null
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, wrappingKey())
            iv + doFinal(made)
        }
        prefs(ctx).edit().putString(KEY, Base64.encodeToString(sealed, Base64.NO_WRAP)).putBoolean("paired", false).apply()
        return made
    }

    fun pair(ctx: Context, port: Int, digits: String): Code {
        val key = key(ctx) ?: return Code.BAD_KEY
        return code(BuiltInAdbNative.pair(HOST, port, digits, key, "RyuHeart")).also {
            if (it == Code.OK) prefs(ctx).edit().putBoolean("paired", true).apply()
        }
    }

    fun shell(ctx: Context, port: Int, command: String, timeoutMs: Int): Pair<Code, String> {
        val key = key(ctx) ?: return Code.BAD_KEY to ""
        val r = BuiltInAdbNative.shell(HOST, port, key, command, timeoutMs)
        val code = code(r.firstOrNull()?.toInt() ?: -1)
        if (code == Code.NOT_PAIRED) prefs(ctx).edit().putBoolean("paired", false).apply()
        return code to r.drop(1).toByteArray().toString(Charsets.UTF_8)
    }

    fun paired(ctx: Context) = prefs(ctx).getBoolean("paired", false)
}

/** An app that can ask for access. */
internal data class AccessApp(val pkg: String, val uid: Int, val state: State) {
    enum class State { NOT_ASKED, ALLOWED, DENIED, THIS_TIME }
}

internal object PhoneAccess {
    /** What the start is doing, for the page. Null when nothing is going on. */
    val progress = mutableStateOf<String?>(null)
    val problem = mutableStateOf<String?>(null)

    val wirelessSupported get() = Build.VERSION.SDK_INT >= 30

    fun computerCommand(ctx: Context) = AccessCommand.fromComputer(ctx.applicationInfo.sourceDir, ctx.packageName)

    /** With root: started as the shell user all the same, so allowed apps never get root this way. */
    suspend fun startWithRoot(ctx: Context): Root.Result {
        val cmd = AccessCommand.onPhone(ctx.applicationInfo.sourceDir, ctx.packageName)
        return Root.run("su 2000 -c ${Root.q(cmd)}", 40)
    }

    suspend fun awaitRunning(seconds: Long = 10): Boolean = withTimeoutOrNull(seconds * 1000) {
        while (!ShizukuBridge.isOwn()) delay(100)
        true
    } ?: false

    private fun <T> call(code: Int, write: Parcel.() -> Unit = {}, read: Parcel.() -> T): T? {
        val b = ShizukuBridge.ownBinder() ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(ShizukuApi.SERVICE)
            data.write()
            b.transact(code, data, reply, 0)
            reply.readException()
            reply.read()
        } catch (_: Exception) {
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    suspend fun apps(): List<AccessApp> = withContext(Dispatchers.IO) {
        val b = call(ShizukuApi.RYU_APPS) { if (readInt() != 0) Bundle.CREATOR.createFromParcel(this) else null }
        val names = b?.getStringArrayList("names").orEmpty()
        val uids = b?.getIntArray("uids") ?: IntArray(0)
        val states = b?.getIntArray("states") ?: IntArray(0)
        names.indices.filter { it < uids.size && it < states.size }.map { i ->
            AccessApp(names[i], uids[i], AccessApp.State.values().getOrElse(states[i]) { AccessApp.State.NOT_ASKED })
        }
    }

    /** null forgets the answer, so the app may ask again. */
    suspend fun set(uid: Int, allowed: Boolean?) = withContext(Dispatchers.IO) {
        call(ShizukuApi.RYU_SET, { writeInt(uid); writeInt(when (allowed) { true -> 1; false -> 2; null -> 0 }) }) { true } == true
    }

    /** The package behind a question, or null when the service did not ask it. */
    fun pending(uid: Int, pid: Int, code: Int): String? =
        call(ShizukuApi.RYU_PENDING, { writeInt(uid); writeInt(pid); writeInt(code) }) { readString() }

    fun answer(uid: Int, pid: Int, code: Int, allowed: Boolean, remember: Boolean) {
        call(ShizukuApi.RYU_ANSWER, {
            writeInt(uid); writeInt(pid); writeInt(code)
            writeInt(if (allowed) 1 else 0); writeInt(if (remember) 1 else 0)
        }) { }
    }

    suspend fun stop() = withContext(Dispatchers.IO) { call(ShizukuApi.EXIT) { true } == true }

    fun attachUserService(service: IBinder, token: String): IBinder? {
        call(ShizukuApi.ATTACH_USER_SERVICE, {
            writeStrongBinder(service)
            writeInt(1)
            Bundle().apply { putString("shizuku:user-service-arg-token", token) }.writeToParcel(this, 0)
        }) { true } ?: return null
        return ShizukuBridge.ownBinder()
    }

    // ---- Starting again after a restart of the phone ----------------------------------------

    fun startsAtBoot(ctx: Context) = BuiltInAdb.prefs(ctx).getBoolean("boot", false)

    fun mayChangeSettings(ctx: Context) =
        ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /**
     * Without root the phone's Wireless debugging has to be switched on for a moment after each
     * restart, and RyuHeart needs one more permission to do that itself. Turning this off returns it.
     */
    suspend fun setStartsAtBoot(ctx: Context, on: Boolean, root: Boolean): Boolean {
        if (!root) {
            val verb = if (on) "grant" else "revoke"
            val r = ShizukuBridge.run("pm $verb ${Root.q(ctx.packageName)} android.permission.WRITE_SECURE_SETTINGS", 20)
            if (on && !r.ok) return false
        }
        BuiltInAdb.prefs(ctx).edit().putBoolean("boot", on).apply()
        return true
    }
}

/** Pairs and starts in the background, because Android closes the pairing window when it loses focus. */
class AccessSetupService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var pairPort = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        show(PhoneAccess.progress.value ?: getString(R.string.access_working), intent?.action == PAIR && pairPort > 0)
        when (intent?.action) {
            PAIR -> restart { waitForPairing() }
            CODE -> {
                val digits = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CODE)?.toString().orEmpty().filter { it.isDigit() }
                val port = pairPort
                if (digits.length == 6 && port > 0) restart { pair(port, digits) }
                else restart { waitForPairing(getString(R.string.access_code_six)) }
            }
            START -> restart { start(turnOn = false) }
            BOOT -> restart { boot() }
            else -> finish()
        }
        return START_NOT_STICKY
    }

    private fun restart(block: suspend () -> Unit) {
        job?.cancel()
        PhoneAccess.problem.value = null
        job = scope.launch { block() }
    }

    private suspend fun waitForPairing(first: String = getString(R.string.access_open_pairing)) {
        pairPort = -1
        step(first)
        val port = withTimeoutOrNull(5 * 60_000L) { port(AdbDiscovery.Kind.PAIRING) }
            ?: return fail(getString(R.string.access_no_pairing))
        pairPort = port
        step(getString(R.string.access_type_code), input = true)
        delay(5 * 60_000L)
        fail(getString(R.string.access_no_pairing))
    }

    private suspend fun pair(port: Int, digits: String) {
        step(getString(R.string.access_pairing))
        val r = withContext(Dispatchers.IO) { BuiltInAdb.pair(this@AccessSetupService, port, digits) }
        if (r == BuiltInAdb.Code.WRONG_CODE || r == BuiltInAdb.Code.CANNOT_CONNECT) return waitForPairing(r.text)
        if (r != BuiltInAdb.Code.OK) return fail(r.text)
        start(turnOn = false)
    }

    private suspend fun port(kind: AdbDiscovery.Kind): Int =
        AdbDiscovery.watch(this).mapNotNull { list -> list.firstOrNull { it.kind == kind && it.isThisPhone }?.address?.port }.first()

    /** [turnOn]: switch Wireless debugging on for this, and off again afterwards. */
    private suspend fun start(turnOn: Boolean) {
        step(getString(R.string.access_starting))
        val wasOff = Settings.Global.getInt(contentResolver, WIRELESS, 0) == 0
        val mine = turnOn && wasOff && PhoneAccess.mayChangeSettings(this)
        try {
            if (mine) Settings.Global.putInt(contentResolver, WIRELESS, 1)
            val port = withTimeoutOrNull(30_000L) { port(AdbDiscovery.Kind.CONNECT) }
                ?: return fail(BuiltInAdb.Code.CANNOT_CONNECT.text)
            val command = AccessCommand.onPhone(applicationInfo.sourceDir, packageName)
            val (code, out) = withContext(Dispatchers.IO) { BuiltInAdb.shell(this@AccessSetupService, port, command, 40_000) }
            if (code != BuiltInAdb.Code.OK) return fail(code.text)
            if (!PhoneAccess.awaitRunning()) return fail(out.trim().takeLast(300).ifBlank { getString(R.string.access_no_start) })
        } finally {
            if (mine) runCatching { Settings.Global.putInt(contentResolver, WIRELESS, 0) }
        }
        done()
    }

    private suspend fun boot() {
        if (Root.available()) {
            step(getString(R.string.access_starting))
            PhoneAccess.startWithRoot(this)
            return if (PhoneAccess.awaitRunning()) finish() else fail(getString(R.string.access_no_start))
        }
        if (!BuiltInAdb.paired(this) || !PhoneAccess.wirelessSupported) return finish()
        step(getString(R.string.access_waiting_wifi))
        // Android switches Wireless debugging back off when there is no Wi-Fi.
        val wifi = withTimeoutOrNull(10 * 60_000L) {
            while (!onWifi()) delay(3000)
            delay(3000)
            true
        }
        if (wifi == null) return fail(getString(R.string.access_no_wifi))
        start(turnOn = true)
    }

    private fun onWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private fun step(text: String, input: Boolean = false) {
        PhoneAccess.progress.value = text
        show(text, input)
    }

    private fun done() {
        finish()
        notify(getString(R.string.access_on), DONE_ID)
    }

    private fun fail(text: String) {
        PhoneAccess.problem.value = text
        finish()
        notify(text, DONE_ID)
    }

    private fun finish() {
        pairPort = -1
        PhoneAccess.progress.value = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun builder(text: String): Notification.Builder {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.page_access), NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            this, 70, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, Page.ACCESS.name)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(getString(R.string.page_access)).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setOnlyAlertOnce(false)
    }

    private fun show(text: String, input: Boolean) {
        val b = builder(text).setOngoing(true)
        if (input) {
            val reply = PendingIntent.getForegroundService(
                this, 71, Intent(this, AccessSetupService::class.java).setAction(CODE),
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0) or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.addAction(
                Notification.Action.Builder(null, getString(R.string.access_enter_code), reply)
                    .addRemoteInput(RemoteInput.Builder(CODE).setLabel(getString(R.string.access_code_label)).build()).build(),
            )
        }
        val stop = PendingIntent.getForegroundService(
            this, 72, Intent(this, AccessSetupService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        b.addAction(Notification.Action.Builder(null, getString(android.R.string.cancel), stop).build())
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, b.build())
    }

    private fun notify(text: String, id: Int) =
        getSystemService(NotificationManager::class.java).notify(id, builder(text).setAutoCancel(true).build())

    override fun onDestroy() {
        scope.cancel()
        PhoneAccess.progress.value = null
        super.onDestroy()
    }

    companion object {
        const val PAIR = "pair"
        const val CODE = "code"
        const val START = "start"
        const val BOOT = "boot"
        const val STOP = "stop"
        private const val CHANNEL = "access"
        private const val ID = 70
        private const val DONE_ID = 71
        private const val WIRELESS = "adb_wifi_enabled"

        fun run(ctx: Context, action: String) {
            ctx.getSystemService(NotificationManager::class.java)?.cancel(DONE_ID)
            ctx.startForegroundService(Intent(ctx, AccessSetupService::class.java).setAction(action))
        }
    }
}

/** Starts access again after a restart, only when the user chose that. */
class AccessBootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        Thread({
            try { runCatching { ctx.applicationContext.captureBootReport() } }
            finally { pending.finish() }
        }, "KaeruBootHealth").start()
        if (PhoneAccess.startsAtBoot(ctx)) {
            runCatching { AccessSetupService.run(ctx, AccessSetupService.BOOT) }
        }
    }
}
