// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Telephony.Mms as MmsColumns
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import org.froggerpro.messages.core.Mms
import org.froggerpro.messages.core.MmsMessage
import org.froggerpro.messages.core.MmsPart

/** Hands messages to Android and takes them from it. This app itself has no internet access. */
object Transport {
    private fun settings(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun sims(c: Context): List<SubscriptionInfo> =
        runCatching { c.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())

    /** The SIM to use: the wanted one if it is still there, otherwise Android's choice. */
    fun sim(c: Context, wanted: Int): Int {
        val there = sims(c).map { it.subscriptionId }
        val standard = SubscriptionManager.getDefaultSmsSubscriptionId()
        return if (wanted in there) wanted else if (standard in there || there.isEmpty()) standard else there.first()
    }

    private fun manager(c: Context, sub: Int): SmsManager = c.getSystemService(SmsManager::class.java).createForSubscriptionId(sub)

    @Suppress("DEPRECATION")
    fun ownNumbers(c: Context): List<String> = (sims(c).map { s ->
        runCatching { c.getSystemService(TelephonyManager::class.java).createForSubscriptionId(s.subscriptionId).line1Number }.getOrNull().orEmpty()
    } + settings(c).getString("number", "").orEmpty()).filter { it.isNotBlank() }

    fun maxMms(c: Context, sub: Int): Int =
        (runCatching { manager(c, sub).carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE) }.getOrDefault(0)).let { if (it in 50_000..20_000_000) it else 300 * 1024 }

    /** Some networks refuse requests that name no program at all. A ROM without a name of its own gets a neutral one. */
    private fun overrides(c: Context, sub: Int): Bundle? {
        val name = runCatching { manager(c, sub).carrierConfigValues.getString(SmsManager.MMS_CONFIG_USER_AGENT) }.getOrNull()
        return if (name.isNullOrBlank()) Bundle().apply { putString(SmsManager.MMS_CONFIG_USER_AGENT, "Android-Mms/2.0") } else null
    }

