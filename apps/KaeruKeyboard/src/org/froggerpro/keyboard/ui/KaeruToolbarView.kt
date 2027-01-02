// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import com.android.inputmethod.latin.R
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
        const val SURFACE_LOW = "#0D0D11"
        const val SURFACE_SHEEN_TOP = "#191922"
        const val SURFACE_SHEEN_BOT = "#121218"
        const val SURFACE_CARD = "#14141A"
        const val BORDER = "#2A2B36"
        const val BORDER_SPECULAR = "#3A3D4D"
        const val EMERALD = "#16B870"
        const val EMERALD_GLOW = "#2CE896"
        const val EMERALD_DIM = "#0F3524"
        const val CYAN = "#9FD8BE"
        const val CYAN_DIM = "#1B2A24"
        const val AMBER = "#F59E0B"
        const val AMBER_DIM = "#2E210A"
        const val VIOLET = "#C6CDCA"
        const val VIOLET_DIM = "#252630"
        const val TEXT_PRIMARY = "#F0F3F1"
    }

    private var listener: Listener? = null
    private val burnTrack: View
    private val burnFill: View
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
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#111118"), Color.parseColor(SURFACE_LOW)),
        )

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
                intArrayOf(Color.parseColor("#8C2CE896"), Color.parseColor(BORDER), Color.TRANSPARENT),
            )
        }
        addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)))

        burnTrack = View(context).apply {
            setBackgroundColor(Color.parseColor("#0D0D11"))
            visibility = GONE
        }
        burnFill = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor(EMERALD), Color.parseColor(EMERALD_GLOW)),
            )
            visibility = GONE
        }
        val burnWrap = android.widget.FrameLayout(context).apply {
            addView(burnTrack, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(2)))
            addView(burnFill, android.widget.FrameLayout.LayoutParams(0, dp(2)))
        }
        addView(burnWrap, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** Updates the live 2dp clipboard burn countdown bar beneath the toolbar. */
    fun updateBurnProgress(remainingMs: Long?, fractionRemaining: Float) {
        val frac = fractionRemaining.coerceIn(0f, 1f)
        if (remainingMs == null || frac <= 0f) {
            burnTrack.visibility = GONE
            burnFill.visibility = GONE
            return
        }
        burnTrack.visibility = VISIBLE
        burnFill.visibility = VISIBLE
        val colorHex = when {
            frac < 0.20f -> "#F0524F"
            frac < 0.50f -> AMBER
            else -> EMERALD_GLOW
        }
        burnFill.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor(colorHex), Color.parseColor(colorHex)),
        )
        post {
            val w = burnTrack.width
            if (w > 0) {
                val lp = burnFill.layoutParams
                lp.width = (w * frac).toInt().coerceAtLeast(dp(2))
                burnFill.layoutParams = lp
            }
        }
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
            typeface = resources.getFont(R.font.barlow_bold)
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
        val bg = if (active) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    if (fillHex == EMERALD_DIM) Color.parseColor("#164731") else Color.parseColor(fillHex),
                    Color.parseColor(fillHex),
                ),
            ).apply {
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.parseColor(if (accentHex == EMERALD) EMERALD_GLOW else accentHex))
            }
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor(SURFACE_SHEEN_TOP), Color.parseColor(SURFACE_SHEEN_BOT)),
            ).apply {
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.parseColor(BORDER_SPECULAR))
            }
        }
        tv.background = bg
        tv.setTextColor(Color.parseColor(if (active) (if (accentHex == EMERALD) EMERALD_GLOW else accentHex) else TEXT_PRIMARY))
    }

    private fun chipLp(): LayoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply {
        setMargins(dp(2), 0, dp(2), 0)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
