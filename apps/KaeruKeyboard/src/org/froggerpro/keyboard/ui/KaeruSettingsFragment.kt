// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.android.inputmethod.latin.R
import com.android.inputmethod.latin.settings.SubScreenFragment
import org.froggerpro.keyboard.core.TerminalOverride

class KaeruSettingsFragment : SubScreenFragment() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.prefs_screen_kaeru)
        refreshOverrideList()
    }

    override fun onResume() {
        super.onResume()
        refreshOverrideList()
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
