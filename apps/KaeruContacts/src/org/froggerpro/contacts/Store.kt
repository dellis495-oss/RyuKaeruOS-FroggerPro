// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.contacts

import android.accounts.Account
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.AggregationExceptions
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.Relation
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import android.provider.SimPhonebookContract
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import org.froggerpro.contacts.core.Book
import org.froggerpro.contacts.core.Card
import org.froggerpro.contacts.core.Entry
import org.xmlpull.v1.XmlPullParser

/** One line of the list, with everything the search looks at. */
class Person(val id: Long, val lookup: String, val name: String, val starred: Boolean, val photo: String?, val photoId: Long, val numbers: List<String>, val emails: List<String>, val more: List<String>) {
    val uri: Uri get() = Contacts.getLookupUri(id, lookup)
    val letter = Book.letter(name)
}

/** One data row of Android's contact store, as far as this app shows and edits it. */
data class Field(val mime: String, val value: String = "", val type: Int = 0, val label: String = "", val extra: String = "", val id: Long = 0, val raw: Long = 0, val preferred: Boolean = false, val writable: Boolean = true)

class Raw(val id: Long, val type: String?, val account: String?, val writable: Boolean)

class Detail(
    val uri: Uri, val id: Long, val lookup: String, val name: String, val starred: Boolean, val photo: String?, val ringtone: String?, val voicemail: Boolean,
    val fields: List<Field>, val raws: List<Raw>,
) { fun all(mime: String) = fields.filter { it.mime == mime } }

/** What the edit page works on. */
class Draft(val from: Detail?, val name: String, val fields: List<Field>, val photo: ByteArray? = null, val photoGone: Boolean = false, val account: Account? = null)

object Store {
    private fun Context.rows(uri: Uri, columns: Array<String>, where: String? = null, args: Array<String>? = null, order: String? = null, each: (android.database.Cursor) -> Unit) {
        contentResolver.query(uri, columns, where, args, order)?.use { while (it.moveToNext()) each(it) }
    }

    // ---- reading ----

    fun people(c: Context): List<Person> {
        val numbers = HashMap<Long, ArrayList<String>>()
        val emails = HashMap<Long, ArrayList<String>>()
        val more = HashMap<Long, ArrayList<String>>()
        c.rows(Data.CONTENT_URI, arrayOf(Data.CONTACT_ID, Data.MIMETYPE, Data.DATA1, Data.DATA4), "${Data.MIMETYPE} IN (?,?,?,?)", arrayOf(Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE)) { q ->
            val id = q.getLong(0)
            val value = q.getString(2).orEmpty()
            when (q.getString(1)) {
                Phone.CONTENT_ITEM_TYPE -> numbers.getOrPut(id, ::ArrayList) += value
                Email.CONTENT_ITEM_TYPE -> emails.getOrPut(id, ::ArrayList) += value
                Organization.CONTENT_ITEM_TYPE -> more.getOrPut(id, ::ArrayList).let { it += value; it += q.getString(3).orEmpty() }
                else -> more.getOrPut(id, ::ArrayList) += value
            }
        }
        return buildList {
            c.rows(Contacts.CONTENT_URI, arrayOf(Contacts._ID, Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.STARRED, Contacts.PHOTO_THUMBNAIL_URI, Contacts.PHOTO_ID), order = Contacts.SORT_KEY_PRIMARY) { q ->
                val id = q.getLong(0)
                add(Person(id, q.getString(1).orEmpty(), q.getString(2).orEmpty().ifBlank { "No name" }, q.getInt(3) == 1, q.getString(4), q.getLong(5), numbers[id].orEmpty(), emails[id].orEmpty(), more[id].orEmpty()))
            }
        }
    }

    /** The contact an address of another app stands for. Only Android's own contact store counts. */
    fun find(c: Context, uri: Uri): Uri? {
        if (uri.scheme != "content" || uri.authority != ContactsContract.AUTHORITY) return null
        val cr = c.contentResolver
        return runCatching {
            when (uri.pathSegments.firstOrNull()) {
                "raw_contacts" -> RawContacts.getContactLookupUri(cr, uri)
                "data" -> Data.getContactLookupUri(cr, uri)
                "phone_lookup" -> uri.lastPathSegment?.let { byNumber(c, it) }
                "contacts" -> Contacts.lookupContact(cr, uri)
                else -> null
            }
        }.getOrNull()
    }

