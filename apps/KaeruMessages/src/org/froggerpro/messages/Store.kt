// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.SystemClock
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import java.util.concurrent.ConcurrentHashMap
import org.froggerpro.messages.core.MmsMessage
import org.froggerpro.messages.core.MmsPart
import org.froggerpro.messages.core.Texts

class Person(val address: String, val name: String?) {
    val label get() = name ?: address.ifEmpty { "Unknown sender" }
}

class Chat(
    val id: Long, val people: List<Person>, val date: Long, val snippet: String, val unread: Int,
    val pinned: Boolean, val muted: Boolean, val archived: Boolean, val draft: String,
) {
    val title get() = people.joinToString { it.label }.ifEmpty { "Unknown sender" }
}

enum class State { RECEIVED, SENDING, SENT, DELIVERED, FAILED, UNSURE, WAITING, FETCHING }

class PartRow(val id: Long, val type: String, val text: String, val name: String) {
    val uri: Uri get() = Uri.parse("content://mms/part/$id")
}

class Item(
    val id: Long, val mms: Boolean, val chat: Long, val mine: Boolean, val text: String, val date: Long, val state: State, val sub: Int,
    val unread: Boolean, val from: Person? = null, val parts: List<PartRow> = emptyList(), val size: Long = 0, val expires: Long = 0,
) {
    val key get() = (if (mms) "m" else "s") + id
}

/** All messages stay in Android's own message store, so another app can take over at any time. */
object Store {
    private val THREADS: Uri = Uri.parse("content://mms-sms/conversations")
    private val PARTS: Uri = Uri.parse("content://mms/part")
    private const val BOX_FAILED = 5
    private const val FROM = 137
    private const val TO = 151
    private const val CC = 130

    /** States of a waiting picture message, as Android's first messaging app defined them. */
    const val FETCH_RUNNING = 0x81
    const val FETCH_FAILED = 0x82

    private val names = ConcurrentHashMap<String, Person>()
    fun forgetNames() = names.clear()

    private fun <T> Cursor?.list(row: (Cursor) -> T?): List<T> = this?.use { c -> buildList { while (c.moveToNext()) row(c)?.let { add(it) } } }.orEmpty()
    private fun Cursor.str(i: Int) = getString(i).orEmpty()

    private fun prefs(c: Context) = c.getSharedPreferences("chats", Context.MODE_PRIVATE)
    private fun marked(c: Context, what: String) = prefs(c).getStringSet(what, emptySet()).orEmpty()
    fun mark(c: Context, what: String, chat: Long, on: Boolean) {
        val now = marked(c, what)
        prefs(c).edit().putStringSet(what, if (on) now + "$chat" else now - "$chat").apply()
    }
    fun isMarked(c: Context, what: String, chat: Long) = "$chat" in marked(c, what)
    fun draft(c: Context, chat: Long) = prefs(c).getString("draft$chat", "").orEmpty()
    fun setDraft(c: Context, chat: Long, text: String) =
        prefs(c).edit().apply { if (text.isBlank()) remove("draft$chat") else putString("draft$chat", text) }.apply()

