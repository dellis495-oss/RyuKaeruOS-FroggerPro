// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.android.inputmethod.latin.R
import com.android.inputmethod.latin.settings.SubScreenFragment
import org.froggerpro.keyboard.core.ClipTtl
import org.froggerpro.keyboard.core.TermProfile
import org.froggerpro.keyboard.core.TerminalOverride

class KaeruSettingsFragment : SubScreenFragment() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.prefs_screen_kaeru)
        bindListPreferences()
        refreshSnippetList()
        refreshOverrideList()
    }

    override fun onResume() {
        super.onResume()
        syncListPreferences()
        refreshSnippetList()
        refreshOverrideList()
    }

    private fun bindListPreferences() {
        findPreference<ListPreference>(TerminalPrefs.PREF_TERMINAL_PROFILE)?.let { pref ->
            pref.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
            pref.setOnPreferenceChangeListener { _, newValue ->
                val ctx = context ?: return@setOnPreferenceChangeListener false
                val profile = runCatching { TermProfile.valueOf(newValue.toString()) }
                    .getOrDefault(TermProfile.SHELL)
                TerminalPrefs.setTerminalProfile(ctx, profile)
                true
            }
        }
        findPreference<ListPreference>(TerminalPrefs.PREF_CLIP_TTL)?.let { pref ->
            pref.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
            pref.setOnPreferenceChangeListener { _, newValue ->
                val ctx = context ?: return@setOnPreferenceChangeListener false
                val ttl = runCatching { ClipTtl.valueOf(newValue.toString()) }
                    .getOrDefault(ClipTtl.FIVE_MIN)
                TerminalPrefs.setClipTtl(ctx, ttl)
                true
            }
        }
        syncListPreferences()
    }

    private fun syncListPreferences() {
        val ctx = context ?: return
        findPreference<ListPreference>(TerminalPrefs.PREF_TERMINAL_PROFILE)?.value =
            TerminalPrefs.terminalProfile(ctx).name
        findPreference<ListPreference>(TerminalPrefs.PREF_CLIP_TTL)?.value =
            TerminalPrefs.clipTtl(ctx).name
    }

    private fun refreshSnippetList() {
        val cat = findPreference<PreferenceCategory>("kaeru_my_snippets") ?: return
        cat.removeAll()
        val ctx = context ?: return
        cat.addPreference(Preference(ctx).apply {
            title = "+ Add custom snippet"
            summary = "Create an offline snippet available in the keyboard CMD → My Snippets tab."
            setOnPreferenceClickListener {
                showAddSnippetDialog()
                true
            }
        })
        val snippets = TerminalPrefs.userSnippets(ctx)
        if (snippets.isEmpty()) {
            cat.addPreference(Preference(ctx).apply {
                title = "No custom snippets saved"
                summary = "Add one here or tap + From Selection / + From Clip in the keyboard CMD tab."
                isEnabled = false
            })
            return
        }
        for (snip in snippets) {
            cat.addPreference(Preference(ctx).apply {
                title = snip.title
                summary = "${snip.body.take(80).replace('\n', ' ')} — tap to delete"
                setOnPreferenceClickListener {
                    AlertDialog.Builder(ctx)
                        .setTitle("Delete snippet?")
                        .setMessage(snip.title)
                        .setPositiveButton("Delete") { _, _ ->
                            TerminalPrefs.deleteUserSnippet(ctx, snip.id)
                            refreshSnippetList()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                    true
                }
            })
        }
    }

    private fun showAddSnippetDialog() {
        val ctx = context ?: return
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val titleInput = EditText(ctx).apply {
            hint = "Title (optional)"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val bodyInput = EditText(ctx).apply {
            hint = "Command or text snippet"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        container.addView(titleInput)
        container.addView(bodyInput)

        AlertDialog.Builder(ctx)
            .setTitle("New offline snippet")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val body = bodyInput.text?.toString() ?: ""
                if (body.isNotBlank()) {
                    TerminalPrefs.addUserSnippet(ctx, titleInput.text?.toString() ?: "", body)
                    refreshSnippetList()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refreshOverrideList() {
        val cat = findPreference<PreferenceCategory>("kaeru_per_app_overrides") ?: return
        cat.removeAll()
        val ctx = context ?: return
        val overrides = TerminalPrefs.allOverrides(ctx)
        if (overrides.isEmpty()) {
            cat.addPreference(Preference(ctx).apply {
                title = "No per-app overrides"
                summary = "Tap the Term button on the keyboard toolbar to force terminal mode on or off for any app."
                isEnabled = false
            })
            return
        }
        for ((pkg, ov) in overrides) {
            cat.addPreference(Preference(ctx).apply {
                title = pkg
                summary = "${ov.name} — tap to reset to AUTO"
                setOnPreferenceClickListener {
                    TerminalPrefs.setOverride(ctx, pkg, TerminalOverride.AUTO)
                    refreshOverrideList()
                    true
                }
            })
        }
    }
}