    fun byNumber(c: Context, number: String): Uri? = one(c, Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)), ContactsContract.PhoneLookup.CONTACT_ID)
    fun byEmail(c: Context, address: String): Uri? = one(c, Uri.withAppendedPath(Email.CONTENT_LOOKUP_URI, Uri.encode(address)), Email.CONTACT_ID)

    private fun one(c: Context, uri: Uri, id: String): Uri? {
        var found: Uri? = null
        c.rows(uri, arrayOf(id, "lookup")) { if (found == null) found = Contacts.getLookupUri(it.getLong(0), it.getString(1)) }
        return found
    }

    fun detail(c: Context, uri: Uri): Detail? {
        val at = find(c, uri) ?: return null
        val id = ContentUris.parseId(at)
        val edit = editableTypes(c)
        val raws = ArrayList<Raw>()
        c.rows(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.ACCOUNT_TYPE, RawContacts.ACCOUNT_NAME), "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0", arrayOf("$id"), RawContacts._ID) { q ->
            raws += Raw(q.getLong(0), q.getString(1), q.getString(2), isLocal(c, q.getString(1)) || q.getString(1) in edit)
        }
        val fields = ArrayList<Field>()
        c.rows(Data.CONTENT_URI, arrayOf(Data._ID, Data.RAW_CONTACT_ID, Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.DATA3, Data.DATA4, Data.IS_SUPER_PRIMARY), "${Data.CONTACT_ID}=?", arrayOf("$id"), "${Data.IS_SUPER_PRIMARY} DESC, ${Data._ID}") { q ->
            val mime = q.getString(2) ?: return@rows
            if (mime == Photo.CONTENT_ITEM_TYPE) return@rows
            val typed = mime in TYPED
            fields += Field(
                mime, q.getString(3).orEmpty(), if (typed) q.getInt(4) else 0, q.getString(5).orEmpty(), if (mime == Organization.CONTENT_ITEM_TYPE) q.getString(6).orEmpty() else "",
                q.getLong(0), q.getLong(1), q.getInt(7) == 1, raws.any { it.id == q.getLong(1) && it.writable },
            )
        }
        var found: Detail? = null
        c.rows(ContentUris.withAppendedId(Contacts.CONTENT_URI, id), arrayOf(Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.STARRED, Contacts.PHOTO_URI, Contacts.CUSTOM_RINGTONE, Contacts.SEND_TO_VOICEMAIL)) { q ->
            found = Detail(at, id, q.getString(0), q.getString(1).orEmpty(), q.getInt(2) == 1, q.getString(3), q.getString(4), q.getInt(5) == 1, fields, raws)
        }
        return found
    }

    // ---- accounts ----

    private fun isLocal(c: Context, type: String?) = type == null || type == RawContacts.getLocalAccountType(c)

    /** Accounts of other apps whose contacts may be edited. They say so themselves, in the same way as for Android's own contacts app. */
    private fun editableTypes(c: Context): Set<String> = runCatching {
        c.packageManager.queryIntentServices(Intent("android.content.SyncAdapter"), PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong())).mapNotNull { r ->
            val s = r.serviceInfo
            fun has(key: String, want: (XmlPullParser) -> String?): String? = s.loadXmlMetaData(c.packageManager, key)?.use { x ->
                while (x.next() != XmlPullParser.END_DOCUMENT) if (x.eventType == XmlPullParser.START_TAG) want(x)?.let { return@use it }
                null
            }
            val space = "http://schemas.android.com/apk/res/android"
            val type = has("android.content.SyncAdapter") { x -> if (x.getAttributeValue(space, "contentAuthority") == ContactsContract.AUTHORITY) x.getAttributeValue(space, "accountType") else null } ?: return@mapNotNull null
            val schema = { x: XmlPullParser -> if (x.name == "EditSchema") "yes" else null }
            type.takeIf { it == "com.google" || has("android.provider.CONTACTS_STRUCTURE", schema) != null }
        }.toSet()
    }.getOrDefault(emptySet())

    /** Where new contacts can go, besides the phone itself. */
    fun accounts(c: Context): List<Account> {
        val types = editableTypes(c)
        val out = LinkedHashSet<Account>()
        if (types.isNotEmpty()) for (uri in listOf(ContactsContract.Settings.CONTENT_URI, RawContacts.CONTENT_URI)) runCatching {
            c.rows(uri, arrayOf(RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE)) { q -> if (q.getString(1) in types) out += Account(q.getString(0) ?: return@rows, q.getString(1)) }
        }
        return out.toList()
    }

    private fun newRaw(c: Context, a: Account?) = ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
        .withValue(RawContacts.ACCOUNT_TYPE, a?.type ?: RawContacts.getLocalAccountType(c)).withValue(RawContacts.ACCOUNT_NAME, a?.name ?: RawContacts.getLocalAccountName(c)).build()

    // ---- writing ----

    val TYPED = setOf(Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE, Event.CONTENT_ITEM_TYPE, Relation.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE)
    private val NAME_PARTS = listOf(StructuredName.PREFIX, StructuredName.GIVEN_NAME, StructuredName.MIDDLE_NAME, StructuredName.FAMILY_NAME, StructuredName.SUFFIX)
    private val ADDRESS_PARTS = listOf(StructuredPostal.STREET, StructuredPostal.POBOX, StructuredPostal.NEIGHBORHOOD, StructuredPostal.CITY, StructuredPostal.REGION, StructuredPostal.POSTCODE, StructuredPostal.COUNTRY)

    /** What the edit page shows. Everything else stays in the store untouched. */
    fun canEdit(f: Field) = f.writable && (f.mime in setOf(Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE) || (f.mime == Event.CONTENT_ITEM_TYPE && f.type == Event.TYPE_BIRTHDAY))

    private fun values(f: Field) = ContentValues().apply {
        put(Data.DATA1, f.value.trim())
        if (f.mime in TYPED) { put(Data.DATA2, f.type); put(Data.DATA3, if (f.type == 0) f.label.ifBlank { "Other" } else null) }
        if (f.mime == Organization.CONTENT_ITEM_TYPE) put(Organization.TITLE, f.extra.trim())
        // Android works out the parts again from the whole address.
        if (f.mime == StructuredPostal.CONTENT_ITEM_TYPE) ADDRESS_PARTS.forEach(::putNull)
    }

    private fun blank(f: Field) = f.value.isBlank() && f.extra.isBlank()

    fun save(c: Context, d: Draft): Uri {
        val ops = ArrayList<ContentProviderOperation>()
        val raw = d.from?.raws?.firstOrNull { it.writable }?.id
        val isNew = raw == null
        if (isNew) ops += newRaw(c, d.account)
        fun insert(v: ContentValues, mime: String) {
            v.put(Data.MIMETYPE, mime)
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI).withValues(v).let { if (raw == null) it.withValueBackReference(Data.RAW_CONTACT_ID, 0) else it.withValue(Data.RAW_CONTACT_ID, raw) }.build()
        }
        fun update(id: Long, v: ContentValues) { ops += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(Data.CONTENT_URI, id)).withValues(v).build() }
        fun delete(id: Long) { ops += ContentProviderOperation.newDelete(ContentUris.withAppendedId(Data.CONTENT_URI, id)).build() }

        val name = d.name.trim()
        if (d.from == null || isNew || name != d.from.name) {
            val v = ContentValues().apply { put(StructuredName.DISPLAY_NAME, name); NAME_PARTS.forEach(::putNull); if (d.from != null) put(Data.IS_SUPER_PRIMARY, 1) }
            val row = d.from?.fields?.firstOrNull { it.mime == StructuredName.CONTENT_ITEM_TYPE && it.raw == raw }
            if (row != null) { if (name.isEmpty()) delete(row.id) else update(row.id, v) } else if (name.isNotEmpty()) insert(v, StructuredName.CONTENT_ITEM_TYPE)
        }
        val kept = d.fields.filter { it.id != 0L && !blank(it) }.associateBy { it.id }
        for (old in d.from?.fields.orEmpty().filter(::canEdit)) {
            val now = kept[old.id]
            if (now == null) delete(old.id) else if (now != old) update(old.id, values(now))
        }
        for (f in d.fields) if (f.id == 0L && !blank(f)) insert(values(f), f.mime)

        if (d.photo != null || d.photoGone) d.from?.raws?.filter { it.writable }?.forEach { r ->
            ops += ContentProviderOperation.newDelete(Data.CONTENT_URI).withSelection("${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?", arrayOf("${r.id}", Photo.CONTENT_ITEM_TYPE)).build()
        }
        if (d.photo != null) insert(ContentValues().apply { put(Photo.PHOTO, d.photo); put(Data.IS_SUPER_PRIMARY, 1) }, Photo.CONTENT_ITEM_TYPE)
        // A contact that only another app owns gets a part of its own, kept together with the other one.
        if (isNew) d.from?.raws?.forEach { r ->
            ops += ContentProviderOperation.newUpdate(AggregationExceptions.CONTENT_URI).withValue(AggregationExceptions.TYPE, AggregationExceptions.TYPE_KEEP_TOGETHER)
                .withValueBackReference(AggregationExceptions.RAW_CONTACT_ID1, 0).withValue(AggregationExceptions.RAW_CONTACT_ID2, r.id).build()
        }
        if (ops.isEmpty()) return d.from!!.uri
        val done = c.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        val at = if (isNew) done[0].uri!! else ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw!!)
        return RawContacts.getContactLookupUri(c.contentResolver, at) ?: d.from?.uri ?: at
    }

    fun delete(c: Context, d: Detail) { check(c.contentResolver.delete(d.uri, null, null) > 0) { "This contact could not be deleted" } }

    fun set(c: Context, d: Detail, column: String, value: Any?) {
        c.contentResolver.update(ContentUris.withAppendedId(Contacts.CONTENT_URI, d.id), ContentValues().apply { when (value) { null -> putNull(column); is Int -> put(column, value); else -> put(column, value.toString()) } }, null, null)
    }

    /** The number or address used when nothing else is said. */
    fun prefer(c: Context, f: Field, on: Boolean) {
        val v = ContentValues().apply { if (on) put(Data.IS_SUPER_PRIMARY, 1) else { put(Data.IS_SUPER_PRIMARY, 0); put(Data.IS_PRIMARY, 0) } }
        c.contentResolver.update(ContentUris.withAppendedId(Data.CONTENT_URI, f.id), v, null, null)
    }

    fun join(c: Context, a: Detail, b: Detail) = pairs(c, a.raws.flatMap { x -> b.raws.map { x.id to it.id } }, AggregationExceptions.TYPE_KEEP_TOGETHER)
    fun separate(c: Context, d: Detail) = pairs(c, d.raws.flatMapIndexed { i, x -> d.raws.drop(i + 1).map { x.id to it.id } }, AggregationExceptions.TYPE_KEEP_SEPARATE)

    private fun pairs(c: Context, pairs: List<Pair<Long, Long>>, type: Int) {
        val ops = pairs.map { (x, y) ->
            ContentProviderOperation.newUpdate(AggregationExceptions.CONTENT_URI).withValue(AggregationExceptions.TYPE, type)
                .withValue(AggregationExceptions.RAW_CONTACT_ID1, x).withValue(AggregationExceptions.RAW_CONTACT_ID2, y).build()
        }
        if (ops.isNotEmpty()) c.contentResolver.applyBatch(ContactsContract.AUTHORITY, ArrayList(ops))
    }

    // ---- photos ----

    /** A square picture made anew, so place and camera details of the original stay out. */
    fun photo(source: ImageDecoder.Source): ByteArray {
        val b = ImageDecoder.decodeBitmap(source) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (w, h) = info.size.width to info.size.height
            val scale = PHOTO.toFloat() / minOf(w, h)
            if (scale < 1) {
                val tw = maxOf(PHOTO, (w * scale).toInt()); val th = maxOf(PHOTO, (h * scale).toInt())
                require(tw <= 20 * PHOTO && th <= 20 * PHOTO) { "This picture can't be used" }
                d.setTargetSize(tw, th)
                d.crop = android.graphics.Rect((tw - PHOTO) / 2, (th - PHOTO) / 2, (tw + PHOTO) / 2, (th + PHOTO) / 2)
            } else {
                require(w.toLong() * h < 50_000_000) { "This picture can't be used" }
                val s = minOf(w, h)
                d.crop = android.graphics.Rect((w - s) / 2, (h - s) / 2, (w + s) / 2, (h + s) / 2)
            }
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
    }
    private const val PHOTO = 720

    // ---- contact cards ----

    fun readAll(s: InputStream, max: Int = 64 shl 20): ByteArray {
        val out = ByteArrayOutputStream()
        val b = ByteArray(65536)
        while (true) { val n = s.read(b); if (n < 0) break; out.write(b, 0, n); require(out.size() <= max) { "This file is too big" } }
        return out.toByteArray()
    }

    private fun type(mime: String, kind: String): Int = when (mime) {
        Phone.CONTENT_ITEM_TYPE -> when (kind) { "home" -> 1; "mobile" -> 2; "work" -> 3; "fax-work" -> 4; "fax-home" -> 5; "pager" -> 6; "main" -> 12; else -> 7 }
        Email.CONTENT_ITEM_TYPE -> when (kind) { "home" -> 1; "work" -> 2; "mobile" -> 4; else -> 3 }
        else -> when (kind) { "home" -> 1; "work" -> 2; else -> 3 }
    }

    fun fields(card: Card): List<Field> = buildList {
        fun all(mime: String, list: List<Entry>) = list.forEach { add(Field(mime, it.value, if (it.label.isNotEmpty()) 0 else type(mime, it.kind), it.label)) }
        if (card.company.isNotEmpty() || card.title.isNotEmpty()) add(Field(Organization.CONTENT_ITEM_TYPE, card.company, extra = card.title))
        all(Phone.CONTENT_ITEM_TYPE, card.phones); all(Email.CONTENT_ITEM_TYPE, card.emails); all(StructuredPostal.CONTENT_ITEM_TYPE, card.addresses)
        card.websites.forEach { add(Field(Website.CONTENT_ITEM_TYPE, it, Website.TYPE_OTHER)) }
        if (card.birthday.isNotEmpty()) add(Field(Event.CONTENT_ITEM_TYPE, card.birthday, Event.TYPE_BIRTHDAY))
        if (card.nickname.isNotEmpty()) add(Field(Nickname.CONTENT_ITEM_TYPE, card.nickname))
        if (card.note.isNotEmpty()) add(Field(Note.CONTENT_ITEM_TYPE, card.note))
    }

    fun isKnown(card: Card, people: Map<String, List<Person>>) = people[Book.simple(card.shownName).trim()].orEmpty().any { Book.known(card, it.name, it.numbers, it.emails) }

    /** Returns how many were saved. One broken card must not stop the others. */
    fun import(c: Context, cards: List<Card>, account: Account?, step: (Int) -> Unit): Int {
        var saved = 0
        cards.forEachIndexed { i, card ->
            step(i)
            runCatching {
                val photo = card.photo?.let { p -> runCatching { photo(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(p))) }.getOrNull() }
                save(c, Draft(null, card.name, fields(card), photo, account = account))
            }.onSuccess { saved++ }
        }
        return saved
    }

    fun simCards(c: Context): List<Card> = buildList {
        val subs = ArrayList<Int>()
        c.rows(SimPhonebookContract.ElementaryFiles.CONTENT_URI, arrayOf(SimPhonebookContract.ElementaryFiles.SUBSCRIPTION_ID, SimPhonebookContract.ElementaryFiles.EF_TYPE)) { q ->
            if (q.getInt(1) == SimPhonebookContract.ElementaryFiles.EF_ADN) subs += q.getInt(0)
        }
        for (sub in subs) c.rows(SimPhonebookContract.SimRecords.getContentUri(sub, SimPhonebookContract.ElementaryFiles.EF_ADN), arrayOf(SimPhonebookContract.SimRecords.NAME, SimPhonebookContract.SimRecords.PHONE_NUMBER)) { q ->
            val card = Card(q.getString(0).orEmpty().trim(), listOfNotNull(q.getString(1)?.takeIf { it.isNotBlank() }).map { Entry(it, "mobile") })
            if (!card.isEmpty) add(card)
        }
    }

    /** Android itself writes the cards, one contact at a time. Returns how many. */
    fun export(c: Context, out: OutputStream, step: (Int, Int) -> Unit): Int {
        val keys = buildList { c.rows(Contacts.CONTENT_URI, arrayOf(Contacts.LOOKUP_KEY), order = Contacts.SORT_KEY_PRIMARY) { add(it.getString(0)) } }
        var n = 0
        keys.forEachIndexed { i, key ->
            step(i, keys.size)
            val card = c.contentResolver.openAssetFileDescriptor(card(key), "r")?.use { it.createInputStream().use { s -> readAll(s) } } ?: ByteArray(0)
            if (card.isNotEmpty()) { out.write(card); n++ }
        }
        return n
    }

    fun card(lookup: String): Uri = Uri.withAppendedPath(Contacts.CONTENT_VCARD_URI, Uri.encode(lookup))
}
