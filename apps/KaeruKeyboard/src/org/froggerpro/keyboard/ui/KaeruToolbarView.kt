// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.froggerpro.keyboard.core.TerminalOverride

class KaeruToolbarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    interface Listener {
        fun onToggleKaeruPanel()
        fun onCycleTerminalOverride()
        fun onOpenClipboard()
        fun onOpenCommands()
        fun onOpenSettings()
    }

    private var listener: Listener? = null
    private val btnKaeru: TextView
    private val btnTerm: TextView
    private val btnClip: TextView
    private val btnCmds: TextView
    private val btnSettings: TextView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#070B0F"))
        setPadding(dp(6), dp(3), dp(6), dp(3))

        btnKaeru = makeChip("Kaeru", accent = true) { listener?.onToggleKaeruPanel() }
        btnTerm = makeChip("Term", accent = false) { listener?.onCycleTerminalOverride() }
        btnClip = makeChip("Clip", accent = false) { listener?.onOpenClipboard() }
        btnCmds = makeChip("Cmd", accent = false) { listener?.onOpenCommands() }
        btnSettings = makeChip("⚙", accent = false) { listener?.onOpenSettings() }

        addView(btnKaeru, chipLp())
        addView(btnTerm, chipLp())
        addView(btnClip, chipLp())
        addView(btnCmds, chipLp())
        addView(View(context), LayoutParams(0, 1, 1f))
        addView(btnSettings, chipLp())
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    fun updateState(locked: Boolean, isTerminal: Boolean, override: TerminalOverride, panelOpen: Boolean) {
        btnKaeru.visibility = if (locked) GONE else VISIBLE
        btnClip.visibility = if (locked) GONE else VISIBLE
        btnCmds.visibility = if (!locked && isTerminal) VISIBLE else GONE
        btnTerm.text = when (override) {
            TerminalOverride.AUTO -> if (isTerminal) "Term:AUTO" else "Term"
            TerminalOverride.FORCE_ON -> "Term:ON"
            TerminalOverride.FORCE_OFF -> "Term:OFF"
        }
        styleChip(btnTerm, active = isTerminal)
        styleChip(btnKaeru, active = panelOpen)
    }

    private fun makeChip(label: String, accent: Boolean, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            styleChip(this, active = accent)
            setOnClickListener { onClick() }
        }

    private fun styleChip(tv: TextView, active: Boolean) {
        val bg = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            if (active) {
                setColor(Color.parseColor("#143524"))
                setStroke(dp(1), Color.parseColor("#3DDC84"))
            } else {
                setColor(Color.parseColor("#111822"))
                setStroke(dp(1), Color.parseColor("#243242"))
            }
        }
        tv.background = bg
        tv.setTextColor(if (active) Color.parseColor("#3DDC84") else Color.parseColor("#EAEFF4"))
    }

    private fun chipLp(): LayoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply {
        setMargins(dp(2), 0, dp(2), 0)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
