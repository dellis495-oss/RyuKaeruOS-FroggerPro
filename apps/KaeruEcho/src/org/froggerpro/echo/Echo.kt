// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo

import android.content.Context
import android.net.ConnectivityManager
import android.net.LocalSocket
import android.net.Network
import android.os.PowerManager
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.froggerpro.echo.core.Caller
import org.froggerpro.echo.core.Desk
import org.froggerpro.echo.core.Id
import org.froggerpro.echo.core.Invite
import org.froggerpro.echo.core.Kind
import org.froggerpro.echo.core.Said
import org.froggerpro.echo.core.Talk
import org.froggerpro.echo.core.Wire

/** The running messenger: takes calls and brings waiting messages to the others. One per app. */
internal class Echo private constructor(private val ctx: Context) : Desk {
    val store = Store(ctx)
    val tor = Tor(ctx, { changed() }, ::taken)
    val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Goes up whenever something to show has changed. */
    val changes = MutableStateFlow(0)
    private fun changed() { changes.update { it + 1 } }
    fun refresh() = changed()

    /** The chat on the screen. */
    @Volatile var open: String? = null
    val name get() = prefs.getString("name", "").orEmpty()

    private val work = Executors.newScheduledThreadPool(3)
    private val calls = Executors.newCachedThreadPool()
    private val room = Semaphore(12)
    private val busy = ConcurrentHashMap.newKeySet<String>()
    /** Friends who should hear that we are reachable again. */
    private val greet = ConcurrentHashMap.newKeySet<String>()
    /** Calls that nobody has answered yet. */
    private val dialing = ConcurrentHashMap<String, LocalSocket>()
    private val again = ConcurrentHashMap<String, ScheduledFuture<*>>()
    private val tries = ConcurrentHashMap<String, Int>()
    private val users = mutableSetOf<String>()
    private var sweeping: ScheduledFuture<*>? = null
    private val awake by lazy { ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KaeruEcho:call") }

    private val net = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { work.schedule({ greetAll() }, 5, TimeUnit.SECONDS) }
    }

    // ---- on and off ----

    /** [user]: the open app or the service. It runs while at least one of them needs it. */
    @Synchronized fun start(user: String) {
        if (!users.add(user)) return
        if (users.size > 1) { work.execute { goAll(fresh = true) }; return }
        work.execute {
            store.people().filter { it.bond == Bond.INVITED && it.since < System.currentTimeMillis() - DAY }.forEach { remove(it.id) }
            store.dropHalves()
        }
        ready = false
        tor.start { store.people().filter { it.host.isNotEmpty() }.associate { it.host to it.door } }
        ctx.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(net)
        sweeping = work.scheduleWithFixedDelay({ runCatching { if (store.sweep()) changed() }; if (tor.percent == 100 && !ready) { ready = true; greetAll() } else if (tor.percent < 100) ready = false }, 1, 5, TimeUnit.SECONDS)
    }
    @Volatile private var ready = false

    @Synchronized fun stop(user: String) {
        if (!users.remove(user) || users.isNotEmpty()) return
        runCatching { ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(net) }
        sweeping?.cancel(false)
        again.values.forEach { it.cancel(false) }; again.clear()
        tor.stop()
    }

    private val line = Executors.newSingleThreadScheduledExecutor()
    private var leaving: ScheduledFuture<*>? = null
    /** The app is on the screen, or not any more. A short look elsewhere does not take the connection down. */
    @Synchronized fun shown(on: Boolean) {
        leaving?.cancel(false)
        leaving = if (on) { line.execute { start("app") }; null } else line.schedule({ stop("app") }, 60, TimeUnit.SECONDS)
    }

    @Synchronized fun running(user: String) = user in users
    /** The phone woke up for a moment. */
    fun nudge() = work.execute { awake { runCatching { if (store.sweep()) changed() }; goAll(fresh = true); Thread.sleep(3_000) } }

    /** Deletes the address, all contacts and all messages. */
    fun eraseAll() {
        synchronized(this) { users.toList() }.forEach(::stop)
        store.people().forEach { store.drop(it.id) }
        tor.erase(); store.erase(); prefs.edit().clear().commit()
        Notices.clearAll(ctx); changed()
    }

