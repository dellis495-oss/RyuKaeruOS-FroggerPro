// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages

import android.app.Activity
import android.app.RemoteInput
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PersistableBundle
import android.provider.Telephony
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.froggerpro.messages.core.Mms
import org.froggerpro.messages.core.Texts

private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private val oneByOne = Mutex()

/** Does the work in order and keeps the app alive until it is done. Never logs what a message says. */
private fun BroadcastReceiver.work(block: suspend () -> Unit) {
    val pending = goAsync()
    background.launch {
        try { oneByOne.withLock { block() } } catch (e: Exception) { Log.e("KaeruMessages", "Work failed: ${e.javaClass.simpleName}") } finally { pending.finish() }
    }
}

private fun subOf(i: Intent) = i.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.getDefaultSmsSubscriptionId())

private fun back(c: Context, chat: Long) = if (!Store.isMarked(c, "muted", chat)) Store.mark(c, "archived", chat, false) else Unit

/** Android gives texts only to the default messages app through this. */
class TextReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(i)?.filterNotNull().orEmpty()
        val first = parts.firstOrNull() ?: return
        work {
            val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
            val from = first.displayOriginatingAddress?.takeIf { it.isNotBlank() } ?: "Unknown"
            val uri = Store.addSms(c, Sms.MESSAGE_TYPE_INBOX, from, body, subOf(i), first.timestampMillis, first.serviceCenterAddress, unread = true)
            val item = uri?.lastPathSegment?.toLongOrNull()?.let { Store.sms(c, it) } ?: return@work
            back(c, item.chat)
            Notices.show(c, item.chat)
        }
    }
}

/** A picture message is waiting at the network. */
class PictureReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val data = i.getByteArrayExtra("data") ?: return
        work {
            val m = Mms.parse(data, System.currentTimeMillis() / 1000)?.takeIf { it.kind == Mms.NOTIFICATION } ?: return@work
            val id = Transport.announced(c, m, subOf(i)) ?: return@work
            val item = Store.mms(c, id) ?: return@work
            val fetch = when (c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("fetch", 0)) {
                0 -> true
                1 -> item.from?.name != null
                else -> false
            }
            if (fetch) runCatching { Transport.fetch(c, id) }.onSuccess { return@work }
            else Transport.respond(c, item.sub, m.transaction, Mms.DEFERRED, m.location)
            back(c, item.chat)
            Notices.show(c, item.chat)
        }
    }
}

/** Answers from the network and the buttons of our notifications. Not reachable from other apps. */
class Results : BroadcastReceiver() {
    companion object {
        const val SENT = "sent"
        const val SENT_LAST = "sent-last"
        const val DELIVERED = "delivered"
        const val MMS_SENT = "mms-sent"
        const val MMS_FETCHED = "mms-fetched"
        const val ANSWERED = "answered"
        const val FETCH = "fetch"
        const val REPLY = "reply"
        const val READ = "read"
        const val COPY = "copy"
    }

