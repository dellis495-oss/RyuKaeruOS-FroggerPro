// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruWindow
import org.froggerpro.launcher.home.ObscuredTouchGuard

/**
 * The terminal from anywhere: a drop-down sheet that slides over whatever app is open. Opened by
 * the edge handle ([TerminalEdgeHandle]) or Ctrl+Alt+T (a framework bookmark). It shares its
 * sessions with the home-screen terminal panel, blocks screenshots, never shows over the lock
 * screen, and closes when the screen turns off. Opening it again while it is shown closes it.
 */
class DropDownTerminalActivity : ComponentActivity() {
    private var full by mutableStateOf(false)
    private var overlayAllowed by mutableStateOf(false)
    private var edgeOn by mutableStateOf(true)

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Before applySize(): this creates the decor, and a floating theme resets the window size then.
        KaeruWindow.harden(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.35f)
        window.setGravity(Gravity.TOP)
        setFinishOnTouchOutside(true)
        applySize()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        setContent {
            KaeruTheme {
                Surface(
                    Modifier.fillMaxSize().clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(Modifier.fillMaxSize().statusBarsPadding()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.kaeru_dropdown_title),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            if (!overlayAllowed) {
                                TextButton(onClick = ::requestOverlay) {
                                    Text(stringResource(R.string.kaeru_dropdown_enable_edge), fontSize = 12.sp)
                                }
                            } else {
                                TextButton(onClick = {
                                    edgeOn = !edgeOn
                                    TerminalEdgeHandle.setEnabled(this@DropDownTerminalActivity, edgeOn)
                                }) {
                                    Text(
                                        stringResource(if (edgeOn) R.string.kaeru_dropdown_edge_on else R.string.kaeru_dropdown_edge_off),
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            TextButton(onClick = { full = !full; applySize() }) {
                                Text(stringResource(if (full) R.string.kaeru_dropdown_half else R.string.kaeru_dropdown_full), fontSize = 12.sp)
                            }
                            TextButton(onClick = ::finish) {
                                Text(stringResource(R.string.kaeru_dropdown_close), fontSize = 12.sp)
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) { TerminalPanel(close = ::finish) }
                        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.outline),
                            )
                        }
                    }
                }
            }
        }
    }

    // Runs before the window's own filter, which would drop covered touches without ending the gesture.
    private val touchGuard = ObscuredTouchGuard { super.dispatchTouchEvent(it) }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = touchGuard.onTouch(ev)

    override fun onResume() {
        super.onResume()
        overlayAllowed = Settings.canDrawOverlays(this)
        edgeOn = TerminalEdgeHandle.isEnabled(this)
        TerminalEdgeHandle.ensure(this)
    }

    /** Rotation and resizing do not recreate this activity (configChanges), so size the sheet again. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySize()
    }

    /** Ctrl+Alt+T or a swipe while the sheet is already open: toggle it closed. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        finish()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOff) }
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, R.anim.kaeru_drop_out)
    }

    private fun applySize() {
        val h = resources.displayMetrics.heightPixels
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, if (full) h else (h * 0.6f).toInt())
    }

    private fun requestOverlay() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    companion object {
        fun open(context: Context) {
            context.startActivity(
                Intent(context, DropDownTerminalActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
        }
    }
}
