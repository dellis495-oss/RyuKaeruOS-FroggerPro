// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.android.inputmethod.latin.AudioAndHapticFeedbackManager
import org.froggerpro.keyboard.core.KeyEncoder
import org.froggerpro.keyboard.core.Mod
import org.froggerpro.keyboard.core.ModLevel
import org.froggerpro.keyboard.core.ModifierState
import org.froggerpro.keyboard.core.Output
import org.froggerpro.keyboard.core.TermKey
import org.froggerpro.keyboard.core.TermProfile

class TerminalRowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    interface OutputSink {
        fun send(output: Output)
    }

    private var mods: ModifierState = ModifierState()
    private var onSend: OutputSink? = null
    private var profile: TermProfile = TerminalPrefs.terminalProfile(context)
    private var ctrlBtn: TextView? = null
    private var altBtn: TextView? = null
    private var lastCtrlTapMs = 0L
    private var lastAltTapMs = 0L

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#111117"), Color.parseColor("#0A0A0E")),
        )
        val padH = dp(4)
        val padV = dp(4)
        setPadding(padH, padV, padH, padV)
        buildKeys()
    }

    fun bind(state: ModifierState, send: OutputSink) {
        mods = state
        onSend = send
        setProfile(TerminalPrefs.terminalProfile(context))
        refreshModifiers()
    }

    fun getProfile(): TermProfile = profile

    fun setProfile(newProfile: TermProfile) {
        if (profile == newProfile && childCount > 0) {
            refreshModifiers()
            return
        }
        profile = newProfile
        buildKeys()
        refreshModifiers()
    }

    fun refreshModifiers() {
        ctrlBtn?.let { styleKey(it, mods.ctrl, isChord = false) }
        altBtn?.let { styleKey(it, mods.alt, isChord = false) }
    }

    private fun buildKeys() {
        removeAllViews()
        ctrlBtn = null
        altBtn = null
        val keys = profile.keys()
        for (tk in keys) {
            val isChord = tk == TermKey.CHORD_CD || tk == TermKey.CHORD_ZR || tk == TermKey.CHORD_BA
            val tv = TextView(context).apply {
                text = if (tk.longLabel != null) "${tk.label}\n${tk.longLabel}" else tk.label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (tk.longLabel != null) 10f else 11.5f)
                typeface = Typeface.MONOSPACE
                setLineSpacing(0f, 0.85f)
                maxLines = 2
                includeFontPadding = false
                contentDescription = if (tk.longLabel != null) "${tk.label}, long press ${tk.longLabel}" else tk.label
                setOnClickListener {
                    haptic()
                    when (tk) {
                        TermKey.CTRL -> {
                            val now = SystemClock.uptimeMillis()
                            val dbl = (now - lastCtrlTapMs) in 1..320 && mods.ctrl == ModLevel.ONE_SHOT
                            lastCtrlTapMs = now
                            mods.tap(Mod.CTRL, dbl)
                            refreshModifiers()
                        }
                        TermKey.ALT -> {
                            val now = SystemClock.uptimeMillis()
                            val dbl = (now - lastAltTapMs) in 1..320 && mods.alt == ModLevel.ONE_SHOT
                            lastAltTapMs = now
                            mods.tap(Mod.ALT, dbl)
                            refreshModifiers()
                        }
                        else -> {
                            KeyEncoder.encode(tk, longPress = false, mods = mods)?.let { onSend?.send(it) }
                            refreshModifiers()
                        }
                    }
                }
                setOnLongClickListener {
                    if (tk.longLabel != null) {
                        haptic()
                        KeyEncoder.encode(tk, longPress = true, mods = mods)?.let { onSend?.send(it) }
                        refreshModifiers()
                        true
                    } else if (tk == TermKey.CTRL || tk == TermKey.ALT) {
                        haptic()
                        mods.tap(if (tk == TermKey.CTRL) Mod.CTRL else Mod.ALT, doubleTap = true)
                        refreshModifiers()
                        true
                    } else {
                        false
                    }
                }
            }
            styleKey(tv, ModLevel.OFF, isChord = isChord)
            if (tk == TermKey.CTRL) ctrlBtn = tv
            if (tk == TermKey.ALT) altBtn = tv
            val lp = LayoutParams(0, dp(36), 1f).apply {
                setMargins(dp(1), 0, dp(1), 0)
            }
            addView(tv, lp)
        }
    }

    private fun styleKey(tv: TextView, level: ModLevel, isChord: Boolean) {
        val bg = when (level) {
            ModLevel.OFF -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isChord) {
                    intArrayOf(Color.parseColor("#1D1B22"), Color.parseColor("#121118"))
                } else {
                    intArrayOf(Color.parseColor("#191922"), Color.parseColor("#121218"))
                },
            ).apply {
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), Color.parseColor(if (isChord) "#4D3B18" else "#2A2B36"))
            }
            ModLevel.ONE_SHOT -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#164731"), Color.parseColor("#0F3524")),
            ).apply {
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), Color.parseColor("#2CE896"))
            }
            ModLevel.LOCKED -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#2CE896"), Color.parseColor("#16B870")),
            ).apply {
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), Color.parseColor("#9FD8BE"))
            }
        }
        tv.background = bg
        tv.setTextColor(
            when (level) {
                ModLevel.OFF -> Color.parseColor(if (isChord) "#F59E0B" else "#F0F3F1")
                ModLevel.ONE_SHOT -> Color.parseColor("#2CE896")
                ModLevel.LOCKED -> Color.parseColor("#040E09")
            }
        )
    }

    private fun haptic() {
        if (TerminalPrefs.isTerminalHapticsEnabled(context)) {
            AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(0, this)
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
