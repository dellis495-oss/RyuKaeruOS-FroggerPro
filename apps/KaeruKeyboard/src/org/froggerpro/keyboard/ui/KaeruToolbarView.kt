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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.froggerpro.keyboard.core.TermProfile
import org.froggerpro.keyboard.core.TerminalOverride

class KaeruToolbarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    interface Listener {
        fun onToggleKaeruPanel()
        fun onCycleTerminalOverride()
        fun onCycleTerminalProfile()
        fun onOpenClipboard()
        fun onOpenCommands()
        fun onOpenTools()
        fun onOpenEdit()
        fun onOpenSettings()
    }

    private companion object {
        const val SURFACE_LOW = "#0C1219"
        const val SURFACE_CARD = "#0F151D"
        const val BORDER = "#243242"
        const val EMERALD = "#3DDC84"
        const val EMERALD_DIM = "#143524"
        const val CYAN = "#38BDF8"
        const val CYAN_DIM = "#0E2A3A"
        const val AMBER = "#F59E0B"
        const val AMBER_DIM = "#2E210A"
        const val VIOLET = "#A78BFA"
        const val VIOLET_DIM = "#211938"
        const val TEXT_PRIMARY = "#EAEFF4"
    }

    private var listener: Listener? = null
    private val btnKaeru: TextView
    private val btnTerm: TextView
    private val btnProfile: TextView
    private val btnClip: TextView
    private val btnCmds: TextView
    private val btnTools: TextView
    private val btnEdit: TextView
    private val btnSettings: TextView

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor(SURFACE_LOW))

        val outer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }

        val scroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
        }
        val chipStrip = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        btnKaeru = makeChip("Kaeru", active = true) { listener?.onToggleKaeruPanel() }
        btnTerm = makeChip("Term", active = false) { listener?.onCycleTerminalOverride() }
        btnProfile = makeChip("SH", active = true) { listener?.onCycleTerminalProfile() }
        btnClip = makeChip("Clip", active = false) { listener?.onOpenClipboard() }
        btnCmds = makeChip("Cmd", active = false) { listener?.onOpenCommands() }
        btnTools = makeChip("Tools", active = false) { listener?.onOpenTools() }
        btnEdit = makeChip("Edit", active = false) { listener?.onOpenEdit() }
        btnSettings = makeChip("⚙", active = false) { listener?.onOpenSettings() }

        btnSettings.contentDescription = "Keyboard settings"
        btnProfile.contentDescription = "Switch terminal row profile"
        btnClip.contentDescription = "Private clipboard"
        btnCmds.contentDescription = "Snippets and generators"
        btnTools.contentDescription = "Offline text and codec tools"
        btnEdit.contentDescription = "Cursor and selection pad"

        chipStrip.addView(btnKaeru, chipLp())
        chipStrip.addView(btnTerm, chipLp())
        chipStrip.addView(btnProfile, chipLp())
        chipStrip.addView(btnClip, chipLp())
        chipStrip.addView(btnCmds, chipLp())
        chipStrip.addView(btnTools, chipLp())
        chipStrip.addView(btnEdit, chipLp())
        scroller.addView(chipStrip)

        outer.addView(scroller, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        outer.addView(btnSettings, chipLp().apply { leftMargin = dp(4) })

        addView(outer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val divider = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#663DDC84"), Color.parseColor(BORDER), Color.TRANSPARENT),
            )
        }
        addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)))
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    @JvmOverloads
    fun updateState(
        locked: Boolean,
        isTerminal: Boolean,
        override: TerminalOverride,
        panelOpen: Boolean,
        profile: TermProfile = TermProfile.SHELL,
    ) {
        btnKaeru.visibility = if (locked) GONE else VISIBLE
        btnClip.visibility = if (locked) GONE else VISIBLE
        btnCmds.visibility = if (locked) GONE else VISIBLE
        btnTools.visibility = if (locked) GONE else VISIBLE
        btnEdit.visibility = if (locked) GONE else VISIBLE
        btnProfile.visibility = if (isTerminal) VISIBLE else GONE

        btnTerm.text = when (override) {
            TerminalOverride.AUTO -> if (isTerminal) "Term:AUTO" else "Term"
            TerminalOverride.FORCE_ON -> "Term:ON"
            TerminalOverride.FORCE_OFF -> "Term:OFF"
        }
        btnProfile.text = profile.badge
        btnProfile.contentDescription = "Terminal row profile · ${profile.label}"
        when (profile) {
            TermProfile.SHELL -> styleChip(btnProfile, active = true, accentHex = EMERALD, fillHex = EMERALD_DIM)
            TermProfile.CODE -> styleChip(btnProfile, active = true, accentHex = VIOLET, fillHex = VIOLET_DIM)
            TermProfile.TMUX_FN -> styleChip(btnProfile, active = true, accentHex = AMBER, fillHex = AMBER_DIM)
        }

        btnKaeru.isSelected = panelOpen
        btnTerm.isSelected = isTerminal
        btnTerm.contentDescription = "Terminal mode · " + override.name.lowercase().replace('_', ' ')
        styleChip(btnTerm, active = isTerminal, accentHex = CYAN, fillHex = CYAN_DIM)
        styleChip(btnKaeru, active = panelOpen, accentHex = EMERALD, fillHex = EMERALD_DIM)
    }

    private fun makeChip(label: String, active: Boolean, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            styleChip(this, active = active)
            setOnClickListener { onClick() }
        }

    private fun styleChip(
        tv: TextView,
        active: Boolean,
        accentHex: String = EMERALD,
        fillHex: String = EMERALD_DIM,
    ) {
        val bg = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            if (active) {
                setColor(Color.parseColor(fillHex))
                setStroke(dp(1), Color.parseColor(accentHex))
            } else {
                setColor(Color.parseColor(SURFACE_CARD))
                setStroke(dp(1), Color.parseColor(BORDER))
            }
        }
        tv.background = bg
        tv.setTextColor(Color.parseColor(if (active) accentHex else TEXT_PRIMARY))
    }

    private fun chipLp(): LayoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply {
        setMargins(dp(2), 0, dp(2), 0)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