    fun person(c: Context, address: String): Person = names.getOrPut(address) {
        val name = if (address.none(Char::isDigit) || '@' in address) null else runCatching {
            c.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address)), arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        Person(address, name?.takeIf { it.isNotBlank() })
    }

    // ---- reading ----

    private fun addresses(c: Context): Map<Long, String> =
        c.contentResolver.query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address"), null, null, null)
            .list { it.getLong(0) to it.str(1) }.toMap()

    private fun people(c: Context, ids: String, book: Map<Long, String>) =
        ids.split(' ').mapNotNull { it.toLongOrNull()?.let(book::get) }.map { person(c, it) }

    fun chats(c: Context): List<Chat> {
        val r = c.contentResolver
        val unread = HashMap<Long, Int>()
        r.query(Sms.CONTENT_URI, arrayOf("thread_id"), "read=0 AND type=1", null, null).list { it.getLong(0) }.forEach { unread.merge(it, 1, Int::plus) }
        r.query(Mms.CONTENT_URI, arrayOf("thread_id"), "read=0 AND msg_box=1 AND m_type IN (130,132)", null, null).list { it.getLong(0) }.forEach { unread.merge(it, 1, Int::plus) }
        val book = addresses(c)
        val pinned = marked(c, "pinned"); val muted = marked(c, "muted"); val archived = marked(c, "archived")
        return r.query(
            THREADS.buildUpon().appendQueryParameter("simple", "true").build(),
            arrayOf("_id", "date", "message_count", "recipient_ids", "snippet", "snippet_cs"), null, null, "date DESC",
        ).list { q ->
            val id = q.getLong(0)
            val draft = draft(c, id)
            if (q.getInt(2) == 0 && draft.isEmpty()) return@list null
            val text = q.str(4).let { if (q.getInt(5) != 0) fromStore(it, q.getInt(5)) else it }
            Chat(id, people(c, q.str(3), book), q.getLong(1), text.ifBlank { pictureText(c, id) }, unread[id] ?: 0,
                "$id" in pinned, "$id" in muted, "$id" in archived, draft)
        }.sortedByDescending { it.pinned }
    }

    private fun pictureText(c: Context, chat: Long): String {
        val id = c.contentResolver.query(Mms.CONTENT_URI, arrayOf("_id"), "thread_id=? AND m_type IN (128,130,132)", arrayOf("$chat"), "date DESC LIMIT 1")
            .list { it.getLong(0) }.firstOrNull() ?: return ""
        return parts(c, listOf(id))[id].orEmpty().filter { it.type == "text/plain" }.joinToString(" ") { it.text }.ifBlank { "Picture message" }
    }

    fun peopleOf(c: Context, chat: Long): List<Person> {
        val ids = c.contentResolver.query(THREADS.buildUpon().appendQueryParameter("simple", "true").build(), arrayOf("recipient_ids"), "_id=?", arrayOf("$chat"), null)
            .list { it.str(0) }.firstOrNull() ?: return emptyList()
        return people(c, ids, addresses(c))
    }

    private fun parts(c: Context, mids: List<Long>): Map<Long, List<PartRow>> = mids.chunked(200).flatMap { some ->
        c.contentResolver.query(PARTS, arrayOf("_id", "mid", "ct", "text", "name", "cl", "fn"), "mid IN (${some.joinToString()}) AND ct!='application/smil'", null, "_id")
            .list { q -> q.getLong(1) to PartRow(q.getLong(0), q.str(2).lowercase(), q.str(3), q.str(4).ifEmpty { q.str(5) }.ifEmpty { q.str(6) }) }
    }.groupBy({ it.first }, { it.second })

    private fun sender(c: Context, id: Long): Person? = c.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address"), "type=$FROM", null, null)
        .list { it.str(0) }.firstOrNull()?.takeIf { it != "insert-address-token" }?.let { person(c, it) }

    /** Newest first. */
    fun items(c: Context, chat: Long, limit: Int): List<Item> = (smsItems(c, "thread_id=?", arrayOf("$chat"), limit) + mmsItems(c, "thread_id=?", arrayOf("$chat"), limit))
        .sortedByDescending { it.date }.take(limit)

    fun sms(c: Context, id: Long) = smsItems(c, "_id=?", arrayOf("$id"), 1).firstOrNull()
    fun mms(c: Context, id: Long) = mmsItems(c, "_id=?", arrayOf("$id"), 1).firstOrNull()

    private fun bootTime() = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    private fun smsItems(c: Context, where: String, args: Array<String>, limit: Int): List<Item> = c.contentResolver.query(
        Sms.CONTENT_URI, arrayOf("_id", "thread_id", "type", "body", "date", "status", "sub_id", "read", "address"), "($where) AND type!=3", args, "date DESC LIMIT $limit",
    ).list { q ->
        val type = q.getInt(2)
        val date = q.getLong(4)
        val state = when (type) {
            Sms.MESSAGE_TYPE_INBOX -> State.RECEIVED
            Sms.MESSAGE_TYPE_SENT -> if (q.getInt(5) == Sms.STATUS_COMPLETE) State.DELIVERED else State.SENT
            Sms.MESSAGE_TYPE_FAILED -> State.FAILED
            else -> if (date < bootTime()) State.FAILED else State.SENDING // a restart ends every attempt
        }
        Item(q.getLong(0), false, q.getLong(1), type != Sms.MESSAGE_TYPE_INBOX, q.str(3), date, state, q.getInt(6), q.getInt(7) == 0, person(c, q.str(8)))
    }

    private fun mmsItems(c: Context, where: String, args: Array<String>, limit: Int): List<Item> {
        class Row(val id: Long, val chat: Long, val box: Int, val date: Long, val kind: Int, val st: Int, val sub: Int, val unread: Boolean, val subject: String, val size: Long, val expires: Long)
        val rows = c.contentResolver.query(
            Mms.CONTENT_URI, arrayOf("_id", "thread_id", "msg_box", "date", "m_type", "st", "sub_id", "read", "sub", "sub_cs", "m_size", "exp"),
            "($where) AND m_type IN (128,130,132) AND msg_box!=3", args, "date DESC LIMIT $limit",
        ).list { q -> Row(q.getLong(0), q.getLong(1), q.getInt(2), q.getLong(3) * 1000, q.getInt(4), q.getInt(5), q.getInt(6), q.getInt(7) == 0, fromStore(q.str(8), q.getInt(9)), q.getLong(10), q.getLong(11)) }
        val parts = parts(c, rows.map { it.id })
        return rows.map { r ->
            val mine = r.box != Mms.MESSAGE_BOX_INBOX
            val state = when {
                r.kind == 130 -> if (r.st == FETCH_RUNNING && fetchStarted(c, r.id) > maxOf(bootTime(), System.currentTimeMillis() - 10 * 60_000)) State.FETCHING else State.WAITING
                !mine -> State.RECEIVED
                r.box == Mms.MESSAGE_BOX_SENT -> State.SENT
                (r.box == BOX_FAILED && isMarked(c, "unsure", r.id)) || (r.box != BOX_FAILED && r.date < bootTime()) -> State.UNSURE
                r.box == BOX_FAILED -> State.FAILED
                else -> State.SENDING
            }
            val own = parts[r.id].orEmpty()
            val text = (listOf(r.subject) + own.filter { it.type == "text/plain" }.map { it.text }).filter { it.isNotBlank() }.joinToString("\n")
            Item(r.id, true, r.chat, mine, text, r.date, state, r.sub, r.unread, if (mine) null else sender(c, r.id), own.filter { it.type != "text/plain" }, r.size, r.expires)
        }
    }

    private fun fetchStarted(c: Context, id: Long) = prefs(c).getLong("fetch$id", 0)

    fun search(c: Context, words: String): List<Item> {
        val like = "%" + words.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val mids = c.contentResolver.query(PARTS, arrayOf("mid"), "ct='text/plain' AND text LIKE ? ESCAPE '\\'", arrayOf(like), "_id DESC").list { it.getLong(0) }.distinct().take(50)
        return (smsItems(c, "body LIKE ? ESCAPE '\\'", arrayOf(like), 50) + (if (mids.isEmpty()) emptyList() else mmsItems(c, "_id IN (${mids.joinToString()})", emptyArray(), 50)))
            .sortedByDescending { it.date }
    }

    // ---- changing ----

    fun setRead(c: Context, chat: Long) {
        val v = ContentValues().apply { put("read", 1); put("seen", 1) }
        runCatching {
            c.contentResolver.update(Sms.CONTENT_URI, v, "thread_id=? AND read=0", arrayOf("$chat"))
            c.contentResolver.update(Mms.CONTENT_URI, v, "thread_id=? AND read=0", arrayOf("$chat"))
        }
    }

    fun setUnread(c: Context, item: Item) {
        c.contentResolver.update(uri(item), ContentValues().apply { put("read", 0) }, null, null)
    }

    fun uri(item: Item): Uri = ContentUris.withAppendedId(if (item.mms) Mms.CONTENT_URI else Sms.CONTENT_URI, item.id)

    fun delete(c: Context, item: Item) { if (item.mms) mark(c, "unsure", item.id, false); c.contentResolver.delete(uri(item), null, null) }

    fun deleteChat(c: Context, chat: Long) {
        c.contentResolver.delete(ContentUris.withAppendedId(THREADS, chat), null, null)
        for (m in listOf("pinned", "muted", "archived")) mark(c, m, chat, false)
        setDraft(c, chat, "")
    }

    fun chatWith(c: Context, people: Collection<String>): Long = 
        Telephony.Threads.getOrCreateThreadId(c, people.filter { it.isNotBlank() }.toSet().ifEmpty { setOf("Unknown") })

    fun addSms(c: Context, type: Int, address: String, body: String, sub: Int, sent: Long = 0, center: String? = null, unread: Boolean = false, status: Int = Sms.STATUS_NONE): Uri? =
        c.contentResolver.insert(Sms.CONTENT_URI, ContentValues().apply {
            put("address", address); put("body", body); put("type", type); put("date", System.currentTimeMillis()); put("date_sent", sent)
            put("read", if (unread) 0 else 1); put("seen", if (unread) 0 else 1); put("sub_id", sub); put("status", status)
            put("thread_id", chatWith(c, listOf(address)))
            if (center != null) put("service_center", center)
        })

    fun setSms(c: Context, id: Long, type: Int, error: Int = 0, only: Int? = null): Boolean = c.contentResolver.update(
        ContentUris.withAppendedId(Sms.CONTENT_URI, id), ContentValues().apply { put("type", type); put("error_code", error) }, only?.let { "type=$it" }, null,
    ) > 0

    fun setSmsStatus(c: Context, id: Long, status: Int) {
        c.contentResolver.update(ContentUris.withAppendedId(Sms.CONTENT_URI, id), ContentValues().apply { put("status", status) }, null, null)
    }

    /** A new time, so a message that is sent once more moves to the end of the chat. */
    fun touch(c: Context, item: Item) {
        val now = System.currentTimeMillis()
        c.contentResolver.update(uri(item), ContentValues().apply { put("date", if (item.mms) now / 1000 else now) }, null, null)
    }

    fun setMms(c: Context, id: Long, values: ContentValues) { c.contentResolver.update(ContentUris.withAppendedId(Mms.CONTENT_URI, id), values, null, null) }

    fun setFetch(c: Context, id: Long, state: Int) {
        prefs(c).edit().apply { if (state == FETCH_RUNNING) putLong("fetch$id", System.currentTimeMillis()) else remove("fetch$id") }.apply()
        setMms(c, id, ContentValues().apply { put("st", state) })
    }

    /** The number a message was sent with. Using it again lets the network recognise a copy. */
    fun transaction(c: Context, id: Long): String =
        c.contentResolver.query(Mms.CONTENT_URI, arrayOf("tr_id"), "_id=?", arrayOf("$id"), null).list { it.str(0) }.firstOrNull().orEmpty()

    /** Where the waiting message lies, and its transaction. */
    fun waiting(c: Context, id: Long): Pair<String, String>? =
        c.contentResolver.query(Mms.CONTENT_URI, arrayOf("ct_l", "tr_id"), "_id=? AND m_type=130", arrayOf("$id"), null).list { it.str(0) to it.str(1) }.firstOrNull()

    /** Networks announce a message again until it was answered. Gives its id and whether it has been fetched. */
    fun known(c: Context, location: String): Pair<Long, Boolean>? =
        c.contentResolver.query(Mms.CONTENT_URI, arrayOf("_id", "m_type"), "ct_l=? AND m_type IN (130,132)", arrayOf(location), "m_type DESC").list { it.getLong(0) to (it.getInt(1) == 132) }.firstOrNull()

    /** PduPersister's way: the bytes of the text, one letter per byte, next to the number of their charset. */
    private fun toStore(s: String) = String(s.toByteArray(), Charsets.ISO_8859_1)
    private fun fromStore(s: String, charset: Int): String =
        if (charset == 0 || s.any { it.code > 255 }) s else org.froggerpro.messages.core.Mms.decode(s.toByteArray(Charsets.ISO_8859_1), charset)

    /** Stores a whole picture message or, if anything goes wrong, nothing. */
    fun addMms(c: Context, box: Int, m: MmsMessage, people: Collection<String>, sub: Int, unread: Boolean): Long {
        val r = c.contentResolver
        val chat = chatWith(c, people)
        val uri = r.insert(Mms.CONTENT_URI, ContentValues().apply {
            put("thread_id", chat); put("msg_box", box); put("m_type", m.kind); put("v", 18); put("sub_id", sub)
            put("date", System.currentTimeMillis() / 1000); put("date_sent", m.date)
            put("read", if (unread) 0 else 1); put("seen", if (unread) 0 else 1)
            put("tr_id", m.transaction); put("m_id", m.messageId); put("m_cls", "personal")
            put("m_size", if (m.size > 0) m.size else m.parts.sumOf { it.data.size.toLong() })
            if (m.subject.isNotEmpty()) { put("sub", toStore(m.subject)); put("sub_cs", 106) }
            if (m.location.isNotEmpty()) put("ct_l", m.location)
            if (m.expires > 0) put("exp", m.expires)
            put("ct_t", "application/vnd.wap.multipart.related")
        }) ?: throw IllegalStateException("The message store refused the message")
        val id = ContentUris.parseId(uri)
        try {
            fun address(a: String, type: Int) = r.insert(Uri.parse("content://mms/$id/addr"), ContentValues().apply { put("address", a); put("type", type); put("charset", 106) })
            address(m.from.ifEmpty { "insert-address-token" }, FROM)
            m.to.forEach { address(it, TO) }
            m.cc.forEach { address(it, CC) }
            m.parts.forEachIndexed { i, p ->
                val part = r.insert(Uri.parse("content://mms/$id/part"), ContentValues().apply {
                    put("mid", id); put("ct", p.type); put("seq", i); put("name", p.name); put("cl", p.name); put("cid", "<${p.id.ifEmpty { "part$i" }}>")
                    if (p.isText || p.type == "application/smil") { put("text", p.text); put("chset", 106) }
                }) ?: throw IllegalStateException("The message store refused a part")
                if (!p.isText && p.type != "application/smil") (r.openOutputStream(part) ?: throw IllegalStateException("No room for a part")).use { it.write(p.data) }
            }
        } catch (e: Exception) {
            runCatching { r.delete(uri, null, null) }
            throw e
        }
        return id
    }

    fun data(c: Context, part: PartRow): ByteArray = c.contentResolver.openInputStream(part.uri)?.use { it.readBytes() } ?: ByteArray(0)

    /** Everything needed to send a stored message again. */
    fun toSend(c: Context, id: Long): Pair<List<String>, List<MmsPart>> {
        val to = c.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address"), "type=$TO", null, null).list { it.str(0) }
        return to to parts(c, listOf(id))[id].orEmpty().map { p -> MmsPart(p.type, if (p.type == "text/plain") p.text.toByteArray() else data(c, p), p.name) }
    }

    /** The chat a fetched message belongs to: everybody in it except this phone. */
    fun others(m: MmsMessage, own: List<String>): List<String> {
        val rest = (m.to + m.cc).filter { a -> own.none { Texts.sameNumber(it, a) } && !Texts.sameNumber(a, m.from) }
        return if (m.to.size + m.cc.size <= 1) listOf(m.from) else (listOf(m.from) + rest).distinct()
    }
}
