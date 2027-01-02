/*
 * Copyright (C) 2026 Ryū KaeruOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.allapps;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.LauncherFiles;
import com.android.launcher3.R;

import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Ryū KaeruOS Nova-inspired App Drawer category definitions, custom overrides,
 * horizontal tab state, and change listener registry.
 */
public final class KaeruDrawerPrefs {
    private static final String TAG = "KaeruDrawerPrefs";

    public static final String PREF_CATEGORIZED_DRAWER = "pref_kaeru_drawer_categories";
    public static final String PREF_ACTIVE_TAB = "kaeru_active_tab";
    public static final String PREF_COLLAPSED_CATEGORIES = "kaeru_collapsed_categories";
    public static final String PREF_CUSTOM_CATEGORIES_JSON = "kaeru_custom_categories_json";

    public static final String TAB_ALL = "ALL";
    public static final String CAT_KAERU = "KAERU SUITE";
    public static final String CAT_DARK = "DARK & NETWORK";
    public static final String CAT_RECON = "RF & RECON";
    public static final String CAT_VAULT = "VAULT & AUDIT";
    public static final String CAT_COMMS = "COMMS & MEDIA";
    public static final String CAT_SYSTEM = "STORES & SYSTEM";
    public static final String CAT_INSTALLED = "INSTALLED APPS";

    /**
     * Ordered drawer categories: { fullSectionTitle, shortTabLabel, fastScrollBadge }.
     */
    public static final String[][] CATEGORIES = new String[][] {
            {CAT_KAERU, "KAERU", "K"},
            {CAT_DARK, "DARK", "D"},
            {CAT_RECON, "RECON", "R"},
            {CAT_VAULT, "VAULT", "V"},
            {CAT_COMMS, "COMMS", "C"},
            {CAT_SYSTEM, "SYS", "S"},
            {CAT_INSTALLED, "APPS", "A"},
    };

    /** Standalone suite builds use the ROM package ID plus this suffix. */
    private static final String SUITE_PREFIX = "org.froggerpro.";
    private static final String STANDALONE_SUFFIX = ".standalone";