    private fun <T> awake(run: () -> T): T { awake.acquire(10 * 60_000L); try { return run() } finally { runCatching { awake.release() } } }

    // ---- bringing messages out ----

    fun goAll(fresh: Boolean) = store.people().forEach { go(it.id, fresh) }

    /** Says hello to everyone, so that they bring what waited for us. */
    private fun greetAll() { greet += store.people().filter { it.bond == Bond.FRIEND }.map { it.id }; goAll(fresh = true) }

    private fun hasWork(f: Friend) = f.bond == Bond.ASKING || (f.bond == Bond.FRIEND && (f.tellYes || f.id in greet || store.waiting(f.id).isNotEmpty() || (tells() && store.untold(f.id).isNotEmpty())))
    fun tells() = prefs.getBoolean("tell", true)

    /** Calls [who] when there is something to bring. [fresh]: don't wait for the next try. */
    fun go(who: String, fresh: Boolean) {
        if (fresh) { tries.remove(who); again.remove(who)?.cancel(false) } else if (again[who]?.isDone == false) return
        calls.execute {
            if (tor.percent < 100) return@execute
            // Whoever is calling already looks again at the end.
            if (!busy.add(who)) return@execute
            val ok = try { awake { runCatching { while (bring(who)) Unit } } } finally { busy.remove(who) }
            if (ok.isFailure) tor.lookAgain()
            ok.exceptionOrNull()?.let { Log.i("KaeruEcho", "not brought: ${it.javaClass.simpleName} ${it.message}") }
            val f = store.person(who) ?: return@execute
            if (ok.isSuccess) tries.remove(who)
            if (!hasWork(f)) return@execute
            val n = tries.merge(who, 1, Int::plus)!!
            // Someone who is off hears from us when there is something to bring, or calls us when they are back.
            if (n >= 3 && greet.remove(who) && !hasWork(f)) return@execute
            val wait = if (ok.isSuccess) 1L else WAITS[min(n, WAITS.size) - 1]
            again[who] = work.schedule({ again.remove(who); go(who, false) }, wait, TimeUnit.SECONDS)
        }
    }

    /** One call. True when something new came up meanwhile. */
    private fun bring(who: String): Boolean {
        val f = store.person(who) ?: return false
        if (!hasWork(f)) return false
        tor.call(f.host) { dialing[who] = it }.use { s ->
            dialing.remove(who)
            val call = Talk.Call(s.inputStream, s.outputStream, f.host, f.key)
            if (f.bond == Bond.ASKING) {
                val mine = prefs.getString("door ${f.id}", null) ?: return false
                call.tell(Said.Ask(name, tor.host ?: return false, f.theirKey, java.util.Base64.getDecoder().decode(mine)))
                prefs.edit().putBoolean("asked ${f.id}", true).apply()
                changed()
                return false
            }
            deliver(f, call)
            greet.remove(who)
            // Their phone may not find ours, so they bring theirs on this line too.
            call.listen(who, this)
        }
        return store.person(who)?.let(::hasWork) == true
    }

    private fun deliver(f: Friend, call: Talk.Line) {
        val who = f.id
        if (f.tellYes) { call.tell(Said.Accept(name)); store.person(who)?.let { store.put(it.with(tellYes = false)) } }
        for (n in store.waiting(who)) {
            val taken = when (val k = n.kind) {
                null -> call.text(Said.Text(n.id, n.at, n.seconds, n.text))
                else -> store.file(who, n.id).let { file -> call.file(Said.File(n.id, n.at, n.seconds, k, file.size, file.sha256()), file::read) }
            }
            store.mark(who, n.id, Mark.WAITING, if (taken) Mark.DELIVERED else Mark.REFUSED)
            changed()
        }
        if (tells()) store.untold(who).takeIf { it.isNotEmpty() }?.let { ids -> call.tell(Said.Seen(ids)); ids.forEach { store.mark(who, it, Mark.SEEN, Mark.TOLD) } }
    }

    // ---- taking calls ----

    private fun taken(s: LocalSocket) {
        if (!room.tryAcquire()) { s.close(); return }
        calls.execute {
            try {
                s.soTimeout = 120_000
                awake { s.use { Talk.answer(it.inputStream, it.outputStream, tor.host ?: return@use, this) } }
            } catch (e: Exception) { Log.i("KaeruEcho", "call ended: ${e.javaClass.simpleName}") } finally { room.release() }
        }
    }

