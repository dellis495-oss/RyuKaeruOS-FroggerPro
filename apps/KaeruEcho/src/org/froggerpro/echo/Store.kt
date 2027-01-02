// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import org.froggerpro.echo.core.Id
import org.froggerpro.echo.core.Kind
import org.froggerpro.echo.core.Sealed
import org.froggerpro.echo.core.SealedFile
import org.froggerpro.echo.core.Talk
import org.json.JSONObject

/** INVITED: our code is out, nobody used it yet. WANTS: someone used it and waits for us. ASKING: we wait for them. */
internal enum class Bond { INVITED, WANTS, ASKING, FRIEND }

/** [host], [key], [door]: how we reach them. [theirKey]: how they prove themselves to us. */
internal class Friend(
    val id: String, val bond: Bond, val name: String, val host: String, val key: ByteArray, val door: ByteArray, val theirKey: ByteArray,
    val seconds: Int, val muted: Boolean, val since: Long,
    /** They still have to be told that we said yes. */
    val tellYes: Boolean,
)

internal enum class Mark { WAITING, DELIVERED, READ, REFUSED, NEW, SEEN, TOLD }

/** [kind] null: text. */
internal class Note(val who: String, val id: Id, val mine: Boolean, val at: Long, val mark: Mark, val seconds: Int, val kind: Kind?, val text: String)