    private static final Map<String, String> DEFAULT_PKG_CATEGORY = new HashMap<>();
    static {
        // Kaeru Suite
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.ryuheart", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.assistant", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.camera", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.dolphy", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.files", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.glyph", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.keyboard", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.launcher", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.osint", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.privacyaudit", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.qr", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.recon", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.browser", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.calculator", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.drop", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.gallery", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.net", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.notes", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.pass", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.sdr", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.veil", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.voice", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("com.rifsxd.ksunext", CAT_KAERU);
        DEFAULT_PKG_CATEGORY.put("com.termux.x11", CAT_KAERU);
        // Dark & Network
        DEFAULT_PKG_CATEGORY.put("org.torproject.android", CAT_DARK);
        DEFAULT_PKG_CATEGORY.put("org.torproject.torbrowser", CAT_DARK);
        DEFAULT_PKG_CATEGORY.put("ch.protonvpn.android", CAT_DARK);
        DEFAULT_PKG_CATEGORY.put("org.mozilla.focus", CAT_DARK);
        DEFAULT_PKG_CATEGORY.put("com.emanuelef.remote_capture", CAT_DARK);
        DEFAULT_PKG_CATEGORY.put("com.trianguloy.urlchecker", CAT_DARK);
        // RF & Recon
        DEFAULT_PKG_CATEGORY.put("com.droid.dolphy", CAT_RECON);
        DEFAULT_PKG_CATEGORY.put("com.vrem.wifianalyzer", CAT_RECON);
        DEFAULT_PKG_CATEGORY.put("de.seemoo.at_tracking_detection.release", CAT_RECON);
        DEFAULT_PKG_CATEGORY.put("com.android.gpstest.osmdroid", CAT_RECON);
        DEFAULT_PKG_CATEGORY.put("com.offsec.nethunter", CAT_RECON);
        DEFAULT_PKG_CATEGORY.put("com.offsec.nhterm", CAT_RECON);
        DEFAULT_PKG_CATEGORY.put("com.offsec.nethunter.kex", CAT_RECON);
        // Vault & Audit
        DEFAULT_PKG_CATEGORY.put("com.kunzisoft.keepass.libre", CAT_VAULT);
        DEFAULT_PKG_CATEGORY.put("com.beemdevelopment.aegis", CAT_VAULT);
        DEFAULT_PKG_CATEGORY.put("io.github.muntashirakon.AppManager", CAT_VAULT);
        DEFAULT_PKG_CATEGORY.put("com.froggerpro.privacy", CAT_VAULT);
        // Comms & Media
        DEFAULT_PKG_CATEGORY.put("im.molly.app", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("chat.simplex.app", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.messages", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("org.fossify.messages", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.phone", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.contacts", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("com.android.dialer", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("com.android.contacts", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("app.grapheneos.camera", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("org.lineageos.aperture", CAT_COMMS);
        DEFAULT_PKG_CATEGORY.put("org.fossify.gallery", CAT_COMMS);
        // Stores & System
        DEFAULT_PKG_CATEGORY.put("org.fdroid.fdroid", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("dev.imranr.obtainium", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("com.offsec.nethunter.store", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("com.android.settings", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("org.froggerpro.clock", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("com.android.deskclock", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("com.android.calculator2", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("org.lineageos.etar", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("com.android.documentsui", CAT_SYSTEM);
        DEFAULT_PKG_CATEGORY.put("org.lineageos.audiofx", CAT_SYSTEM);
    }

    private static final CopyOnWriteArrayList<WeakReference<Runnable>> sListeners =
            new CopyOnWriteArrayList<>();
    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());

    private KaeruDrawerPrefs() {}

    public static SharedPreferences getPrefs(@NonNull Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(LauncherFiles.SHARED_PREFERENCES_KEY, Context.MODE_PRIVATE);
    }

    public static void addChangeListener(@NonNull Runnable listener) {
        for (WeakReference<Runnable> ref : sListeners) {
            if (ref.get() == listener) return;
        }
        sListeners.add(new WeakReference<>(listener));
    }

    public static void notifyListeners() {
        Runnable dispatch = () -> {
            for (WeakReference<Runnable> ref : sListeners) {
                Runnable r = ref.get();
                if (r == null) {
                    sListeners.remove(ref);
                } else {
                    r.run();
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatch.run();
        } else {
            sMainHandler.post(dispatch);
        }
    }

    public static boolean isCategorizedDrawerEnabled(@NonNull Context context) {
        return getPrefs(context).getBoolean(PREF_CATEGORIZED_DRAWER, true);
    }

    public static void setCategorizedDrawerEnabled(@NonNull Context context, boolean enabled) {
        getPrefs(context).edit().putBoolean(PREF_CATEGORIZED_DRAWER, enabled).apply();
        notifyListeners();
    }

    @NonNull
    public static String getActiveTab(@NonNull Context context) {
        String tab = getPrefs(context).getString(PREF_ACTIVE_TAB, TAB_ALL);
        if (TAB_ALL.equals(tab) || isValidCategory(tab)) {
            return tab;
        }
        return TAB_ALL;
    }

    public static void setActiveTab(@NonNull Context context, @NonNull String tab) {
        String sanitized = (TAB_ALL.equals(tab) || isValidCategory(tab)) ? tab : TAB_ALL;
        SharedPreferences.Editor editor = getPrefs(context).edit()
                .putString(PREF_ACTIVE_TAB, sanitized);
        if (!TAB_ALL.equals(sanitized)) {
            editor.putBoolean(PREF_CATEGORIZED_DRAWER, true);
        }
        editor.apply();
        notifyListeners();
    }

    public static boolean isValidCategory(@Nullable String title) {
        if (title == null) return false;
        for (String[] def : CATEGORIES) {
            if (def[0].equals(title)) return true;
        }
        return false;
    }

    @NonNull
    public static Set<String> getCollapsedCategories(@NonNull Context context) {
        Set<String> stored = getPrefs(context)
                .getStringSet(PREF_COLLAPSED_CATEGORIES, Collections.emptySet());
        return stored == null ? new HashSet<>() : new HashSet<>(stored);
    }

    public static void toggleCategoryCollapsed(@NonNull Context context, @Nullable String title) {
        if (title == null) return;
        Set<String> set = getCollapsedCategories(context);
        if (!set.remove(title)) {
            set.add(title);
        }
        getPrefs(context).edit().putStringSet(PREF_COLLAPSED_CATEGORIES, set).apply();
        notifyListeners();
    }

    @NonNull
    public static Map<String, String> getCustomCategoryOverrides(@NonNull Context context) {
        Map<String, String> result = new HashMap<>();
        String raw = getPrefs(context).getString(PREF_CUSTOM_CATEGORIES_JSON, "");
        if (raw == null || raw.isEmpty()) return result;
        try {
            JSONObject obj = new JSONObject(raw);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                String cat = obj.optString(pkg, null);
                if (isValidCategory(cat)) {
                    result.put(pkg, cat);
                }
            }
        } catch (JSONException e) {
            // The exception quotes the stored JSON, which lists installed apps, so it is not logged.
            Log.w(TAG, "Saved drawer categories are not valid JSON; using the defaults");
        }
        return result;
    }

    public static void setCustomCategoryOverrides(
            @NonNull Context context, @NonNull Map<String, String> overrides) {
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, String> entry : overrides.entrySet()) {
            if (entry.getKey() != null && isValidCategory(entry.getValue())) {
                try {
                    obj.put(entry.getKey(), entry.getValue());
                } catch (JSONException e) {
                    Log.w(TAG, "Could not save one drawer category");
                }
            }
        }
        getPrefs(context).edit()
                .putString(PREF_CUSTOM_CATEGORIES_JSON, obj.toString())
                .apply();
        notifyListeners();
    }

    @NonNull
    public static String getDefaultCategoryForPackage(@Nullable String pkg) {
        if (pkg == null) return CAT_INSTALLED;
        String key = pkg.startsWith(SUITE_PREFIX) && pkg.endsWith(STANDALONE_SUFFIX)
                ? pkg.substring(0, pkg.length() - STANDALONE_SUFFIX.length()) : pkg;
        String cat = DEFAULT_PKG_CATEGORY.get(key);
        return cat != null ? cat : CAT_INSTALLED;
    }

    @NonNull
    public static String getCategoryForPackage(
            @NonNull Context context, @Nullable String pkg,
            @Nullable Map<String, String> cachedOverrides) {
        if (pkg == null) return CAT_INSTALLED;
        if (cachedOverrides != null) {
            String custom = cachedOverrides.get(pkg);
            if (isValidCategory(custom)) return custom;
        } else {
            String custom = getCustomCategoryOverrides(context).get(pkg);
            if (isValidCategory(custom)) return custom;
        }
        return getDefaultCategoryForPackage(pkg);
    }

    public static void setCustomCategory(
            @NonNull Context context, @NonNull String pkg, @Nullable String category) {
        Map<String, String> overrides = getCustomCategoryOverrides(context);
        if (category == null || category.equals(getDefaultCategoryForPackage(pkg))) {
            overrides.remove(pkg);
        } else if (isValidCategory(category)) {
            overrides.put(pkg, category);
        }
        setCustomCategoryOverrides(context, overrides);
    }

    public static void resetAllCustomCategories(@NonNull Context context) {
        getPrefs(context).edit()
                .remove(PREF_CUSTOM_CATEGORIES_JSON)
                .remove(PREF_COLLAPSED_CATEGORIES)
                .putString(PREF_ACTIVE_TAB, TAB_ALL)
                .apply();
        notifyListeners();
    }

    /**
     * Shows a Nova-style dialog allowing the user to assign an app to any drawer category tab.
     */
    public static void showCategoryPickerDialog(
            @NonNull Context context, @NonNull String pkg, @Nullable CharSequence appLabel) {
        String current = getCategoryForPackage(context, pkg, null);
        String[] labels = new String[CATEGORIES.length];
        int checkedIndex = CATEGORIES.length - 1;
        for (int i = 0; i < CATEGORIES.length; i++) {
            labels[i] = CATEGORIES[i][0];
            if (CATEGORIES[i][0].equals(current)) {
                checkedIndex = i;
            }
        }
        String title = (appLabel != null && appLabel.length() > 0)
                ? context.getString(R.string.kaeru_category_dialog_title, appLabel)
                : context.getString(R.string.kaeru_category_shortcut_label);

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setSingleChoiceItems(labels, checkedIndex, (dialog, which) -> {
                    String chosen = CATEGORIES[which][0];
                    setCustomCategory(context, pkg, chosen);
                    Toast.makeText(context,
                            context.getString(R.string.kaeru_category_moved_toast, chosen),
                            Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                })
                .setNeutralButton(R.string.kaeru_category_reset_default, (dialog, which) -> {
                    setCustomCategory(context, pkg, null);
                    String def = getDefaultCategoryForPackage(pkg);
                    Toast.makeText(context,
                            context.getString(R.string.kaeru_category_moved_toast, def),
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
