// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class KaeruPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    enum class Mode { HOME, CLIPBOARD, COMMANDS }

    interface Listener {
        fun onClosePanel()
        fun onCommitText(text: String)
        fun onClearClipboard()
    }

    private companion object {
        const val BG_OBSIDIAN = "#070B0F"
        const val SURFACE_LOW = "#0C1219"
        const val SURFACE_CARD = "#0F151D"
        const val BORDER = "#243242"
        const val EMERALD = "#3DDC84"
        const val EMERALD_DIM = "#143524"
        const val CYAN = "#38BDF8"
        const val STEEL = "#8AB4F8"
        const val AMBER = "#F59E0B"
        const val VIOLET = "#A78BFA"
        const val CRIMSON = "#E83B30"
        const val TEXT_PRIMARY = "#EAEFF4"
        const val TEXT_MUTED = "#8C9BAE"
    }

    private data class PanelChip(val label: String, val accent: String, val onClick: () -> Unit)

    private var listener: Listener? = null
    private var lastClips: List<String> = emptyList()
    private val body: LinearLayout
    private val headerTitle: TextView
    private val tabHome: TextView
    private val tabClip: TextView
    private val tabCmd: TextView

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor(BG_OBSIDIAN))
        setPadding(dp(10), dp(8), dp(10), dp(8))

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle = TextView(context).apply {
            text = "RYŪ KAERU"
            setTextColor(Color.parseColor(EMERALD))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        tabHome = makeTabPill("DECK") { showMode(Mode.HOME, lastClips) }
        tabClip = makeTabPill("CLIP") { showMode(Mode.CLIPBOARD, lastClips) }
        tabCmd = makeTabPill("CMD") { showMode(Mode.COMMANDS, lastClips) }
        val closeBtn = TextView(context).apply {
            text = "✕"
            setTextColor(Color.parseColor(TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { listener?.onClosePanel() }
        }
        header.addView(headerTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(tabHome, tabLp())
        header.addView(tabClip, tabLp())
        header.addView(tabCmd, tabLp())
        header.addView(closeBtn)
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val hairline = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#733DDC84"), Color.parseColor(BORDER), Color.TRANSPARENT),
            )
        }
        addView(hairline, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(6)
            bottomMargin = dp(4)
        })

        val scroll = ScrollView(context)
        body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        scroll.addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(224)))
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    fun showMode(mode: Mode, clips: List<String>) {
        lastClips = clips
        body.removeAllViews()
        if (LockGate.isLocked(context)) {
            listener?.onClosePanel()
            return
        }
        styleTab(tabHome, mode == Mode.HOME)
        styleTab(tabClip, mode == Mode.CLIPBOARD)
        styleTab(tabCmd, mode == Mode.COMMANDS)
        when (mode) {
            Mode.HOME -> renderHome(clips)
            Mode.CLIPBOARD -> renderClipboard(clips)
            Mode.COMMANDS -> renderCommands()
        }
    }

    private fun renderHome(clips: List<String>) {
        headerTitle.text = "KAERU DECK"
        val apps = KaeruLauncher.apps(context)
        if (apps.isNotEmpty()) {
            addSectionLabel("KAERU SUITE", EMERALD)
            addChipRow(apps.map { PanelChip(it.label, EMERALD) { KaeruLauncher.launchApp(context, it.pkg); listener?.onClosePanel() } })
        }

        addSectionLabel("RYUHEART ROLES", CYAN)
        val roles = listOf(
            PanelChip("Shell", EMERALD) { KaeruLauncher.bridge(context, "shell"); listener?.onClosePanel() },
            PanelChip("Blue", CYAN) { KaeruLauncher.bridge(context, "role:BLUE"); listener?.onClosePanel() },
            PanelChip("OSINT", VIOLET) { KaeruLauncher.bridge(context, "role:OSINT"); listener?.onClosePanel() },
            PanelChip("Mobile", STEEL) { KaeruLauncher.bridge(context, "role:MOBILE"); listener?.onClosePanel() },
            PanelChip("Dark", VIOLET) { KaeruLauncher.bridge(context, "role:DARK"); listener?.onClosePanel() },
            PanelChip("RF", AMBER) { KaeruLauncher.bridge(context, "role:WIRELESS"); listener?.onClosePanel() },
        )
        addChipRow(roles)

        addSectionLabel("OS POSTURES", AMBER)
        val postures = listOf(
            PanelChip("Ops", EMERALD) { KaeruLauncher.bridge(context, "osmode:ops"); listener?.onClosePanel() },
            PanelChip("Dark", VIOLET) { KaeruLauncher.bridge(context, "osmode:dark"); listener?.onClosePanel() },
            PanelChip("Hardened", CYAN) { KaeruLauncher.bridge(context, "osmode:hardened"); listener?.onClosePanel() },
            PanelChip("Lab", STEEL) { KaeruLauncher.bridge(context, "osmode:lab"); listener?.onClosePanel() },
            PanelChip("RF", AMBER) { KaeruLauncher.bridge(context, "osmode:rf"); listener?.onClosePanel() },
        )
        addChipRow(postures)

        addSectionLabel("RECENT CLIPBOARD (${clips.size})", STEEL)
        renderClipRows(clips.take(6))
    }

    private fun renderClipboard(clips: List<String>) {
        headerTitle.text = "CLIPBOARD (${clips.size})"
        if (clips.isNotEmpty()) {
            addChipRow(listOf(PanelChip("Wipe Memory History", CRIMSON) { listener?.onClearClipboard(); showMode(Mode.CLIPBOARD, emptyList()) }))
        }
        renderClipRows(clips)
    }

    private fun renderCommands() {
        headerTitle.text = "FAVORITE CMDS"
        val favs = KaeruLauncher.favorites(context)
        if (favs.isEmpty()) {
            addMutedText("No saved RyuHeart favorite commands (or bridge unavailable).")
            return
        }
        for (fav in favs) {
            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                background = cardBg(BORDER)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setOnClickListener {
                    // Insert command text without trailing newline so it can be edited first.
                    listener?.onCommitText(fav.command.trimEnd('\r', '\n'))
                    listener?.onClosePanel()
                }
            }
            val titleTv = TextView(context).apply {
                text = fav.title
                setTextColor(Color.parseColor(EMERALD))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val cmdTv = TextView(context).apply {
                text = fav.command
                setTextColor(Color.parseColor(TEXT_PRIMARY))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            card.addView(titleTv)
            card.addView(cmdTv)
            body.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            })
        }
    }

    private fun renderClipRows(clips: List<String>) {
        if (clips.isEmpty()) {
            addMutedText("Clipboard history is empty (memory-only, wiped on screen lock).")
            return
        }
        for (item in clips) {
            val row = TextView(context).apply {
                text = item.replace('\n', ' ')
                setTextColor(Color.parseColor(TEXT_PRIMARY))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.MONOSPACE
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = cardBg(BORDER)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setOnClickListener {
                    listener?.onCommitText(item)
                    listener?.onClosePanel()
                }
            }
            body.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            })
        }
    }

    private fun addSectionLabel(label: String, accentHex: String) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(4))
        }
        val bar = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(Color.parseColor(accentHex))
            }
        }
        val tv = TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        row.addView(bar, LayoutParams(dp(3), dp(11)).apply { rightMargin = dp(6) })
        row.addView(tv)
        body.addView(row)
    }

    private fun addMutedText(msg: String) {
        val tv = TextView(context).apply {
            text = msg
            setTextColor(Color.parseColor(TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        body.addView(tv)
    }

    private fun addChipRow(items: List<PanelChip>) {
        val hsv = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        for (item in items) {
            val chip = TextView(context).apply {
                text = item.label
                setTextColor(Color.parseColor(item.accent))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                background = pillBg(item.accent)
                setPadding(dp(11), dp(6), dp(11), dp(6))
                setOnClickListener { item.onClick() }
            }
            row.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            })
        }
        hsv.addView(row)
        body.addView(hsv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(5)
        })
    }

    private fun makeTabPill(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        setPadding(dp(8), dp(3), dp(8), dp(3))
        setOnClickListener { onClick() }
    }

    private fun styleTab(tv: TextView, active: Boolean) {
        tv.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            if (active) {
                setColor(Color.parseColor(EMERALD_DIM))
                setStroke(dp(1), Color.parseColor(EMERALD))
            } else {
                setColor(Color.parseColor(SURFACE_LOW))
                setStroke(dp(1), Color.parseColor(BORDER))
            }
        }
        tv.setTextColor(Color.parseColor(if (active) EMERALD else TEXT_MUTED))
    }

    private fun tabLp(): LayoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
        rightMargin = dp(4)
    }

    private fun pillBg(strokeHex: String): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(10).toFloat()
        setColor(Color.parseColor(SURFACE_CARD))
        setStroke(dp(1), Color.parseColor(strokeHex))
    }

    private fun cardBg(strokeHex: String): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(10).toFloat()
        setColor(Color.parseColor(SURFACE_CARD))
        setStroke(dp(1), Color.parseColor(strokeHex))
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