    override fun callers() = store.people().map { Caller(it.id, it.theirKey, it.bond == Bond.INVITED || it.bond == Bond.WANTS) }

    @Synchronized override fun asked(who: String, ask: Said.Ask): Boolean {
        val f = store.person(who) ?: return false
        if (f.bond == Bond.WANTS) return f.host == ask.host && f.key.contentEquals(ask.key)
        // Nobody may come twice, and we are not our own friend.
        val own = tor.host ?: return false
        if (f.bond != Bond.INVITED || ask.host == own) return false
        // Both used each other's code: that is a yes from both, and the smaller address decides whose question counts.
        val both = store.people().firstOrNull { it.host == ask.host }
        if (both != null && (both.bond != Bond.ASKING || ask.host > own)) return false
        if (both != null) remove(both.id)
        store.put(f.with(bond = if (both != null) Bond.FRIEND else Bond.WANTS, tellYes = both != null, name = clean(ask.name), host = ask.host, key = ask.key, door = ask.door))
        tor.open(ask.host, ask.door)
        if (both == null) Notices.wants(ctx) else go(who, true)
        changed()
        return true
    }

    @Synchronized override fun accepted(who: String, name: String) {
        val f = store.person(who) ?: return
        if (f.bond != Bond.ASKING) return
        store.put(f.with(bond = Bond.FRIEND, name = clean(name)))
        prefs.edit().remove("door $who").remove("asked $who").apply()
        Notices.joined(ctx, f.id); changed()
    }

    private fun friend(who: String) = store.person(who)?.bond == Bond.FRIEND
    private fun arrived(who: String) {
        Notices.show(ctx, who); changed()
        // They are on the line right now, so what waits for them will get through.
        go(who, true)
    }

    override fun text(who: String, text: Said.Text): Boolean {
        if (!friend(who)) return false
        if (store.add(Note(who, text.id, false, min(text.at, System.currentTimeMillis()), Mark.NEW, text.seconds, null, text.text))) arrived(who)
        return true
    }

    private val coming = ConcurrentHashMap<String, Said.File>()

    override fun file(who: String, file: Said.File): Long? {
        if (!friend(who)) return null
        if (store.has(who, file.id)) return file.size
        // Nobody may fill the phone with halves.
        val stored = store.file(who, file.id)
        if (stored.size == 0L && (store.halves(who) >= 8 || ctx.filesDir.usableSpace < 300L * 1024 * 1024)) throw java.io.IOException("no room")
        if (stored.size > file.size) store.dropFile(who, file.id)
        if (stored.size == file.size) return if (finish(who, file)) file.size else null
        stored.dropRest()
        coming["$who ${file.id}"] = file
        return stored.size
    }

    override fun piece(who: String, piece: Said.Piece): Desk.Piece {
        val file = coming["$who ${piece.id}"] ?: return Desk.Piece.BAD
        if (!friend(who)) return Desk.Piece.BAD
        val stored = store.file(who, piece.id)
        val now = piece.from + piece.data.size
        if (piece.from != stored.size || now > file.size || (piece.data.size != Wire.PIECE && now != file.size)) return Desk.Piece.BAD
        stored.append(piece.data)
        if (now < file.size) return Desk.Piece.MORE
        return if (finish(who, file)) Desk.Piece.DONE else Desk.Piece.BAD
    }

    private fun finish(who: String, file: Said.File): Boolean {
        coming.remove("$who ${file.id}")
        if (!store.file(who, file.id).sha256().contentEquals(file.sha256)) { store.dropFile(who, file.id); return false }
        if (store.add(Note(who, file.id, false, min(file.at, System.currentTimeMillis()), Mark.NEW, file.seconds, file.kind, ""))) arrived(who)
        return true
    }

    override fun seen(who: String, ids: List<Id>) { store.readByOther(who, ids); changed() }

    override fun turn(who: String, line: Talk.Line) {
        // Our own attempt from before they came back would only hang.
        dialing.remove(who)?.let { s -> runCatching { s.shutdownInput() } }
        for (i in 1..20) {
            if (busy.add(who)) {
                try { store.person(who)?.takeIf { it.bond == Bond.FRIEND }?.let { deliver(it, line) } } finally { busy.remove(who) }
                return
            }
            Thread.sleep(100)
        }
    }

