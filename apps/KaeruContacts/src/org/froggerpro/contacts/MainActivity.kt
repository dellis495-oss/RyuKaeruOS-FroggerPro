// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.contacts

import android.Manifest
import android.accounts.Account
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.database.ContentObserver
import android.graphics.ImageDecoder
import android.graphics.drawable.Icon as AndroidIcon
import android.media.RingtoneManager
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Intents.Insert
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTheme
import org.froggerpro.contacts.core.Book
import org.froggerpro.contacts.core.Card
import org.froggerpro.contacts.core.VCard

/** Why a contact is being chosen. */
enum class Choose { NONE, ANSWER, ANSWER_ROW, ADD_TO, PHOTO_FOR, JOIN }

/** Cards waiting to be saved. [fresh] are the ones that are not there yet. */
class Import(val from: String, val fresh: List<Card>, val known: Int)

class MainActivity : ComponentActivity() {
    internal var allowed by mutableStateOf(false)
    internal var people by mutableStateOf<List<Person>?>(null)
    internal var shown by mutableStateOf<Detail?>(null)
    internal var draft by mutableStateOf<Draft?>(null)
    internal var import by mutableStateOf<Import?>(null)
    internal var choose by mutableStateOf(Choose.NONE)
    internal var chooseMime by mutableStateOf("")
    internal var onlyStarred by mutableStateOf(false)
    internal var busy by mutableStateOf<String?>(null)

    /** Photos are kept in memory until a contact changes. */
    internal var version by mutableStateOf(0)

    /** What another app wants to add, until it is clear to whom. */
    private var additions: Draft? = null
    private var carriedPhoto: ByteArray? = null

    /** Another app started this screen for one job. Afterwards it ends. */
    internal var oneJob = false
    private var waiting: Intent? = null
    private var loading: Job? = null
    private var calling: String? = null

