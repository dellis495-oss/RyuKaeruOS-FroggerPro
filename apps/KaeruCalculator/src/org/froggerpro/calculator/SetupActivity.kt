// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator

import android.app.Activity
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.calculator.core.CodeGate
import org.froggerpro.common.KaeruTheme

/** First setup. Only RyuHeart can open it (signature permission), and it asks for the screen lock. */
class SetupActivity : ComponentActivity() {
    private var confirmed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isDeviceSecure) {
            android.widget.Toast.makeText(this, "Set a screen lock on the phone first", android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) confirmed = true else finish()
        }
        @Suppress("DEPRECATION")
        if (savedInstanceState == null) ask.launch(keyguard.createConfirmDeviceCredentialIntent("Hidden vault", null))
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { if (confirmed) SetupScreen(this) } } }
    }

    /** Leaving the screen always asks for the screen lock again. */
    override fun onStop() {
        super.onStop()
        if (confirmed) finish()
    }
}

@Composable
private fun SetupScreen(activity: SetupActivity) {
    val scope = rememberCoroutineScope()
    val store = remember { vaultStore(activity) }
    var exists by remember { mutableStateOf(store.exists()) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }

    fun run(work: () -> Unit) {
        if (busy) return
        busy = true
        problem = ""
        scope.launch {
            val error = withContext(Dispatchers.IO) { runCatching(work).exceptionOrNull() }
            problem = error?.message ?: if (error != null) "This did not work" else ""
            exists = store.exists()
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Hidden vault", style = MaterialTheme.typography.headlineSmall)
        if (exists) Existing(activity, busy) { run { store.destroy(); ChipKey.delete(); Tries(activity).count = 0 } }
        else Create(busy) { code, decoy -> run { ChipKey.createIfMissing(); store.create(code, decoy); Tries(activity).count = 0 } }
        if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun CodeField(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, { new -> onChange(new.filter { it in '0'..'9' }.take(CodeGate.MAX_DIGITS)) }, Modifier.fillMaxWidth(),
    label = { Text(label) }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
)

@Composable
private fun Create(busy: Boolean, onCreate: (String, String?) -> Unit) {
    var code by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var withDecoy by remember { mutableStateOf(false) }
    var decoy by remember { mutableStateOf("") }
    var decoyAgain by remember { mutableStateOf("") }
    Text("Type your code in the calculator and press = to open the vault. Use 8 to 16 digits, and not a date or phone number.")
    Text(
        "Nobody can recover a forgotten code. Wiping the phone, or locking or unlocking the bootloader, also destroys " +
            "the vault. Make a backup from inside the vault.",
        color = MaterialTheme.colorScheme.error,
    )
    CodeField("Code", code) { code = it }
    CodeField("Code again", again) { again = it }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch(withDecoy, { withDecoy = it })
        Text("Second code that opens a decoy vault. You can't add it later.")
    }
    if (withDecoy) {
        CodeField("Decoy code", decoy) { decoy = it }
        CodeField("Decoy code again", decoyAgain) { decoyAgain = it }
    }
    val hint = when {
        code.length < CodeGate.MIN_DIGITS -> "The code needs at least 8 digits"
        code != again -> "The codes are not the same"
        withDecoy && decoy.length < CodeGate.MIN_DIGITS -> "The decoy code needs at least 8 digits"
        withDecoy && decoy != decoyAgain -> "The decoy codes are not the same"
        withDecoy && decoy == code -> "The two codes must differ"
        else -> ""
    }
    if (code.isNotEmpty() && hint.isNotEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button({ onCreate(code, decoy.takeIf { withDecoy }) }, enabled = !busy && hint.isEmpty()) {
        Text(if (busy) "Making the vault…" else "Make the vault")
    }
}

@Composable
private fun Existing(activity: SetupActivity, busy: Boolean, onDelete: () -> Unit) {
    val alias = remember { ComponentName(activity, "org.froggerpro.calculator.ShareTarget") }
    var share by remember {
        mutableStateOf(activity.packageManager.getComponentEnabledSetting(alias) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
    }
    var typed by remember { mutableStateOf("") }
    Text("The vault is set up. Open it in the calculator with your code and =.")
    Text("After five wrong codes the calculator waits longer before each new try, up to one minute. It doesn't show this.")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch(share, {
            share = it
            activity.packageManager.setComponentEnabledSetting(
                alias,
                if (it) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        })
        Text("Show Calculator in the Share menu for photos and files. Others can see that it is there.")
    }
    Text("Delete the vault and everything in it. This also deletes the decoy vault, and it can't be undone.")
    OutlinedTextField(typed, { typed = it }, label = { Text("Type DELETE") }, singleLine = true)
    OutlinedButton({ typed = ""; onDelete() }, enabled = !busy && typed == "DELETE") { Text("Delete the vault") }
}