    // ---- what the owner does ----

    /** A new code for one person. Null until Tor has made our address. */
    fun invite(): Invite? {
        val host = tor.host ?: return null
        store.people().filter { it.bond == Bond.INVITED }.drop(4).forEach { remove(it.id) }
        val id = Talk.id().toString()
        val (door, lock) = tor.newDoor()
        val key = Talk.secret()
        store.put(Friend(id, Bond.INVITED, "", "", ByteArray(0), ByteArray(0), key, 0, false, System.currentTimeMillis(), false))
        tor.letIn(id, lock)
        changed()
        return Invite(host, key, door)
    }

    /** What was wrong, or null. */
    fun accept(invite: Invite): String? {
        val host = tor.host ?: return "Tor is still starting. Try again in a moment."
        if (invite.host == host) return "This is your own code"
        if (store.people().any { it.host == invite.host }) return "You already added this person"
        val id = Talk.id().toString()
        val (door, lock) = tor.newDoor()
        prefs.edit().putString("door $id", java.util.Base64.getEncoder().encodeToString(door)).commit()
        store.put(Friend(id, Bond.ASKING, "", invite.host, invite.key, invite.door, Talk.secret(), 0, false, System.currentTimeMillis(), false))
        tor.letIn(id, lock)
        tor.open(invite.host, invite.door)
        changed(); go(id, true)
        return null
    }

    fun sayYes(who: String) { store.person(who)?.takeIf { it.bond == Bond.WANTS }?.let { store.put(it.with(bond = Bond.FRIEND, tellYes = true)) }; Notices.clear(ctx, who); changed(); go(who, true) }

    fun remove(who: String) {
        val f = store.person(who) ?: return
        store.drop(who)
        prefs.edit().remove("door $who").remove("asked $who").apply()
        again.remove(who)?.cancel(false)
        if (f.host.isNotEmpty()) tor.forget(f.host)
        tor.shutOut(who)
        Notices.clear(ctx, who); changed()
    }

    fun send(who: String, text: String) { add(who, null, text.take(5_000)) }
    fun send(who: String, kind: Kind, data: ByteArray) {
        require(data.size in 1..Wire.MAX_FILE.toInt()) { "This is too large" }
        add(who, kind, "") { id -> store.file(who, id).run { for (at in data.indices step Wire.PIECE) append(data.copyOfRange(at, min(data.size, at + Wire.PIECE))) } }
    }
    private fun add(who: String, kind: Kind?, text: String, first: (Id) -> Unit = {}) {
        val f = store.person(who)?.takeIf { it.bond == Bond.FRIEND } ?: return
        val id = Talk.id()
        first(id)
        store.add(Note(who, id, true, System.currentTimeMillis(), Mark.WAITING, f.seconds, kind, text))
        changed(); go(who, true)
    }

    fun looksAt(who: String) { if (store.seen(who)) { changed(); go(who, true) }; Notices.clear(ctx, who) }
    fun change(who: String, seconds: Int? = null, muted: Boolean? = null, name: String? = null) {
        store.person(who)?.let { store.put(it.with(seconds = seconds ?: it.seconds, muted = muted ?: it.muted, name = name?.let(::clean) ?: it.name)) }; changed()
    }

    private fun clean(s: String) = s.filter { it.category != CharCategory.CONTROL && it.category != CharCategory.FORMAT }.trim().take(40).ifEmpty { "No name" }

    companion object {
        private const val DAY = 86_400_000L
        private val WAITS = longArrayOf(20, 40, 60, 120, 300, 600, 900)
        @Volatile private var one: Echo? = null
        fun of(c: Context) = one ?: synchronized(this) { one ?: Echo(c.applicationContext).also { one = it } }
    }
}

internal fun Friend.with(
    bond: Bond = this.bond, name: String = this.name, host: String = this.host, key: ByteArray = this.key, door: ByteArray = this.door,
    seconds: Int = this.seconds, muted: Boolean = this.muted, tellYes: Boolean = this.tellYes,
) = Friend(id, bond, name, host, key, door, theirKey, seconds, muted, since, tellYes)
