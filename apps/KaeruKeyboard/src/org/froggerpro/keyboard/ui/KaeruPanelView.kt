// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import com.android.inputmethod.latin.R
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.android.inputmethod.latin.AudioAndHapticFeedbackManager
import org.froggerpro.keyboard.core.ClipEntry
import org.froggerpro.keyboard.core.ClipFilter
import org.froggerpro.keyboard.core.ClipHistory
import org.froggerpro.keyboard.core.ClipTtl
import org.froggerpro.keyboard.core.GeneratorKind
import org.froggerpro.keyboard.core.KeyEncoder
import org.froggerpro.keyboard.core.OpSecPasteHygiene
import org.froggerpro.keyboard.core.SecretGen
import org.froggerpro.keyboard.core.SecretKind
import org.froggerpro.keyboard.core.Snippet
import org.froggerpro.keyboard.core.SnippetBank
import org.froggerpro.keyboard.core.SnippetCategory
import org.froggerpro.keyboard.core.TextTools
import org.froggerpro.keyboard.core.TextTransform
import org.froggerpro.keyboard.core.TransformResult

class KaeruPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    enum class Mode { HOME, CLIPBOARD, COMMANDS, TOOLS, EDIT }

    enum class EditAction {
        SELECT_ALL, CUT, COPY, PASTE, PASTE_SINGLE_LINE, UNDO, REDO
    }

    interface Listener {
        fun onClosePanel()
        fun onCommitText(text: String)
        fun onClearClipboard()
        fun onRequestClips(): List<String>
        fun onRequestClipEntries(): List<ClipEntry>
        fun onTogglePinClip(text: String)
        fun onDeleteClip(text: String)
        fun onCycleClipTtl(): ClipTtl
        fun onRequestClipTtl(): ClipTtl
        fun onRequestSelectedText(): String?
        fun onSendKey(keyCode: Int, meta: Int)
        fun onEditAction(action: EditAction)
    }

    private companion object {
        const val BG_OBSIDIAN = "#050507"
        const val SURFACE_LOW = "#0D0D11"
        const val SURFACE_CARD = "#14141A"
        const val SURFACE_SHEEN_TOP = "#191922"
        const val SURFACE_SHEEN_BOT = "#121218"
        const val SURFACE_ALT = "#1C1C24"
        const val SURFACE_HIGHEST = "#252630"
        const val BORDER = "#2A2B36"
        const val BORDER_SPECULAR = "#3A3D4D"
        const val EMERALD = "#16B870"
        const val EMERALD_GLOW = "#2CE896"
        const val EMERALD_DIM = "#0F3524"
        const val CYAN = "#9FD8BE"
        const val CYAN_DIM = "#1B2A24"
        const val STEEL = "#9FD8BE"
        const val AMBER = "#F59E0B"
        const val AMBER_DIM = "#2E210A"
        const val VIOLET = "#C6CDCA"
        const val VIOLET_DIM = "#252630"
        const val CRIMSON = "#F0524F"
        const val CRIMSON_DIM = "#3A1416"
        const val TEXT_PRIMARY = "#F0F3F1"
        const val TEXT_MUTED = "#A0A9A6"
        const val TEXT_DIM = "#6E7774"
    }

    private data class PanelChip(
        val label: String,
        val accent: String,
        val fill: String = SURFACE_CARD,
        val onClick: () -> Unit,
    )

    private data class PadCell(
        val label: String,
        val textColor: String,
        val bgColor: String,
        val onClick: () -> Unit,
    )

    private enum class ToolsSource { AUTO, SELECTION, CLIPBOARD, CHAINED }

    private var listener: Listener? = null
    private var revealClips = false
    private var clipFilter = ClipFilter.ALL
    private var cmdCategory = SnippetCategory.FAVORITES
    private var cmdStatusMsg: String? = null
    private var selectMode = false
    private var toolsSource = ToolsSource.AUTO
    private var toolsOverrideInput: String? = null
    private var toolsRevealInput = false
    private var toolsAutoInsert = false
    private var toolsLastTransform: TextTransform? = null
    private var toolsResult: TransformResult? = null
    private var currentMode = Mode.HOME
    private var lastClips: List<String> = emptyList()
    private var cmdLoadGen = 0

    private val body: LinearLayout
    private val headerTitle: TextView
    private val tabHome: TextView
    private val tabClip: TextView
    private val tabCmd: TextView
    private val tabTools: TextView
    private val tabEdit: TextView

    init {
        orientation = VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#0B0B10"), Color.parseColor(BG_OBSIDIAN)),
        )
        setPadding(dp(10), dp(7), dp(10), dp(9))

        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle = TextView(context).apply {
            text = "RYŪ KAERU"
            setTextColor(Color.parseColor(EMERALD))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = resources.getFont(R.font.barlow_bold)
            letterSpacing = 0.08f
        }
        val closeBtn = TextView(context).apply {
            text = "✕"
            contentDescription = "Close Kaeru panel"
            minimumWidth = dp(40)
            minimumHeight = dp(34)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { listener?.onClosePanel() }
        }
        titleRow.addView(headerTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(closeBtn)
        addView(titleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val tabRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabHome = makeTabPill("DECK") { showMode(Mode.HOME, listener?.onRequestClips() ?: lastClips) }
        tabClip = makeTabPill("CLIP") { showMode(Mode.CLIPBOARD, listener?.onRequestClips() ?: lastClips) }
        tabCmd = makeTabPill("CMD") { showMode(Mode.COMMANDS, listener?.onRequestClips() ?: lastClips) }
        tabTools = makeTabPill("TOOLS") { showMode(Mode.TOOLS, listener?.onRequestClips() ?: lastClips) }
        tabEdit = makeTabPill("EDIT") { showMode(Mode.EDIT, listener?.onRequestClips() ?: lastClips) }
        tabRow.addView(tabHome, tabLp())
        tabRow.addView(tabClip, tabLp())
        tabRow.addView(tabCmd, tabLp())
        tabRow.addView(tabTools, tabLp())
        tabRow.addView(tabEdit, tabLp().apply { rightMargin = 0 })
        addView(tabRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        val hairline = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#992CE896"), Color.parseColor(BORDER), Color.TRANSPARENT),
            )
        }
        addView(hairline, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(5)
            bottomMargin = dp(4)
        })

        val scroll = ScrollView(context)
        body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(3), 0, dp(4))
        }
        scroll.addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(224)))
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    fun refreshHistory(clips: List<String>) = showMode(currentMode, clips)

    fun forgetHistory() {
        cmdLoadGen++
        revealClips = false
        toolsRevealInput = false
        toolsOverrideInput = null
        toolsResult = null
        toolsLastTransform = null
        cmdStatusMsg = null
        selectMode = false
        lastClips = emptyList()
        body.removeAllViews()
    }

    fun showMode(mode: Mode, clips: List<String>) {
        cmdLoadGen++
        if (mode != currentMode) {
            (body.parent as? ScrollView)?.scrollTo(0, 0)
            cmdStatusMsg = null
            if (mode == Mode.TOOLS) {
                toolsSource = ToolsSource.AUTO
                toolsOverrideInput = null
                toolsResult = null
                toolsLastTransform = null
            }
        }
        if (mode != currentMode || clips != lastClips) revealClips = false
        currentMode = mode
        lastClips = clips
        body.removeAllViews()
        if (LockGate.isLocked(context)) {
            listener?.onClosePanel()
            return
        }
        styleTab(tabHome, mode == Mode.HOME)
        styleTab(tabClip, mode == Mode.CLIPBOARD)
        styleTab(tabCmd, mode == Mode.COMMANDS)
        styleTab(tabTools, mode == Mode.TOOLS)
        styleTab(tabEdit, mode == Mode.EDIT)
        when (mode) {
            Mode.HOME -> renderHome(clips)
            Mode.CLIPBOARD -> renderClipboard()
            Mode.COMMANDS -> renderCommands()
            Mode.TOOLS -> renderTools()
            Mode.EDIT -> renderEdit()
        }
    }

    private fun renderHome(clips: List<String>) {
        headerTitle.text = "KAERU DECK"
        val apps = KaeruLauncher.apps(context)
        if (apps.isNotEmpty()) {
            addSectionLabel("KAERU SUITE", EMERALD)
            addChipRow(apps.map { PanelChip(it.label, EMERALD) { KaeruLauncher.launchApp(context, it.pkg); listener?.onClosePanel() } })
        }

        addSectionLabel("EPHEMERAL SECRETS (CSPRNG)", EMERALD_GLOW)
        addChipRow(SecretKind.values().map { kind ->
            PanelChip(kind.label, EMERALD_GLOW, EMERALD_DIM) {
                haptic()
                val secret = SecretGen.generate(kind)
                listener?.onCommitText(secret.value)
                listener?.onClosePanel()
            }
        })

        addSectionLabel("OFFLINE WORKBENCH", CYAN)
        addChipRow(listOf(
            PanelChip("Tools · Codec/Hash", CYAN) { showMode(Mode.TOOLS, listener?.onRequestClips().orEmpty()) },
            PanelChip("Edit · Cursor Pad", VIOLET) { showMode(Mode.EDIT, listener?.onRequestClips().orEmpty()) },
            PanelChip("Generate · CSPRNG", AMBER) {
                cmdCategory = SnippetCategory.GENERATE
                showMode(Mode.COMMANDS, listener?.onRequestClips().orEmpty())
            },
            PanelChip("Clipboard (${clips.size})", STEEL) { showMode(Mode.CLIPBOARD, listener?.onRequestClips().orEmpty()) },
        ))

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
    }

    private fun renderClipboard() {
        val allEntries = listener?.onRequestClipEntries()
            ?: lastClips.map { ClipEntry(it, 0L, false) }
        val ttl = listener?.onRequestClipTtl() ?: TerminalPrefs.clipTtl(context)
        val filtered = when (clipFilter) {
            ClipFilter.ALL -> allEntries
            ClipFilter.URLS -> allEntries.filter { ClipHistory.isUrl(it.text) }
            ClipFilter.CODE -> allEntries.filter { ClipHistory.isCode(it.text) }
            ClipFilter.PINNED -> allEntries.filter { it.pinned }
        }
        val nextBurnMs = allEntries
            .filter { !it.pinned }
            .takeIf { ttl != ClipTtl.UNTIL_LOCK && it.isNotEmpty() }
            ?.minOfOrNull { entry ->
                val elapsedMs = ((System.nanoTime() - entry.createdNanos).coerceAtLeast(0L)) / 1_000_000L
                (ttl.durationMs - elapsedMs).coerceAtLeast(0L)
            }
        val burnSuffix = if (nextBurnMs != null) " · BURN ${ClipHistory.formatCountdown(nextBurnMs)}" else ""
        headerTitle.text = "CLIPBOARD (${allEntries.size}) · TTL ${ttl.label.uppercase()}$burnSuffix"

        if (nextBurnMs != null && ttl != ClipTtl.UNTIL_LOCK) {
            val frac = (nextBurnMs.toFloat() / ttl.durationMs.toFloat()).coerceIn(0f, 1f)
            val barColor = when {
                frac < 0.20f -> CRIMSON
                frac < 0.50f -> AMBER
                else -> EMERALD_GLOW
            }
            val barWrap = android.widget.FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    setColor(Color.parseColor(SURFACE_LOW))
                    setStroke(dp(1), Color.parseColor(BORDER))
                }
            }
            val barFill = View(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    setColor(Color.parseColor(barColor))
                }
            }
            barWrap.addView(barFill, android.widget.FrameLayout.LayoutParams(0, dp(4)))
            body.addView(barWrap, LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply {
                bottomMargin = dp(6)
            })
            barWrap.post {
                val w = barWrap.width
                if (w > 0) {
                    val lp = barFill.layoutParams
                    lp.width = (w * frac).toInt().coerceAtLeast(dp(4))
                    barFill.layoutParams = lp
                }
            }
        }

        val controls = mutableListOf(
            PanelChip(
                if (revealClips) "Hide previews" else "Show previews",
                CYAN,
                if (revealClips) CYAN_DIM else SURFACE_CARD,
            ) {
                revealClips = !revealClips
                renderClipboardRefresh()
            },
            PanelChip("TTL: ${ttl.label}", AMBER, AMBER_DIM) {
                listener?.onCycleClipTtl()
                renderClipboardRefresh()
            },
        )
        if (allEntries.isNotEmpty()) {
            controls.add(PanelChip("Clear all", CRIMSON, CRIMSON_DIM) {
                listener?.onClearClipboard()
                showMode(Mode.CLIPBOARD, emptyList())
            })
        }
        addChipRow(controls)

        addChipRow(ClipFilter.values().map { f ->
            val active = f == clipFilter
            val count = when (f) {
                ClipFilter.ALL -> allEntries.size
                ClipFilter.URLS -> allEntries.count { ClipHistory.isUrl(it.text) }
                ClipFilter.CODE -> allEntries.count { ClipHistory.isCode(it.text) }
                ClipFilter.PINNED -> allEntries.count { it.pinned }
            }
            PanelChip(
                "${f.label} ($count)",
                if (active) EMERALD else TEXT_MUTED,
                if (active) EMERALD_DIM else SURFACE_LOW,
            ) {
                clipFilter = f
                renderClipboardRefresh()
            }
        })

        if (filtered.isEmpty()) {
            val emptyMsg = if (allEntries.isEmpty()) {
                "Clipboard history is empty (TTL: ${ttl.label}; always cleared on screen lock)."
            } else {
                "No clips match '${clipFilter.label}' filter."
            }
            addMutedText(emptyMsg)
            return
        }

        addMutedText("Tap clip to paste · 1L = single-line · PIN survives TTL until lock")
        for ((index, entry) in filtered.withIndex()) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg(if (entry.pinned) AMBER else BORDER)
                setPadding(dp(9), dp(6), dp(6), dp(6))
            }
            val labelTv = TextView(context).apply {
                val pinPrefix = if (entry.pinned) "[PIN] " else ""
                text = if (revealClips) {
                    pinPrefix + entry.text.take(140).replace('\n', ' ').replace('\r', ' ')
                } else {
                    "${pinPrefix}Clip ${index + 1} · ${entry.text.length} chars"
                }
                minimumHeight = dp(38)
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(Color.parseColor(TEXT_PRIMARY))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener {
                    if (LockGate.isLocked(context) || listener?.onRequestClips()?.contains(entry.text) != true) {
                        forgetHistory()
                        listener?.onClosePanel()
                        return@setOnClickListener
                    }
                    listener?.onCommitText(entry.text)
                    listener?.onClosePanel()
                }
            }
            val oneLineBtn = makeCompactAction("1L", CYAN, SURFACE_ALT) {
                if (LockGate.isLocked(context) || listener?.onRequestClips()?.contains(entry.text) != true) {
                    forgetHistory()
                    listener?.onClosePanel()
                    return@makeCompactAction
                }
                listener?.onCommitText(ClipHistory.toSingleLine(entry.text))
                listener?.onClosePanel()
            }
            val pinBtn = makeCompactAction(
                if (entry.pinned) "★" else "☆",
                if (entry.pinned) AMBER else TEXT_MUTED,
                if (entry.pinned) AMBER_DIM else SURFACE_ALT,
            ) {
                listener?.onTogglePinClip(entry.text)
                renderClipboardRefresh()
            }
            val delBtn = makeCompactAction("✕", CRIMSON, SURFACE_ALT) {
                listener?.onDeleteClip(entry.text)
                renderClipboardRefresh()
            }
            oneLineBtn.contentDescription = "Paste single line"
            pinBtn.contentDescription = if (entry.pinned) "Unpin clip" else "Pin clip until lock"
            delBtn.contentDescription = "Delete clip"

            row.addView(labelTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
            row.addView(oneLineBtn, compactActionLp())
            row.addView(pinBtn, compactActionLp())
            row.addView(delBtn, compactActionLp().apply { rightMargin = 0 })

            body.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            })
        }
    }

    private fun renderClipboardRefresh() {
        body.removeAllViews()
        if (LockGate.isLocked(context)) {
            listener?.onClosePanel()
            return
        }
        lastClips = listener?.onRequestClips().orEmpty()
        renderClipboard()
    }

    private fun renderCommands() {
        headerTitle.text = "CMD · ${cmdCategory.label.uppercase()}"
        addChipRow(SnippetCategory.values().map { cat ->
            val active = cat == cmdCategory
            PanelChip(
                cat.label,
                if (active) EMERALD else TEXT_MUTED,
                if (active) EMERALD_DIM else SURFACE_LOW,
            ) {
                cmdCategory = cat
                cmdStatusMsg = null
                showMode(Mode.COMMANDS, listener?.onRequestClips() ?: lastClips)
            }
        })

        when (cmdCategory) {
            SnippetCategory.FAVORITES -> renderRyuFavorites()
            SnippetCategory.TARGETS -> renderRyuTargets()
            SnippetCategory.SHELL,
            SnippetCategory.GIT_DEV,
            SnippetCategory.REGEX_SQL -> renderStaticSnippets(SnippetBank.snippetsFor(cmdCategory))
            SnippetCategory.GENERATE -> renderGenerators()
            SnippetCategory.MY_SNIPPETS -> renderMySnippets()
        }
    }

    private fun renderRyuFavorites() {
        val gen = ++cmdLoadGen
        addMutedText("Loading RyuHeart favorite commands…")
        val appCtx = context.applicationContext
        Thread {
            val favs = KaeruLauncher.favorites(appCtx)
            post {
                if (gen != cmdLoadGen || currentMode != Mode.COMMANDS || cmdCategory != SnippetCategory.FAVORITES) {
                    return@post
                }
                // Keep category strip (index 0), replace content below it.
                while (body.childCount > 1) body.removeViewAt(body.childCount - 1)
                if (LockGate.isLocked(context)) {
                    listener?.onClosePanel()
                    return@post
                }
                if (favs.isEmpty()) {
                    addMutedText("No saved RyuHeart favorite commands (or bridge unavailable). Try offline Shell, Git/Dev, Generate, or My Snippets:")
                    addChipRow(listOf(
                        PanelChip("Shell", EMERALD) { cmdCategory = SnippetCategory.SHELL; showMode(Mode.COMMANDS, lastClips) },
                        PanelChip("Git / Dev", CYAN) { cmdCategory = SnippetCategory.GIT_DEV; showMode(Mode.COMMANDS, lastClips) },
                        PanelChip("Generate", AMBER) { cmdCategory = SnippetCategory.GENERATE; showMode(Mode.COMMANDS, lastClips) },
                        PanelChip("My Snippets", VIOLET) { cmdCategory = SnippetCategory.MY_SNIPPETS; showMode(Mode.COMMANDS, lastClips) },
                    ))
                    return@post
                }
                for (fav in favs) {
                    addSnippetCard(fav.title, fav.command, EMERALD) {
                        listener?.onCommitText(fav.command.trimEnd('\r', '\n'))
                        listener?.onClosePanel()
                    }
                }
            }
        }.start()
    }

    private fun renderRyuTargets() {
        val gen = ++cmdLoadGen
        addMutedText("Loading live RyuHeart engagement variables…")
        val appCtx = context.applicationContext
        Thread {
            val vars = KaeruLauncher.activeTargets(appCtx)
            post {
                if (gen != cmdLoadGen || currentMode != Mode.COMMANDS || cmdCategory != SnippetCategory.TARGETS) {
                    return@post
                }
                while (body.childCount > 1) body.removeViewAt(body.childCount - 1)
                if (LockGate.isLocked(context)) {
                    listener?.onClosePanel()
                    return@post
                }
                if (vars.isEmpty()) {
                    addMutedText("No active RyuHeart targets set (\$TARGET, \$DOMAIN, \$URL, \$IFACE, \$ADB_TARGET). Set engagement variables in RyuHeart to insert them here in 1 tap.")
                    return@post
                }
                addMutedText("Tap any active RyuHeart variable to paste its value into the current field:")
                for (entry in vars) {
                    addSnippetCard("\$${entry.key}", entry.value, AMBER) {
                        listener?.onCommitText(entry.value)
                        listener?.onClosePanel()
                    }
                }
            }
        }.start()
    }

    private fun renderStaticSnippets(snippets: List<Snippet>) {
        for (snip in snippets) {
            addSnippetCard(snip.title, snip.body, CYAN) {
                listener?.onCommitText(snip.body.trimEnd('\r', '\n'))
                listener?.onClosePanel()
            }
        }
    }

    private fun renderGenerators() {
        addMutedText("100% local CSPRNG / clock · Tap any generator to insert directly")
        for (kind in GeneratorKind.values()) {
            val subtitle = if (!kind.isSecret) {
                "${kind.description}  ·  ${SnippetBank.generate(kind)}"
            } else {
                "${kind.description}  ·  tap to roll & insert"
            }
            addSnippetCard(kind.label, subtitle, AMBER) {
                haptic()
                val generated = SnippetBank.generate(kind)
                listener?.onCommitText(generated)
                listener?.onClosePanel()
            }
        }
    }

    private fun renderMySnippets() {
        addChipRow(listOf(
            PanelChip("+ From Selection", EMERALD, EMERALD_DIM) {
                val sel = listener?.onRequestSelectedText()?.trimEnd('\r', '\n')
                if (sel.isNullOrBlank()) {
                    cmdStatusMsg = "No selected text in active field."
                } else {
                    TerminalPrefs.addUserSnippet(context, "", sel)
                    cmdStatusMsg = "Saved selection to My Snippets."
                }
                showMode(Mode.COMMANDS, listener?.onRequestClips() ?: lastClips)
            },
            PanelChip("+ From Clip", CYAN, CYAN_DIM) {
                val clip = listener?.onRequestClips()?.firstOrNull()?.trimEnd('\r', '\n')
                if (clip.isNullOrBlank()) {
                    cmdStatusMsg = "Clipboard history is empty."
                } else {
                    TerminalPrefs.addUserSnippet(context, "", clip)
                    cmdStatusMsg = "Saved latest clip to My Snippets."
                }
                showMode(Mode.COMMANDS, listener?.onRequestClips() ?: lastClips)
            },
        ))
        cmdStatusMsg?.let { addMutedText(it) }

        val snippets = TerminalPrefs.userSnippets(context)
        if (snippets.isEmpty()) {
            addMutedText("No saved snippets yet. Select text or copy a command, then tap + From Selection / + From Clip (or manage in Kaeru Settings).")
            return
        }
        for (snip in snippets) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg(BORDER)
                setPadding(dp(10), dp(7), dp(6), dp(7))
            }
            val textCol = LinearLayout(context).apply {
                orientation = VERTICAL
                setOnClickListener {
                    listener?.onCommitText(snip.body.trimEnd('\r', '\n'))
                    listener?.onClosePanel()
                }
            }
            val titleTv = TextView(context).apply {
                text = snip.title
                setTextColor(Color.parseColor(VIOLET))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = resources.getFont(R.font.barlow_bold)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val bodyTv = TextView(context).apply {
                text = snip.body
                setTextColor(Color.parseColor(TEXT_PRIMARY))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            textCol.addView(titleTv)
            textCol.addView(bodyTv)
            val delBtn = makeCompactAction("✕", CRIMSON, SURFACE_ALT) {
                TerminalPrefs.deleteUserSnippet(context, snip.id)
                cmdStatusMsg = "Deleted '${snip.title}'."
                showMode(Mode.COMMANDS, listener?.onRequestClips() ?: lastClips)
            }
            delBtn.contentDescription = "Delete snippet"
            row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
            row.addView(delBtn, compactActionLp().apply { rightMargin = 0 })
            body.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            })
        }
    }

    private fun resolveToolsInput(): Pair<String, String?> {
        val selected = listener?.onRequestSelectedText()?.takeIf { it.isNotEmpty() }
        val clip = listener?.onRequestClips()?.firstOrNull()?.takeIf { it.isNotEmpty() }
        return when (toolsSource) {
            ToolsSource.CHAINED -> "Chained" to toolsOverrideInput
            ToolsSource.SELECTION -> "Selection" to selected
            ToolsSource.CLIPBOARD -> "Clipboard" to clip
            ToolsSource.AUTO -> {
                if (selected != null) "Selection" to selected
                else "Clipboard" to clip
            }
        }
    }

    private fun renderTools() {
        headerTitle.text = "OFFLINE TEXT & CODEC TOOLS"
        val (srcLabel, inputText) = resolveToolsInput()

        addChipRow(listOf(
            PanelChip(
                "Use Sel",
                if (srcLabel == "Selection") EMERALD else TEXT_MUTED,
                if (srcLabel == "Selection") EMERALD_DIM else SURFACE_LOW,
            ) {
                toolsSource = ToolsSource.SELECTION
                toolsOverrideInput = null
                toolsResult = null
                renderToolsRefresh()
            },
            PanelChip(
                "Use Clip",
                if (srcLabel == "Clipboard") CYAN else TEXT_MUTED,
                if (srcLabel == "Clipboard") CYAN_DIM else SURFACE_LOW,
            ) {
                toolsSource = ToolsSource.CLIPBOARD
                toolsOverrideInput = null
                toolsResult = null
                renderToolsRefresh()
            },
            PanelChip(
                if (toolsRevealInput) "Hide input" else "Reveal input",
                STEEL,
                if (toolsRevealInput) SURFACE_ALT else SURFACE_CARD,
            ) {
                toolsRevealInput = !toolsRevealInput
                renderToolsRefresh()
            },
            PanelChip(
                if (toolsAutoInsert) "Auto-Insert: ON" else "Preview first",
                if (toolsAutoInsert) AMBER else TEXT_MUTED,
                if (toolsAutoInsert) AMBER_DIM else SURFACE_LOW,
            ) {
                toolsAutoInsert = !toolsAutoInsert
                renderToolsRefresh()
            },
        ))

        val inputCard = TextView(context).apply {
            text = if (inputText == null) {
                "Source ($srcLabel): empty — select text or copy to clipboard."
            } else if (toolsRevealInput) {
                "$srcLabel (${inputText.length}c): ${inputText.take(140).replace('\n', ' ')}"
            } else {
                "$srcLabel · ${inputText.length} chars ready (tap Reveal input to inspect)"
            }
            setTextColor(Color.parseColor(if (inputText != null) TEXT_PRIMARY else TEXT_MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            background = cardBg(BORDER)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        body.addView(inputCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(5)
        })

        // Show preview/error card if a transform ran
        toolsResult?.let { res ->
            when (res) {
                is TransformResult.Ok -> {
                    val card = LinearLayout(context).apply {
                        orientation = VERTICAL
                        background = cardBg(EMERALD)
                        setPadding(dp(10), dp(7), dp(10), dp(7))
                    }
                    val hdr = TextView(context).apply {
                        text = "${toolsLastTransform?.label ?: "Result"} · ${res.output.length} chars"
                        setTextColor(Color.parseColor(EMERALD))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = resources.getFont(R.font.barlow_bold)
                    }
                    val preview = TextView(context).apply {
                        text = res.output.take(360)
                        setTextColor(Color.parseColor(TEXT_PRIMARY))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.MONOSPACE
                        maxLines = 4
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    val actions = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        setPadding(0, dp(6), 0, 0)
                    }
                    val insertBtn = makeActionChip("Insert", EMERALD, EMERALD_DIM) {
                        listener?.onCommitText(res.output)
                        listener?.onClosePanel()
                    }
                    val chainBtn = makeActionChip("Chain → Input", CYAN, CYAN_DIM) {
                        toolsOverrideInput = res.output
                        toolsSource = ToolsSource.CHAINED
                        toolsResult = null
                        renderToolsRefresh()
                    }
                    val clearBtn = makeActionChip("Clear", TEXT_MUTED, SURFACE_LOW) {
                        toolsResult = null
                        renderToolsRefresh()
                    }
                    actions.addView(insertBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
                    actions.addView(chainBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
                    actions.addView(clearBtn)
                    card.addView(hdr)
                    card.addView(preview)
                    card.addView(actions)
                    body.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(6)
                    })
                }
                is TransformResult.Err -> {
                    val errTv = TextView(context).apply {
                        text = "${toolsLastTransform?.label ?: "Transform"} error: ${res.message}"
                        setTextColor(Color.parseColor(CRIMSON))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        typeface = Typeface.MONOSPACE
                        background = cardBg(CRIMSON)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                    }
                    body.addView(errTv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(6)
                    })
                }
            }
        }

        val runTransform: (TextTransform) -> Unit = { transform ->
            haptic()
            val (_, currentInput) = resolveToolsInput()
            toolsLastTransform = transform
            if (currentInput.isNullOrEmpty()) {
                toolsResult = TransformResult.Err("No selection or clipboard text available")
                renderToolsRefresh()
            } else {
                val res = TextTools.apply(transform, currentInput)
                if (toolsAutoInsert && res is TransformResult.Ok) {
                    listener?.onCommitText(res.output)
                    listener?.onClosePanel()
                } else {
                    toolsResult = res
                    renderToolsRefresh()
                }
            }
        }

        addSectionLabel("CODEC & HASH", CYAN)
        addChipRow(listOf(
            TextTransform.BASE64_ENCODE,
            TextTransform.BASE64_DECODE,
            TextTransform.URL_ENCODE,
            TextTransform.URL_DECODE,
            TextTransform.HEX_ENCODE,
            TextTransform.HEX_DECODE,
            TextTransform.SHA256,
        ).map { t -> PanelChip(t.label, CYAN) { runTransform(t) } })

        addSectionLabel("PRIVACY & IOC", EMERALD)
        addChipRow(listOf(
            TextTransform.STRIP_TRACKERS,
            TextTransform.DEFANG,
            TextTransform.REFANG,
        ).map { t -> PanelChip(t.label, EMERALD) { runTransform(t) } } + listOf(
            PanelChip("Clean Paste", EMERALD) {
                haptic()
                val (_, raw) = resolveToolsInput()
                if (raw.isNullOrEmpty()) {
                    toolsResult = TransformResult.Err("No selection or clipboard text available")
                } else {
                    val res = OpSecPasteHygiene.inspectAndSanitize(raw)
                    if (toolsAutoInsert) {
                        listener?.onCommitText(res.sanitized)
                        listener?.onClosePanel()
                    } else {
                        toolsResult = TransformResult.Ok(res.sanitized)
                    }
                }
                renderToolsRefresh()
            },
            PanelChip("Check Hidden", AMBER) {
                haptic()
                val (_, raw) = resolveToolsInput()
                if (raw.isNullOrEmpty()) {
                    toolsResult = TransformResult.Err("No selection or clipboard text available")
                } else {
                    val rep = OpSecPasteHygiene.detectHiddenChars(raw)
                    toolsResult = TransformResult.Ok(rep.summary())
                }
                renderToolsRefresh()
            },
            PanelChip("Diceware", CYAN) {
                haptic()
                val gen = OpSecPasteHygiene.generateDiceware(words = 6, separator = "-")
                // Ephemeral: shown in-panel only, never copied to clipboard or history.
                toolsResult = TransformResult.Ok(gen.value)
                renderToolsRefresh()
            },
        ))

        addSectionLabel("FORMAT & CASE", VIOLET)
        addChipRow(listOf(
            TextTransform.JSON_PRETTY,
            TextTransform.JSON_MINIFY,
            TextTransform.UPPER,
            TextTransform.LOWER,
            TextTransform.TRIM_LINES,
        ).map { t -> PanelChip(t.label, VIOLET) { runTransform(t) } })
    }

    private fun renderToolsRefresh() {
        body.removeAllViews()
        if (LockGate.isLocked(context)) {
            listener?.onClosePanel()
            return
        }
        renderTools()
    }

    private fun renderEdit() {
        headerTitle.text = if (selectMode) "EDIT PAD · SELECT ON" else "EDIT PAD · CURSOR"

        addChipRow(listOf(
            PanelChip("Select All", CYAN) { haptic(); listener?.onEditAction(EditAction.SELECT_ALL) },
            PanelChip("Cut", AMBER) { haptic(); listener?.onEditAction(EditAction.CUT) },
            PanelChip("Copy", EMERALD) { haptic(); listener?.onEditAction(EditAction.COPY) },
            PanelChip("Paste", EMERALD) { haptic(); listener?.onEditAction(EditAction.PASTE) },
            PanelChip("Paste Clean", CYAN) {
                haptic()
                val latest = listener?.onRequestClips()?.firstOrNull()
                if (latest.isNullOrEmpty()) {
                    listener?.onEditAction(EditAction.PASTE)
                } else {
                    val clean = OpSecPasteHygiene.inspectAndSanitize(latest).sanitized
                    listener?.onCommitText(clean)
                }
            },
            PanelChip("Paste 1-Line", VIOLET) { haptic(); listener?.onEditAction(EditAction.PASTE_SINGLE_LINE) },
            PanelChip("Undo", STEEL) { haptic(); listener?.onEditAction(EditAction.UNDO) },
            PanelChip("Redo", STEEL) { haptic(); listener?.onEditAction(EditAction.REDO) },
        ))

        val shiftMeta = if (selectMode) KeyEvent.META_SHIFT_ON else 0
        val wordMeta = KeyEvent.META_CTRL_ON or shiftMeta

        addPadRow(
            PadCell("Word ←", TEXT_PRIMARY, SURFACE_CARD) {
                haptic(); listener?.onSendKey(KeyEncoder.KEYCODE_DPAD_LEFT, wordMeta)
            },
            PadCell("↑", EMERALD, SURFACE_ALT) {
                haptic(); listener?.onSendKey(KeyEncoder.KEYCODE_DPAD_UP, shiftMeta)
            },
            PadCell("Word →", TEXT_PRIMARY, SURFACE_CARD) {
                haptic(); listener?.onSendKey(KeyEncoder.KEYCODE_DPAD_RIGHT, wordMeta)
            },
        )
        addPadRow(
            PadCell("←", EMERALD, SURFACE_ALT) {
                haptic(); listener?.onSendKey(KeyEncoder.KEYCODE_DPAD_LEFT, shiftMeta)
            },
            PadCell("↓", EMERALD, SURFACE_ALT) {
                haptic(); listener?.onSendKey(KeyEncoder.KEYCODE_DPAD_DOWN, shiftMeta)
            },
            PadCell("→", EMERALD, SURFACE_ALT) {
                haptic(); listener?.onSendKey(KeyEncoder.KEYCODE_DPAD_RIGHT, shiftMeta)
            },
        )
        addPadRow(
            PadCell("Line Start", CYAN, SURFACE_CARD) {
                haptic(); listener?.onSendKey(KeyEncoder.KEYCODE_MOVE_HOME, shiftMeta)
            },
            PadCell(
                if (selectMode) "SELECT: ON" else "SELECT: OFF",
                if (selectMode) AMBER else TEXT_MUTED,
                if (selectMode) AMBER_DIM else SURFACE_LOW,
            ) {
                haptic()
                selectMode = !selectMode
                body.removeAllViews()
                renderEdit()
            },
            PadCell("Line End", CYAN, SURFACE_CARD) {
                haptic(); listener?.onSendKey(KeyEncoder.KEYCODE_MOVE_END, shiftMeta)
            },
        )
    }

    private fun addPadRow(left: PadCell, center: PadCell, right: PadCell) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        val specs = listOf(left, center, right)
        for ((idx, cell) in specs.withIndex()) {
            val stroke = if (cell.bgColor == AMBER_DIM) AMBER else if (cell.textColor == EMERALD) BORDER_SPECULAR else BORDER
            val topColor = when (cell.bgColor) {
                AMBER_DIM -> "#36270D"
                SURFACE_ALT -> "#23232D"
                SURFACE_LOW -> "#13131A"
                else -> SURFACE_SHEEN_TOP
            }
            val botColor = when (cell.bgColor) {
                AMBER_DIM -> "#241907"
                SURFACE_ALT -> "#181820"
                SURFACE_LOW -> "#0B0B0F"
                else -> SURFACE_SHEEN_BOT
            }
            val btn = TextView(context).apply {
                text = cell.label
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(cell.textColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = resources.getFont(R.font.barlow_bold)
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor(topColor), Color.parseColor(botColor)),
                ).apply {
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.parseColor(stroke))
                }
                setOnClickListener { cell.onClick() }
            }
            val lp = LayoutParams(0, dp(46), 1f).apply {
                if (idx < 2) rightMargin = dp(6)
            }
            row.addView(btn, lp)
        }
        body.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })
    }

    private fun addSnippetCard(title: String, bodyText: String, accentHex: String, onClick: () -> Unit) {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = cardBg(BORDER)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setOnClickListener { onClick() }
        }
        val titleTv = TextView(context).apply {
            text = title
            setTextColor(Color.parseColor(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = resources.getFont(R.font.barlow_bold)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val cmdTv = TextView(context).apply {
            text = bodyText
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

    private fun addSectionLabel(label: String, accentHex: String) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(3))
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
            typeface = resources.getFont(R.font.barlow_bold)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(4), dp(4), dp(4), dp(6))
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = resources.getFont(R.font.barlow_bold)
                background = pillBg(item.accent, item.fill)
                setPadding(dp(10), dp(6), dp(10), dp(6))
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

    private fun makeActionChip(label: String, accentHex: String, fillHex: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = resources.getFont(R.font.barlow_bold)
            background = pillBg(accentHex, fillHex)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener { onClick() }
        }

    private fun makeCompactAction(label: String, accentHex: String, fillHex: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            minimumWidth = dp(32)
            minimumHeight = dp(34)
            setTextColor(Color.parseColor(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = resources.getFont(R.font.barlow_bold)
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(Color.parseColor(fillHex))
                setStroke(dp(1), Color.parseColor(BORDER))
            }
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setOnClickListener { onClick() }
        }

    private fun compactActionLp(): LayoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
        rightMargin = dp(4)
    }

    private fun makeTabPill(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        typeface = resources.getFont(R.font.barlow_bold)
        setPadding(dp(4), dp(3), dp(4), dp(3))
        setOnClickListener { onClick() }
    }

    private fun styleTab(tv: TextView, active: Boolean) {
        tv.isSelected = active
        tv.minimumHeight = dp(32)
        tv.background = if (active) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#164731"), Color.parseColor(EMERALD_DIM)),
            ).apply {
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.parseColor(EMERALD_GLOW))
            }
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#13131A"), Color.parseColor(SURFACE_LOW)),
            ).apply {
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.parseColor(BORDER))
            }
        }
        tv.setTextColor(Color.parseColor(if (active) EMERALD_GLOW else TEXT_MUTED))
    }

    private fun tabLp(): LayoutParams = LayoutParams(0, dp(32), 1f).apply {
        rightMargin = dp(4)
    }

    private fun pillBg(strokeHex: String, fillHex: String = SURFACE_CARD): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                if (fillHex == SURFACE_CARD) Color.parseColor(SURFACE_SHEEN_TOP) else Color.parseColor(fillHex),
                if (fillHex == SURFACE_CARD) Color.parseColor(SURFACE_SHEEN_BOT) else Color.parseColor(fillHex),
            ),
        ).apply {
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.parseColor(strokeHex))
        }

    private fun cardBg(strokeHex: String): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor(SURFACE_SHEEN_TOP), Color.parseColor(SURFACE_SHEEN_BOT)),
        ).apply {
            cornerRadius = dp(11).toFloat()
            setStroke(dp(1), Color.parseColor(if (strokeHex == BORDER) BORDER_SPECULAR else strokeHex))
        }

    private fun haptic() {
        if (TerminalPrefs.isTerminalHapticsEnabled(context)) {
            AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(0, this)
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
