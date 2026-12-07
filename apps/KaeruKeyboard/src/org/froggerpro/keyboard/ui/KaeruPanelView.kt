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

    private var listener: Listener? = null
    private val body: LinearLayout
    private val headerTitle: TextView

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor("#070B0F"))
        setPadding(dp(10), dp(8), dp(10), dp(8))

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle = TextView(context).apply {
            text = "RYŪ KAERU"
            setTextColor(Color.parseColor("#3DDC84"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val closeBtn = TextView(context).apply {
            text = "✕"
            setTextColor(Color.parseColor("#EAEFF4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(10), dp(2), dp(6), dp(2))
            setOnClickListener { listener?.onClosePanel() }
        }
        header.addView(headerTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn)
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(context)
        body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        scroll.addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(220)))
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    fun showMode(mode: Mode, clips: List<String>) {
        body.removeAllViews()
        if (LockGate.isLocked(context)) {
            listener?.onClosePanel()
            return
        }
        when (mode) {
            Mode.HOME -> renderHome(clips)
            Mode.CLIPBOARD -> renderClipboard(clips)
            Mode.COMMANDS -> renderCommands()
        }
    }

    private fun renderHome(clips: List<String>) {
        headerTitle.text = "KAERU PANEL"
        val apps = KaeruLauncher.apps(context)
        if (apps.isNotEmpty()) {
            addSectionLabel("APPS")
            addChipRow(apps.map { it.label to { KaeruLauncher.launchApp(context, it.pkg); listener?.onClosePanel() } })
        }

        addSectionLabel("RYUHEART ROLES")
        val roles = listOf(
            "Shell" to "shell",
            "Blue" to "role:BLUE",
            "OSINT" to "role:OSINT",
            "Mobile" to "role:MOBILE",
            "Dark" to "role:DARK",
            "RF" to "role:WIRELESS",
        )
        addChipRow(roles.map { (lbl, act) -> lbl to { KaeruLauncher.bridge(context, act); listener?.onClosePanel() } })

        addSectionLabel("POSTURES")
        val postures = listOf(
            "Ops" to "osmode:ops",
            "Dark" to "osmode:dark",
            "Hardened" to "osmode:hardened",
            "Lab" to "osmode:lab",
            "RF" to "osmode:rf",
        )
        addChipRow(postures.map { (lbl, act) -> lbl to { KaeruLauncher.bridge(context, act); listener?.onClosePanel() } }, accent = "#38BDF8")

        addSectionLabel("CLIPBOARD (${clips.size})")
        renderClipRows(clips.take(6))
    }

    private fun renderClipboard(clips: List<String>) {
        headerTitle.text = "CLIPBOARD HISTORY (${clips.size})"
        if (clips.isNotEmpty()) {
            addChipRow(listOf("Clear History" to { listener?.onClearClipboard(); renderClipboard(emptyList()) }), accent = "#EF4444")
        }
        renderClipRows(clips)
    }

    private fun renderCommands() {
        headerTitle.text = "RYUHEART FAVORITE COMMANDS"
        val favs = KaeruLauncher.favorites(context)
        if (favs.isEmpty()) {
            addMutedText("No saved RyuHeart favorite commands (or bridge unavailable).")
            return
        }
        for (fav in favs) {
            val row = TextView(context).apply {
                text = "${fav.title}\n${fav.command}"
                setTextColor(Color.parseColor("#EAEFF4"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.MONOSPACE
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = cardBg("#243242")
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setOnClickListener {
                    // Insert command text without trailing newline so it can be edited first.
                    listener?.onCommitText(fav.command.trimEnd('\r', '\n'))
                    listener?.onClosePanel()
                }
            }
            body.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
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
                setTextColor(Color.parseColor("#EAEFF4"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.MONOSPACE
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = cardBg("#1F2D3D")
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    listener?.onCommitText(item)
                    listener?.onClosePanel()
                }
            }
            body.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4)
            })
        }
    }

    private fun addSectionLabel(label: String) {
        val tv = TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#8C9BAE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(3))
        }
        body.addView(tv)
    }

    private fun addMutedText(msg: String) {
        val tv = TextView(context).apply {
            text = msg
            setTextColor(Color.parseColor("#8C9BAE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        body.addView(tv)
    }

    private fun addChipRow(items: List<Pair<String, () -> Unit>>, accent: String = "#3DDC84") {
        val hsv = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        for ((label, action) in items) {
            val chip = TextView(context).apply {
                text = label
                setTextColor(Color.parseColor(accent))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                background = cardBg(accent)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener { action() }
            }
            row.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            })
        }
        hsv.addView(row)
        body.addView(hsv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(4)
        })
    }

    private fun cardBg(strokeHex: String): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(Color.parseColor("#111822"))
        setStroke(dp(1), Color.parseColor(strokeHex))
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