    internal val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { begin() }
    private val askCall = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> calling?.let { dial(it, ok) }; calling = null }
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::readFile) }
    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("text/x-vcard")) { it?.let(::exportTo) }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) io({ Store.photo(ImageDecoder.createSource(contentResolver, uri)) }) { onPhoto?.invoke(it) }
    }
    internal var onPhoto: ((ByteArray) -> Unit)? = null
    private val pickTone = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = shown
        if (r.resultCode == Activity.RESULT_OK && d != null) {
            val tone = r.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            val usual = tone != null && RingtoneManager.isDefault(tone)
            change { Store.set(this, d, Contacts.CUSTOM_RINGTONE, if (usual) null else tone?.toString().orEmpty()) }
        }
    }

    private val changes = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A request counts once, not again when Android restarts the screen.
        waiting = if (savedInstanceState == null) intent else savedInstanceState.getParcelable("shown", Uri::class.java)?.let { Intent(Intent.ACTION_VIEW, it) }
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { App(this) } } }
        begin()
        if (!allowed) requestAccess()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putParcelable("shown", shown?.uri)
    }

    override fun onStart() { super.onStart(); if (allowed) refresh() else begin() }
    override fun onDestroy() { contentResolver.unregisterContentObserver(changes); super.onDestroy() }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    internal fun requestAccess() = ask.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS))

    private fun begin() {
        if (allowed || !has(Manifest.permission.READ_CONTACTS) || !has(Manifest.permission.WRITE_CONTACTS)) return
        allowed = true
        contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, changes)
        refresh()
        waiting?.let(::take)
        waiting = null
    }

    internal fun refresh() {
        loading?.cancel()
        loading = lifecycleScope.launch {
            delay(if (people == null) 0 else 150) // changes often come in groups
            val at = shown
            val (all, one) = withContext(Dispatchers.IO) {
                runCatching { Store.people(this@MainActivity) }.getOrNull() to at?.let { runCatching { Store.detail(this@MainActivity, it.uri) }.getOrNull() }
            }
            Faces.forget()
            version++
            if (all != null) people = all
            if (at != null && shown === at) { shown = one; if (one == null && oneJob) finish() }
        }
    }

    // ---- what other apps ask for ----

    /** Other apps can fill in a contact or ask for one. Only the owner saves or chooses. */
    private fun take(i: Intent) {
        val type = i.resolveType(this).orEmpty()
        val data = i.data
        when (i.action) {
            "com.android.contacts.action.LIST_STARRED", "com.android.contacts.action.LIST_FREQUENT", "com.android.contacts.action.LIST_STREQUENT" -> onlyStarred = true
            Intent.ACTION_PICK, Intent.ACTION_GET_CONTENT -> {
                oneJob = true
                chooseMime = when (type.substringAfterLast('/')) { "phone_v2", "phone" -> Phone.CONTENT_ITEM_TYPE; "email_v2" -> Email.CONTENT_ITEM_TYPE; "postal-address_v2", "postal-address" -> StructuredPostal.CONTENT_ITEM_TYPE; else -> "" }
                choose = if (chooseMime.isEmpty()) Choose.ANSWER else Choose.ANSWER_ROW
            }
            Intent.ACTION_INSERT -> { oneJob = true; edit(fromExtras(i)) }
            Intent.ACTION_INSERT_OR_EDIT -> { oneJob = true; additions = fromExtras(i); choose = Choose.ADD_TO }
            "com.android.contacts.action.SHOW_OR_CREATE_CONTACT" -> {
                val address = data?.schemeSpecificPart.orEmpty().substringBefore('?').take(300)
                val mail = data?.scheme == "mailto"
                oneJob = true
                if (address.isBlank()) return finish()
                io({ if (mail) Store.byEmail(this, address) else Store.byNumber(this, address) }) { found ->
                    if (found != null) show(found) else {
                        val extra = fromExtras(i)
                        additions = Draft(null, extra.name, listOf(Field(if (mail) Email.CONTENT_ITEM_TYPE else Phone.CONTENT_ITEM_TYPE, address, if (mail) Email.TYPE_OTHER else Phone.TYPE_MOBILE)) + extra.fields)
                        choose = Choose.ADD_TO
                    }
                }
            }
            Intent.ACTION_EDIT -> { oneJob = true; val add = fromExtras(i); open(data) { edit(merge(it, add)) } }
            Intent.ACTION_ATTACH_DATA -> {
                oneJob = true
                if (data?.scheme != "content") return finish()
                io({ Store.photo(ImageDecoder.createSource(contentResolver, data)) }) { carriedPhoto = it; choose = Choose.PHOTO_FOR }
            }
            NfcAdapter.ACTION_NDEF_DISCOVERED -> {
                oneJob = true
                val bytes = i.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)?.firstOrNull()?.records?.firstOrNull()?.payload ?: return finish()
                offer("the card") { VCard.parse(bytes) }
            }
            Intent.ACTION_VIEW, "android.provider.action.QUICK_CONTACT" -> when {
                type in setOf("text/vcard", "text/x-vcard", "text/directory") -> { oneJob = true; data?.let(::readFile) ?: finish() }
                data == null || type.startsWith("vnd.android.cursor.dir/") -> Unit
                else -> { oneJob = true; open(data) { shown = it } }
            }
        }
    }

    private fun open(uri: Uri?, then: (Detail) -> Unit) = io({ uri?.let { Store.detail(this, it) } }) { if (it == null) { say("This contact is not on the phone"); if (oneJob) finish() } else then(it) }

    internal fun show(uri: Uri) = open(uri) { shown = it }

    private fun fromExtras(i: Intent): Draft {
        fun text(key: String, max: Int = 1000) = i.extras?.getCharSequence(key)?.toString()?.trim()?.take(max).orEmpty()
        fun type(key: String, usual: Int): Int = i.extras?.let { it.getInt(key, it.getString(key)?.toIntOrNull() ?: usual) }?.takeIf { it in 1..20 } ?: usual
        val fields = buildList {
            if (text(Insert.COMPANY).isNotEmpty() || text(Insert.JOB_TITLE).isNotEmpty()) add(Field(Organization.CONTENT_ITEM_TYPE, text(Insert.COMPANY), extra = text(Insert.JOB_TITLE)))
            for ((value, kind) in listOf(Insert.PHONE to Insert.PHONE_TYPE, Insert.SECONDARY_PHONE to Insert.SECONDARY_PHONE_TYPE, Insert.TERTIARY_PHONE to Insert.TERTIARY_PHONE_TYPE))
                if (text(value).isNotEmpty()) add(Field(Phone.CONTENT_ITEM_TYPE, text(value, 100), type(kind, Phone.TYPE_MOBILE)))
            for ((value, kind) in listOf(Insert.EMAIL to Insert.EMAIL_TYPE, Insert.SECONDARY_EMAIL to Insert.SECONDARY_EMAIL_TYPE, Insert.TERTIARY_EMAIL to Insert.TERTIARY_EMAIL_TYPE))
                if (text(value).isNotEmpty()) add(Field(Email.CONTENT_ITEM_TYPE, text(value, 300), type(kind, Email.TYPE_OTHER)))
            if (text(Insert.POSTAL).isNotEmpty()) add(Field(StructuredPostal.CONTENT_ITEM_TYPE, text(Insert.POSTAL), type(Insert.POSTAL_TYPE, StructuredPostal.TYPE_HOME)))
            if (text(Insert.NOTES).isNotEmpty()) add(Field(Note.CONTENT_ITEM_TYPE, text(Insert.NOTES, 20_000)))
            for (v in runCatching { i.getParcelableArrayListExtra(Insert.DATA, ContentValues::class.java) }.getOrNull().orEmpty().take(50)) {
                val mime = v.getAsString(Data.MIMETYPE) ?: continue
                val value = v.getAsString(Data.DATA1)?.trim()?.take(1000) ?: continue
                if (mime in setOf(Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE))
                    add(Field(mime, value, if (mime in Store.TYPED) v.getAsInteger(Data.DATA2) ?: 1 else 0, if (mime in Store.TYPED) v.getAsString(Data.DATA3).orEmpty().take(100) else ""))
            }
        }
        return Draft(null, text(Insert.NAME, 500).replace('\n', ' '), fields)
    }

    /** Adds what is new. A name that is already there stays. */
    private fun merge(d: Detail, add: Draft): Draft {
        val old = d.fields.filter(Store::canEdit)
        val fresh = add.fields.filter { a -> d.all(a.mime).none { it.value.equals(a.value, true) || (a.mime == Phone.CONTENT_ITEM_TYPE && Book.sameNumber(it.value, a.value)) } }
            .filter { a -> a.mime != Organization.CONTENT_ITEM_TYPE || old.none { it.mime == a.mime } }
        return Draft(d, d.name.ifBlank { add.name }, old + fresh, add.photo)
    }

    // ---- choosing ----

    internal fun chosen(p: Person) {
        val why = choose
        when (why) {
            Choose.ANSWER -> answer(p.uri)
            Choose.ADD_TO -> open(p.uri) { choose = Choose.NONE; edit(merge(it, additions ?: Draft(null, "", emptyList()))) }
            Choose.PHOTO_FOR -> open(p.uri) { choose = Choose.NONE; edit(merge(it, Draft(null, "", emptyList(), carriedPhoto))) }
            Choose.JOIN -> {
                val one = shown ?: return
                choose = Choose.NONE
                if (one.id == p.id) return
                change { Store.join(this, one, Store.detail(this, p.uri) ?: error("This contact is not on the phone")) }
            }
            else -> show(p.uri)
        }
    }

    internal fun chosen(row: Field) = answer(ContentUris.withAppendedId(Data.CONTENT_URI, row.id))

    private fun answer(uri: Uri) { setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish() }

    internal fun createInstead() { choose = Choose.NONE; edit(additions ?: Draft(null, "", emptyList(), carriedPhoto)) }

    // ---- changing ----

    internal fun edit(d: Draft) { draft = d }
    internal fun editShown() { shown?.let { edit(Draft(it, it.name, it.fields.filter(Store::canEdit))) } }

    internal fun save(d: Draft) {
        if (busy != null) return
        busy = "Saving…"
        io({ Store.save(this, d) }, { busy = null }) { uri ->
            draft = null
            val outside = oneJob && shown == null
            if (outside) { setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); say("Saved"); finish() } else { show(uri); refresh() }
        }
    }

    internal fun change(work: () -> Unit) = io(work, { refresh() })
    internal fun delete(d: Detail) = io({ Store.delete(this, d) }) { shown = null; if (oneJob) finish() else refresh() }

    internal fun choosePhoto(then: (ByteArray) -> Unit) { onPhoto = then; pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    internal fun chooseTone(d: Detail) = runCatching {
        pickTone.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, d.ringtone?.takeIf { it.isNotEmpty() }?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE).takeIf { d.ringtone == null }))
    }.onFailure { say("No app can do this") }

    // ---- cards ----

    internal fun pickFile() = runCatching { openFile.launch(arrayOf("text/vcard", "text/x-vcard", "text/directory", "application/octet-stream")) }.onFailure { say("No app can do this") }
    internal fun exportAll() = runCatching { saveFile.launch("contacts-${java.time.LocalDate.now()}.vcf") }.onFailure { say("No app can do this") }

    private fun readFile(uri: Uri) {
        // Only files another app hands over, never a path, which could point into this app's own data.
        if (uri.scheme != "content") { say("This file can't be opened"); if (oneJob) finish(); return }
        offer("the file") { VCard.parse((contentResolver.openInputStream(uri) ?: error("This file can't be opened")).use { Store.readAll(it) }) }
    }

    internal fun fromSim() = offer("the SIM card") { Store.simCards(this) }

    private fun offer(from: String, read: () -> List<Card>) {
        busy = "Reading…"
        io({
            val cards = read()
            val there = Store.people(this).groupBy { Book.simple(it.name).trim() }
            val fresh = cards.filter { !Store.isKnown(it, there) }.distinctBy { c -> listOf(c.shownName, c.phones, c.emails, c.addresses, c.note) }
            Import(from, fresh, cards.size - fresh.size)
        }, { busy = null; if (import == null && oneJob) finish() }) { r ->
            if (r.fresh.isEmpty() && r.known == 0) say("There are no contacts in ${r.from}") else import = r
        }
    }

    internal fun saveImport(cards: List<Card>, account: Account?) {
        busy = "Saving…"
        io({ Store.import(this, cards, account) { n -> if (n % 10 == 0) runOnUiThread { if (busy != null) busy = "Saving… $n of ${cards.size}" } } }, { busy = null; refresh() }) { n ->
            import = null
            say(if (n == cards.size) "$n saved" else "$n saved, ${cards.size - n} could not be saved")
            if (oneJob) finish()
        }
    }

    private fun exportTo(uri: Uri) {
        busy = "Saving…"
        io({ (contentResolver.openOutputStream(uri, "wt") ?: error("This file can't be written")).buffered().use { out -> Store.export(this, out) { n, of -> if (n % 10 == 0) runOnUiThread { if (busy != null) busy = "Saving… $n of $of" } } } }, { busy = null }) { say("$it contacts saved") }
    }

    internal fun shareCard(d: Detail) = go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/x-vcard").putExtra(Intent.EXTRA_STREAM, Store.card(d.lookup)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(null, Store.card(d.lookup)) }, null))
    internal fun shareText(text: String) = go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

    // ---- small things ----

    internal fun call(number: String) { if (has(Manifest.permission.CALL_PHONE)) dial(number, true) else { calling = number; askCall.launch(Manifest.permission.CALL_PHONE) } }
    private fun dial(number: String, direct: Boolean) = go(Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))

    internal fun addToHome(d: Detail) {
        val m = getSystemService(ShortcutManager::class.java)
        if (!m.isRequestPinShortcutSupported) return say("The home screen can't do this")
        io({ Faces.load(this, d.photo) }) { face ->
            val icon = if (face != null) AndroidIcon.createWithBitmap(face) else AndroidIcon.createWithResource(this, R.mipmap.ic_launcher)
            m.requestPinShortcut(ShortcutInfo.Builder(this, "contact-${d.lookup}".take(200)).setShortLabel(d.name.ifBlank { "Contact" }).setIcon(icon).setIntent(Intent(Intent.ACTION_VIEW, d.uri, this, MainActivity::class.java)).build(), null)
        }
    }

    internal fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    internal fun go(intent: Intent) { runCatching { startActivity(intent) }.onFailure { say("No app can do this") } }
    internal fun copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("contact", text))

    internal fun <T> io(work: () -> T, after: () -> Unit = {}, done: (T) -> Unit = {}) {
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(work) }
            r.onSuccess(done).onFailure { Log.w("Contacts", "Failed: ${it.javaClass.name} at ${it.stackTrace.firstOrNull { s -> s.className.startsWith("org.froggerpro") }}"); say((it as? IllegalArgumentException)?.message ?: (it as? IllegalStateException)?.message ?: "This did not work") }
            after()
        }
    }
}