    override fun onReceive(c: Context, i: Intent) {
        val place = i.data?.schemeSpecificPart.orEmpty()
        val id = place.substringBefore('/').toLongOrNull() ?: return
        val extra = place.substringAfter('/', "")
        val ok = resultCode == Activity.RESULT_OK
        val code = resultCode
        if (i.action == COPY) {
            val text = i.getStringExtra("code") ?: return
            c.getSystemService(ClipboardManager::class.java).setPrimaryClip(secret(text))
            Toast.makeText(c, "Code copied", Toast.LENGTH_SHORT).show()
        }
        work {
            when (i.action) {
                SENT, SENT_LAST -> {
                    if (!ok) { Store.setSms(c, id, Sms.MESSAGE_TYPE_FAILED, code); Store.sms(c, id)?.let { Notices.failed(c, it.chat) } }
                    else if (i.action == SENT_LAST) Store.setSms(c, id, Sms.MESSAGE_TYPE_SENT, only = Sms.MESSAGE_TYPE_OUTBOX)
                }
                DELIVERED -> {
                    val status = i.getByteArrayExtra("pdu")?.let { runCatching { SmsMessage.createFromPdu(it, i.getStringExtra("format")).status }.getOrNull() } ?: return@work
                    // 0..31 delivered, 32..63 the network keeps trying, the rest failed for good.
                    Store.setSmsStatus(c, id, if (status < 32) Sms.STATUS_COMPLETE else if (status < 64) Sms.STATUS_PENDING else Sms.STATUS_FAILED)
                }
                MMS_SENT -> {
                    val answer = i.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA)?.let { Mms.parse(it, 0) }
                    if (ok && (answer == null || answer.status == 0 || answer.status == Mms.STATUS_OK)) {
                        Transport.fileOf(c, "send", id).delete()
                        Store.setMms(c, id, ContentValues().apply {
                            put("msg_box", Telephony.Mms.MESSAGE_BOX_SENT)
                            answer?.messageId?.takeIf { it.isNotEmpty() }?.let { put("m_id", it) }
                        })
                    } else {
                        Log.w("KaeruMessages", "Picture message refused: result $code, http ${i.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0)}, network status ${answer?.status}, answer ${i.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA)?.size} bytes")
                        val http = i.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0)
                        Transport.mmsFailed(c, id, !ok && code == SmsManager.MMS_ERROR_HTTP_FAILURE && (http == 0 || http >= 500))
                        Store.mms(c, id)?.let { Notices.failed(c, it.chat) }
                    }
                }
                MMS_FETCHED -> {
                    val new = runCatching { Transport.fetched(c, id, ok) }.getOrNull()
                    val item = Store.mms(c, new ?: id) ?: return@work
                    if (new == null) {
                        Log.w("KaeruMessages", "Picture message not fetched: result $code, http ${i.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0)}")
                        Store.setFetch(c, id, Store.FETCH_FAILED)
                        val gone = i.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0) in listOf(404, 410)
                        if (!gone) extra.toIntOrNull()?.let { Transport.fetchLater(c, id, it) }
                    }
                    if (item.unread) { back(c, item.chat); Notices.show(c, item.chat) }
                }
                ANSWERED -> Transport.fileOf(c, "answer", id).delete()
                FETCH -> runCatching { Transport.fetch(c, id, extra.toIntOrNull() ?: 9) }
                READ, COPY -> { Store.setRead(c, id); Notices.clear(c, id) }
                REPLY -> {
                    val text = RemoteInput.getResultsFromIntent(i)?.getCharSequence("text")?.toString()?.trim().orEmpty()
                    val people = Store.peopleOf(c, id).map { it.address }
                    if (text.isEmpty() || people.isEmpty()) return@work
                    val sub = Transport.sim(c, Store.items(c, id, 1).firstOrNull()?.sub ?: -1)
                    val sent = runCatching {
                        if (people.size == 1) Transport.sendText(c, sub, people[0], text)
                        else Transport.sendMms(c, sub, people, listOf(org.froggerpro.messages.core.MmsPart("text/plain", text.toByteArray())))
                    }
                    Store.setRead(c, id)
                    Notices.clear(c, id)
                    if (sent.isFailure) Notices.failed(c, id)
                }
            }
        }
    }
}

/** Keeps codes and messages out of the clipboard preview and history. */
fun secret(text: String): ClipData = ClipData.newPlainText("message", text).apply {
    description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
}

/** "Can't talk now" from the phone app. Only Android may start it. */
class QuickAnswer : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val text = i?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val to = Texts.smsAddress(i?.dataString.orEmpty()).first
        val sub = Transport.sim(this, i?.let(::subOf) ?: -1)
        val job: Job = background.launch {
            if (text.isNotBlank()) for (a in to) runCatching { Transport.sendText(this@QuickAnswer, sub, a, text) }
        }
        job.invokeOnCompletion { stopSelf(startId) }
        return START_NOT_STICKY
    }
}