internal class Store(private val ctx: Context) {
    private val sealed by lazy { Sealed(dataKey()) }
    private val files = File(ctx.filesDir, "f").apply { mkdirs() }
    private val helper = object : SQLiteOpenHelper(ctx, "echo", null, 1) {
        // Each connection needs both. execSQL can't do it, because the first one answers with a value.
        override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging(); db.execPerConnectionSQL("PRAGMA secure_delete=ON", null); db.execPerConnectionSQL("PRAGMA synchronous=FULL", null) }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE people(id TEXT PRIMARY KEY, bond INTEGER NOT NULL, about BLOB NOT NULL, seconds INTEGER NOT NULL DEFAULT 0, muted INTEGER NOT NULL DEFAULT 0, since INTEGER NOT NULL, yes INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE notes(n INTEGER PRIMARY KEY, who TEXT NOT NULL, id TEXT NOT NULL, mine INTEGER NOT NULL, at INTEGER NOT NULL, mark INTEGER NOT NULL, seconds INTEGER NOT NULL, ends INTEGER NOT NULL DEFAULT 0, kind INTEGER NOT NULL, text BLOB NOT NULL, UNIQUE(who, id))")
            db.execSQL("CREATE INDEX open ON notes(mark)")
        }
        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) = Unit
    }
    private val db get() = helper.writableDatabase

    // ---- the key ----

    private fun dataKey(): ByteArray {
        val place = File(ctx.noBackupFilesDir, "k")
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (place.exists()) {
            val b = place.readBytes()
            return Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, ks.getKey(ALIAS, null), GCMParameterSpec(128, b, 0, 12)); doFinal(b, 12, b.size - 12) }
        }
        if (!ks.containsAlias(ALIAS)) try { make(true) } catch (_: StrongBoxUnavailableException) { make(false) }
        val key = Talk.secret()
        val locked = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, ks.getKey(ALIAS, null)); iv + doFinal(key) }
        val new = File(place.path + "n")
        new.outputStream().use { it.write(locked); it.fd.sync() }
        check(new.renameTo(place))
        return key
    }

    private fun make(chip: Boolean) {
        KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).setIsStrongBoxBacked(chip).build())
            generateKey()
        }
    }

    // ---- people ----

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun about(f: Friend) = sealed.close("p ${f.id}", JSONObject().put("n", f.name).put("h", f.host).put("k", b64(f.key)).put("d", b64(f.door)).put("t", b64(f.theirKey)).toString().toByteArray())

    private fun friend(c: Cursor): Friend {
        val id = c.getString(0)
        val j = JSONObject(String(sealed.open("p $id", c.getBlob(2))))
        fun b(k: String) = Base64.getDecoder().decode(j.getString(k))
        return Friend(id, Bond.entries[c.getInt(1)], j.getString("n"), j.getString("h"), b("k"), b("d"), b("t"), c.getInt(3), c.getInt(4) == 1, c.getLong(5), c.getInt(6) == 1)
    }

    fun people(): List<Friend> = db.rawQuery("SELECT id, bond, about, seconds, muted, since, yes FROM people ORDER BY since", null).use { c -> buildList { while (c.moveToNext()) add(friend(c)) } }
    fun person(id: String): Friend? = db.rawQuery("SELECT id, bond, about, seconds, muted, since, yes FROM people WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) friend(it) else null }

    fun put(f: Friend) {
        db.insertWithOnConflict("people", null, ContentValues().apply {
            put("id", f.id); put("bond", f.bond.ordinal); put("about", about(f)); put("seconds", f.seconds); put("muted", if (f.muted) 1 else 0); put("since", f.since); put("yes", if (f.tellYes) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it >= 0) }
    }

    fun drop(id: String) {
        db.rawQuery("SELECT id FROM notes WHERE who=? AND kind>=0", arrayOf(id)).use { while (it.moveToNext()) place(id, it.getString(0)).delete() }
        files.listFiles { f -> f.name.startsWith("$id-") }?.forEach { it.delete() }
        db.delete("notes", "who=?", arrayOf(id)); db.delete("people", "id=?", arrayOf(id))
    }

    // ---- messages ----

    /** False when it is here already. */
    fun add(n: Note): Boolean = db.insertWithOnConflict("notes", null, ContentValues().apply {
        put("who", n.who); put("id", "${n.id}"); put("mine", if (n.mine) 1 else 0); put("at", n.at); put("mark", n.mark.ordinal); put("seconds", n.seconds)
        put("kind", n.kind?.ordinal ?: -1); put("text", sealed.close("m ${n.who} ${n.id}", n.text.toByteArray()))
    }, SQLiteDatabase.CONFLICT_IGNORE) >= 0

    private fun note(c: Cursor): Note {
        val who = c.getString(0); val id = c.getString(1)
        return Note(who, Id.of(id), c.getInt(2) == 1, c.getLong(3), Mark.entries[c.getInt(4)], c.getInt(5), Kind.entries.getOrNull(c.getInt(6)), String(sealed.open("m $who $id", c.getBlob(7))))
    }
    private fun notes(where: String, vararg args: String) =
        db.rawQuery("SELECT who, id, mine, at, mark, seconds, kind, text FROM notes WHERE $where", args).use { c -> buildList { while (c.moveToNext()) add(note(c)) } }

    /** Newest first. */
    fun chat(who: String, limit: Int) = notes("who=? ORDER BY n DESC LIMIT $limit", who)
    fun last(who: String) = chat(who, 1).firstOrNull()
    fun fresh(who: String): Int = db.rawQuery("SELECT count(*) FROM notes WHERE who=? AND mark=${Mark.NEW.ordinal}", arrayOf(who)).use { it.moveToFirst(); it.getInt(0) }
    fun waiting(who: String) = notes("who=? AND mark=${Mark.WAITING.ordinal} ORDER BY n", who)
    fun has(who: String, id: Id) = db.rawQuery("SELECT 1 FROM notes WHERE who=? AND id=?", arrayOf(who, "$id")).use { it.moveToFirst() }
    fun untold(who: String) = db.rawQuery("SELECT id FROM notes WHERE who=? AND mark=${Mark.SEEN.ordinal} LIMIT 1000", arrayOf(who)).use { c -> buildList { while (c.moveToNext()) add(Id.of(c.getString(0))) } }

    fun mark(who: String, id: Id, from: Mark, to: Mark) {
        // The time of a message that erases itself runs from the moment it was read.
        val end = if (to == Mark.SEEN || to == Mark.READ) ", ends=CASE WHEN seconds>0 AND ends=0 THEN ${System.currentTimeMillis()}+seconds*1000 ELSE ends END" else ""
        db.execSQL("UPDATE notes SET mark=${to.ordinal}$end WHERE who=? AND id=? AND mark=${from.ordinal}", arrayOf(who, "$id"))
    }

    /** The other one has read our message, which also means that it arrived. */
    fun readByOther(who: String, ids: List<Id>) = ids.forEach { mark(who, it, Mark.WAITING, Mark.READ); mark(who, it, Mark.DELIVERED, Mark.READ) }

    fun seen(who: String): Boolean {
        val n = db.compileStatement("UPDATE notes SET mark=${Mark.SEEN.ordinal}, ends=CASE WHEN seconds>0 THEN ${System.currentTimeMillis()}+seconds*1000 ELSE 0 END WHERE who=? AND mark=${Mark.NEW.ordinal}").apply { bindString(1, who) }.executeUpdateDelete()
        return n > 0
    }

    fun erase(who: String, id: Id) { place(who, "$id").delete(); db.delete("notes", "who=? AND id=?", arrayOf(who, "$id")) }

    /** Erases what has run out. True when something did. */
    fun sweep(): Boolean {
        // Without an answer that it was read, our own copy goes a week after sending.
        val late = System.currentTimeMillis() - 7 * 86_400_000L
        val gone = notes("(ends>0 AND ends<?) OR (seconds>0 AND ends=0 AND mark=${Mark.DELIVERED.ordinal} AND at<?)", "${System.currentTimeMillis()}", "$late")
        gone.forEach { erase(it.who, it.id) }
        return gone.isNotEmpty()
    }

    // ---- photos and voice ----

    private fun place(who: String, id: String) = File(files, "$who-$id")
    fun file(who: String, id: Id) = SealedFile(sealed, place(who, "$id"), "f $who $id")
    fun dropFile(who: String, id: Id) { place(who, "$id").delete() }

    /** Half a file from someone who never came back is kept for a week. */
    fun dropHalves() {
        val known = db.rawQuery("SELECT who||'-'||id FROM notes WHERE kind>=0", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
        files.listFiles()?.filter { it.name !in known && it.lastModified() < System.currentTimeMillis() - 7 * 86_400_000L }?.forEach { it.delete() }
    }
    fun halves(who: String) = files.listFiles { f -> f.name.startsWith("$who-") }.orEmpty().count { f -> !has(who, Id.of(f.name.substringAfter('-'))) }

    /** Nothing can be opened any more once the key is gone. The app has to end afterwards. */
    fun erase() {
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
        File(ctx.noBackupFilesDir, "k").delete(); files.deleteRecursively(); helper.close(); ctx.deleteDatabase("echo")
    }

    private companion object { const val ALIAS = "echo" }
}
