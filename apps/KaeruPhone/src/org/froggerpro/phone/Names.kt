// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.phone

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.BlockedNumberContract.BlockedNumbers
import android.provider.CallLog
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.PhoneLookup
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.froggerpro.phone.core.Dial
import org.froggerpro.phone.core.Past

class Who(val name: String?, val kind: String, val photo: String?, val face: Bitmap?, val contact: Uri?)

/** A number out of the contacts, for the keypad and the favourites. */
class Entry(val contact: Long, val lookup: String, val name: String, val number: String, val kind: String, val starred: Boolean, val photo: String?, val first: Boolean)

object Names {
    private val known = ConcurrentHashMap<String, Who>()
    private val faces = ConcurrentHashMap<String, Bitmap>()
    private val none = Who(null, "", null, null, null)
    @Volatile private var country = ""

    fun forget() { known.clear(); faces.clear() }

    fun pretty(number: String): String = if (Dial.isCode(number) || '@' in number) number else PhoneNumberUtils.formatNumber(number, country.ifEmpty { Locale.getDefault().country }) ?: number

    fun of(c: Context, number: String): Who = known.getOrPut(number) {
        if (country.isEmpty()) country = c.getSystemService(TelephonyManager::class.java).networkCountryIso.orEmpty().uppercase()
        var who = none
        c.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)), arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.TYPE, PhoneLookup.LABEL, PhoneLookup.PHOTO_URI, PhoneLookup.CONTACT_ID, PhoneLookup.LOOKUP_KEY), null, null, null)?.use { q ->
            if (q.moveToFirst()) who = Who(q.getString(0), Phone.getTypeLabel(c.resources, q.getInt(1), q.getString(2)).toString(), q.getString(3), face(c, q.getString(3)), Contacts.getLookupUri(q.getLong(4), q.getString(5)))
        }
        who
    }

    fun face(c: Context, uri: String?): Bitmap? {
        if (uri == null) return null
        faces[uri]?.let { return it }
        return runCatching { c.contentResolver.openInputStream(Uri.parse(uri))?.use(BitmapFactory::decodeStream) }.getOrNull()?.also { if (faces.size < 200) faces[uri] = it }
    }

    fun entries(c: Context): List<Entry> = buildList {
        c.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.LOOKUP_KEY, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL, Phone.STARRED, Phone.PHOTO_THUMBNAIL_URI, Phone.IS_SUPER_PRIMARY), null, null, Phone.SORT_KEY_PRIMARY)?.use { q ->
            while (q.moveToNext()) add(Entry(q.getLong(0), q.getString(1).orEmpty(), q.getString(2).orEmpty(), q.getString(3) ?: continue, Phone.getTypeLabel(c.resources, q.getInt(4), q.getString(5)).toString(), q.getInt(6) == 1, q.getString(7), q.getInt(8) == 1))
        }
    }.distinctBy { it.contact to Dial.digits(it.number).takeLast(9) }

    // ---- the call list ----

    fun past(c: Context, limit: Int): List<Past> = buildList {
        val uri = CallLog.Calls.CONTENT_URI.buildUpon().appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, "$limit").build()
        c.contentResolver.query(uri, arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.NUMBER_PRESENTATION, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.PHONE_ACCOUNT_ID, CallLog.Calls.NEW), null, null, CallLog.Calls.DEFAULT_SORT_ORDER)?.use { q ->
            while (q.moveToNext()) add(Past(q.getLong(0), q.getString(1).orEmpty(), q.getInt(2), q.getInt(3), q.getLong(4), q.getLong(5), q.getString(6).orEmpty(), q.getInt(7) == 1))
        }
    }

    fun seen(c: Context) {
        c.contentResolver.update(CallLog.Calls.CONTENT_URI, ContentValues().apply { put(CallLog.Calls.NEW, 0); put(CallLog.Calls.IS_READ, 1) }, "${CallLog.Calls.NEW}=1 AND ${CallLog.Calls.TYPE}=${CallLog.Calls.MISSED_TYPE}", null)
        runCatching { c.getSystemService(TelecomManager::class.java).cancelMissedCallsNotification() }
    }

    fun delete(c: Context, calls: List<Past>) { for (p in calls) c.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID}=?", arrayOf("${p.id}")) }
    fun deleteAll(c: Context) { c.contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null) }

    fun isBlocked(c: Context, number: String) = runCatching { android.provider.BlockedNumberContract.isBlocked(c, number) }.getOrDefault(false)
    fun block(c: Context, number: String, on: Boolean) {
        if (on) c.contentResolver.insert(BlockedNumbers.CONTENT_URI, ContentValues().apply { put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) }) else android.provider.BlockedNumberContract.unblock(c, number)
    }
}