    /** Explicit, so no other app can receive it. Changeable, because Android adds the answer of the network to it. */
    private fun answer(c: Context, action: String, id: Long, extra: String = ""): PendingIntent = PendingIntent.getBroadcast(
        c, 0, Intent(c, Results::class.java).setAction(action).setData(Uri.parse("kaeru-messages:$id/$extra")), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    // ---- texts ----

    fun sendText(c: Context, sub: Int, to: String, text: String) {
        val uri = Store.addSms(c, Sms.MESSAGE_TYPE_OUTBOX, to, text, sub) ?: throw IllegalStateException("The message could not be stored")
        pushText(c, uri.lastPathSegment!!.toLong(), sub, to, text)
    }

    private fun pushText(c: Context, id: Long, sub: Int, to: String, text: String) {
        try {
            val m = manager(c, sub)
            val parts = m.divideMessage(text)
            val reports = settings(c).getBoolean("reports", false)
            if (reports) Store.setSmsStatus(c, id, Sms.STATUS_PENDING)
            m.sendMultipartTextMessage(
                to, null, parts,
                ArrayList(parts.indices.map { answer(c, if (it == parts.lastIndex) Results.SENT_LAST else Results.SENT, id, "$it") }),
                // One report, for the last part, is enough.
                if (reports) ArrayList(parts.indices.map { if (it == parts.lastIndex) answer(c, Results.DELIVERED, id) else null }) else null,
            )
        } catch (e: Exception) {
            Store.setSms(c, id, Sms.MESSAGE_TYPE_FAILED, 1)
            throw e
        }
    }

    // ---- picture messages and groups ----

    private fun file(c: Context, name: String): Pair<File, Uri> {
        val f = File(c.cacheDir, "mms").apply { mkdirs() }.resolve(name)
        return f to FileProvider.getUriForFile(c, "${c.packageName}.files", f)
    }

    fun fileOf(c: Context, what: String, id: Long) = File(File(c.cacheDir, "mms"), "$what$id")

    fun sendMms(c: Context, sub: Int, to: List<String>, parts: List<MmsPart>) {
        val m = MmsMessage(Mms.SEND_REQ, "T" + UUID.randomUUID().toString().take(13), to = to, date = System.currentTimeMillis() / 1000, parts = parts)
        val id = Store.addMms(c, MmsColumns.MESSAGE_BOX_OUTBOX, m, to, sub, false)
        pushMms(c, id, sub, to, parts, m.transaction)
    }

    private fun pushMms(c: Context, id: Long, sub: Int, to: List<String>, parts: List<MmsPart>, transaction: String) {
        try {
            val (f, uri) = file(c, "send$id")
            f.writeBytes(Mms.compose(transaction, to, "", parts, System.currentTimeMillis() / 1000))
            manager(c, sub).sendMultimediaMessage(c, uri, null, overrides(c, sub), answer(c, Results.MMS_SENT, id))
        } catch (e: Exception) {
            mmsFailed(c, id)
            throw e
        }
    }

    /** [unsure]: the network broke off or reported trouble of its own. The message may have arrived all the same. */
    fun mmsFailed(c: Context, id: Long, unsure: Boolean = false) {
        Store.mark(c, "unsure", id, unsure)
        fileOf(c, "send", id).delete()
        Store.setMms(c, id, ContentValues().apply { put("msg_box", MmsColumns.MESSAGE_BOX_FAILED) })
    }

    fun again(c: Context, item: Item) {
        val sub = sim(c, item.sub)
        Store.touch(c, item)
        if (item.mms) {
            Store.setMms(c, item.id, ContentValues().apply { put("msg_box", MmsColumns.MESSAGE_BOX_OUTBOX) })
            val (to, parts) = Store.toSend(c, item.id)
            pushMms(c, item.id, sub, to, parts, Store.transaction(c, item.id).ifEmpty { "T" + UUID.randomUUID().toString().take(13) })
        } else {
            Store.setSms(c, item.id, Sms.MESSAGE_TYPE_OUTBOX)
            pushText(c, item.id, sub, item.from!!.address, item.text)
        }
    }

    // ---- fetching ----

    /** Keeps the announcement of a picture message. Gives the id of a new one, or null. */
    fun announced(c: Context, m: MmsMessage, sub: Int): Long? {
        if (m.location.isEmpty()) return null
        var place = m.location
        // Some networks leave the end of the address open for the transaction number.
        if (runCatching { manager(c, sub).carrierConfigValues.getBoolean(SmsManager.MMS_CONFIG_APPEND_TRANSACTION_ID) }.getOrDefault(false) && place.endsWith("=")) place += m.transaction
        Store.known(c, place)?.let { (_, fetched) ->
            if (fetched) respond(c, sub, m.transaction, Mms.RETRIEVED, place)
            return null
        }
        return Store.addMms(c, MmsColumns.MESSAGE_BOX_INBOX, MmsMessage(Mms.NOTIFICATION, m.transaction, m.from, subject = m.subject, date = m.date, location = place, size = m.size, expires = m.expires), listOf(m.from), sub, true)
    }

    fun fetch(c: Context, id: Long, attempt: Int = 0) {
        val (place, _) = Store.waiting(c, id) ?: return
        val sub = sim(c, Store.mms(c, id)?.sub ?: -1)
        Store.setFetch(c, id, Store.FETCH_RUNNING)
        try {
            val (f, uri) = file(c, "get$id")
            f.delete()
            manager(c, sub).downloadMultimediaMessage(c, place, uri, overrides(c, sub), answer(c, Results.MMS_FETCHED, id, "$attempt"))
        } catch (e: Exception) {
            Store.setFetch(c, id, Store.FETCH_FAILED)
            throw e
        }
    }

    /** True when the message arrived complete. The announcement is then replaced by it. */
    fun fetched(c: Context, id: Long, ok: Boolean): Long? {
        val f = fileOf(c, "get", id)
        try {
            val (place, transaction) = Store.waiting(c, id) ?: return null
            val m = if (ok && f.length() in 1..30_000_000) Mms.parse(f.readBytes(), System.currentTimeMillis() / 1000) else null
            if (m == null || m.kind != Mms.RETRIEVE_CONF || (m.status != 0 && m.status != Mms.STATUS_OK)) return null
            val waiting = Store.mms(c, id)
            val sub = waiting?.sub ?: -1
            val whole = MmsMessage(m.kind, transaction, m.from.ifEmpty { waiting?.from?.address.orEmpty() }, m.to, m.cc, m.subject, m.date, m.messageId, place, parts = m.parts)
            val new = Store.addMms(c, MmsColumns.MESSAGE_BOX_INBOX, whole, Store.others(whole, ownNumbers(c)), sub, waiting?.unread ?: true)
            waiting?.let { Store.delete(c, it) }
            respond(c, sub, transaction, Mms.RETRIEVED, place)
            return new
        } finally {
            f.delete()
        }
    }

    /** Without this answer the network keeps announcing the message. Nothing depends on it, so errors are ignored. */
    fun respond(c: Context, sub: Int, transaction: String, status: Int, place: String) {
        if (transaction.isEmpty()) return
        runCatching {
            val m = manager(c, sim(c, sub))
            val id = System.nanoTime()
            val (f, uri) = file(c, "answer$id")
            f.writeBytes(Mms.notifyResponse(transaction, status))
            val toPlace = m.carrierConfigValues.getBoolean(SmsManager.MMS_CONFIG_NOTIFY_WAP_MMSC_ENABLED)
            m.sendMultimediaMessage(c, uri, if (toPlace) place else null, overrides(c, sim(c, sub)), answer(c, Results.ANSWERED, id))
        }
    }

    /** No signal, a running call: most failures are over a few minutes later. */
    fun fetchLater(c: Context, id: Long, attempt: Int) {
        val minutes = listOf(1, 5, 20).getOrNull(attempt) ?: return
        val intent = Intent(c, Results::class.java).setAction(Results.FETCH).setData(Uri.parse("kaeru-messages:$id/${attempt + 1}"))
        c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + minutes * 60_000L,
            PendingIntent.getBroadcast(c, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
        )
    }

    /** Files of attempts that never came back. */
    fun sweep(c: Context) {
        val old = System.currentTimeMillis() - 24 * 3600_000L
        File(c.cacheDir, "mms").listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
    }
}
