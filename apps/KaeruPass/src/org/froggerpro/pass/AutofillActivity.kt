// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Opens over a login screen: unlock, pick an entry, and its name and password go into the fields.
package org.froggerpro.pass

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.AutoLock
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.pass.core.EntryMatch
import org.froggerpro.pass.core.PassEntry
import org.froggerpro.pass.core.Totp

class AutofillActivity : ComponentActivity() {
    private val session by lazy { PassVaultSession(resolveVaultFile(this), this) }
    private lateinit var app: String
    private lateinit var appName: String
    /** The site, only when a browser says so. Any other app could claim to show any site. */
    private var site: String? = null
    private var claimed: String? = null
    private var unencrypted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.filterTouchesWhenObscured = true // another app must not draw over this and steer the tap
        app = intent.getStringExtra(APP) ?: return finish()
        appName = runCatching { packageManager.getApplicationInfo(app, 0).loadLabel(packageManager).toString() }.getOrDefault(app)
        val domain = intent.getStringExtra(DOMAIN)?.let { EntryMatch.host(it) }?.ifBlank { null }
        if (isBrowser(app)) site = domain else claimed = domain
        unencrypted = site != null && intent.getStringExtra(SCHEME) == "http"
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }

    override fun onDestroy() {
        if (isFinishing) session.lock()
        super.onDestroy()
    }

    private fun isBrowser(pkg: String): Boolean {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        return pkg in BROWSERS || packageManager.resolveActivity(link, 0)?.activityInfo?.packageName == pkg
    }

    private fun fits(e: PassEntry) = site?.let { EntryMatch.site(e, it) } ?: EntryMatch.app(e, app)

    @Suppress("DEPRECATION")
    private fun ids(name: String): List<AutofillId> = intent.getParcelableArrayListExtra<AutofillId>(name).orEmpty()

    private fun fill(entry: PassEntry, remember: Boolean) {
        val code = entry.totpUri.ifBlank { null }?.let { uri ->
            runCatching { Totp.parseOtpAuth(uri).let { Totp.code(it.secret, period = it.period, digits = it.digits, algorithm = it.algorithm).first } }.getOrNull()
        }
        val row = RemoteViews(packageName, R.layout.autofill_row).apply { setTextViewText(R.id.autofill_text, entry.title) }
        @Suppress("DEPRECATION")
        val data = Dataset.Builder(row)
        var filled = 0
        fun put(name: String, value: String?) {
            if (!value.isNullOrEmpty()) ids(name).forEach { data.setValue(it, AutofillValue.forText(value)); filled++ }
        }
        put(USER, entry.username)
        put(PASSWORD, entry.password)
        put(CODE, code)
        if (filled == 0) return say("This entry has nothing for these fields")
        fun done() {
            setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, data.build()))
            finish()
        }
        if (!remember) return done()
        session.update({ it.upsert(EntryMatch.remember(entry, app, site)) }) { problem -> problem?.let { say(it) }; done() }
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    @Composable
    private fun Screen() {
        val vault = session.value
        var query by remember { mutableStateOf("") }
        var asking by remember { mutableStateOf<PassEntry?>(null) }
        val place = site ?: appName
        AutoLock(active = vault != null) { session.lock(); finish() }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text("Fill in for $place", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(if (site != null) "Opened in $appName" else app, color = KaeruTokens.TextSecondary, fontSize = 12.sp)
            claimed?.let { Text("$appName says it shows $it. Pass can't check that.", color = KaeruTokens.Amber, fontSize = 12.sp) }
            if (unencrypted) Text("This page is not encrypted. Others on the network can read what you fill in.", color = KaeruTokens.Crimson, fontSize = 12.sp)
            when {
                vault == null && !session.exists -> Text("There is no vault yet. Open Kaeru Pass to make one.", color = KaeruTokens.TextSecondary)
                vault == null -> PassUnlockCard(session, "Master Passphrase", "Create Vault")
                else -> {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search vault") }, singleLine = true)
                    val (fitting, others) = vault.search(query).filter { it.password.isNotEmpty() || it.username.isNotEmpty() || it.totpUri.isNotEmpty() }.partition { fits(it) }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (fitting.isEmpty()) item { Text("No entry is saved for $place yet.", color = KaeruTokens.TextSecondary, fontSize = 13.sp) }
                        items(fitting, { it.id }) { e -> Row(e) { fill(e, remember = false) } }
                        if (others.isNotEmpty()) item { Text("Other entries", color = KaeruTokens.TextSecondary, fontSize = 13.sp) }
                        items(others, { it.id }) { e -> Row(e) { asking = e } }
                    }
                }
            }
        }
        asking?.let { e ->
            var remember by remember(e.id) { mutableStateOf(true) }
            AlertDialog(
                onDismissRequest = { asking = null },
                title = { Text("Use ${e.title} here?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("This entry is not saved for $place. If you expected it at the top of the list, this may be a fake login page.")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(remember, { remember = it })
                            Text("Suggest it here from now on")
                        }
                    }
                },
                confirmButton = { TextButton({ asking = null; fill(e, remember) }) { Text("Fill in") } },
                dismissButton = { TextButton({ asking = null }) { Text("Cancel") } },
            )
        }
    }

    @Composable
    private fun Row(entry: PassEntry, onClick: () -> Unit) = KaeruCard(onClick = onClick) {
        Text(entry.title, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
        Text(listOf(entry.username, entry.url).filter { it.isNotBlank() }.joinToString(" · "), color = KaeruTokens.TextSecondary, fontSize = 12.sp, maxLines = 1)
    }

    companion object {
        const val APP = "app"
        const val DOMAIN = "domain"
        const val SCHEME = "scheme"
        const val USER = "user"
        const val PASSWORD = "password"
        const val CODE = "code"
        private val BROWSERS = setOf(
            "org.froggerpro.browser", "org.froggerpro.browser.standalone", "org.torproject.torbrowser", "app.vanadium.browser",
            "org.mozilla.firefox", "org.mozilla.focus", "org.mozilla.fennec_fdroid", "com.android.chrome", "com.brave.browser")
    }
}
