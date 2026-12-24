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
package com.android.launcher3.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.allapps.KaeruDrawerPrefs;

import org.froggerpro.launcher.settings.PendingImport;
import org.froggerpro.launcher.settings.Prefs;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Nova-style JSON export & import for Ryū KaeruOS Launcher settings,
 * custom drawer category assignments, and homescreen layout snapshots.
 */
public final class KaeruLauncherBackup {
    private static final String TAG = "KaeruLauncherBackup";

    private static final String[] BOOLEAN_PREF_KEYS = new String[] {
            KaeruDrawerPrefs.PREF_CATEGORIZED_DRAWER,
            "pref_workspace_lock",
            "pref_sleep_gesture",
            "pref_add_icon_to_home",
            "pref_drawer_open_keyboard",
            "pref_allapps_themed_icons",
            "pref_desktop_show_labels",
            "pref_drawer_show_labels",
    };

    private KaeruLauncherBackup() {}

    @NonNull
    public static String exportToUri(@NonNull Context context, @NonNull Uri uri) throws Exception {
        SharedPreferences prefs = KaeruDrawerPrefs.getPrefs(context);
        JSONObject root = new JSONObject();
        root.put("version", 1);
        root.put("rom", "Ryū KaeruOS");
        root.put("timestamp", System.currentTimeMillis());

        JSONObject prefsJson = new JSONObject();
        int prefCount = 0;
        for (String key : BOOLEAN_PREF_KEYS) {
            if (prefs.contains(key)) {
                prefsJson.put(key, prefs.getBoolean(key, false));
                prefCount++;
            }
        }
        prefsJson.put(KaeruDrawerPrefs.PREF_ACTIVE_TAB, KaeruDrawerPrefs.getActiveTab(context));
        prefCount++;

        JSONArray collapsedArr = new JSONArray();
        for (String c : KaeruDrawerPrefs.getCollapsedCategories(context)) {
            collapsedArr.put(c);
        }
        prefsJson.put(KaeruDrawerPrefs.PREF_COLLAPSED_CATEGORIES, collapsedArr);
        root.put("preferences", prefsJson);

        Map<String, String> overrides = KaeruDrawerPrefs.getCustomCategoryOverrides(context);
        JSONObject customCatJson = new JSONObject();
        for (Map.Entry<String, String> e : overrides.entrySet()) {
            customCatJson.put(e.getKey(), e.getValue());
        }
        root.put("custom_categories", customCatJson);

        JSONArray workspaceArr = readWorkspaceSnapshot(context);
        root.put("workspace_snapshot", workspaceArr);
        JSONObject kaeruSettings = Prefs.exportKaeruSettingsJson(context);
        root.put("kaeru_settings", kaeruSettings);

        try (OutputStream os = context.getContentResolver().openOutputStream(uri)) {
            if (os == null) {
                throw new IllegalStateException("Could not open output stream");
            }
            os.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
            os.flush();
        }
        return "Exported " + (prefCount + kaeruSettings.length()) + " settings, " + overrides.size()
                + " custom categories, " + workspaceArr.length() + " workspace items";
    }

    /**
     * Reads and checks a backup without changing anything. Throws when the file is not a launcher
     * backup, when a value has the wrong type, or when there is nothing in it to restore.
     */
    @NonNull
    public static PendingImport prepareImport(@NonNull Context context, @NonNull Uri uri) {
        JSONObject root = Prefs.readBackup(context, uri);
        List<String> replaces = new ArrayList<>();

        Map<String, Boolean> switches = new HashMap<>();
        String activeTab = null;
        Set<String> collapsed = null;
        JSONObject prefsJson = Prefs.section(root, "preferences");
        if (prefsJson != null) {
            for (String key : BOOLEAN_PREF_KEYS) {
                if (prefsJson.has(key)) {
                    switches.put(key, typed(prefsJson, key, Boolean.class));
                }
            }
            if (prefsJson.has(KaeruDrawerPrefs.PREF_ACTIVE_TAB)) {
                String tab = typed(prefsJson, KaeruDrawerPrefs.PREF_ACTIVE_TAB, String.class);
                if (KaeruDrawerPrefs.TAB_ALL.equals(tab) || KaeruDrawerPrefs.isValidCategory(tab)) {
                    activeTab = tab;
                }
            }
            if (prefsJson.has(KaeruDrawerPrefs.PREF_COLLAPSED_CATEGORIES)) {
                JSONArray names = typed(prefsJson, KaeruDrawerPrefs.PREF_COLLAPSED_CATEGORIES,
                        JSONArray.class);
                collapsed = new HashSet<>();
                for (int i = 0; i < names.length(); i++) {
                    String cat = names.optString(i, null);
                    if (KaeruDrawerPrefs.isValidCategory(cat)) {
                        collapsed.add(cat);
                    }
                }
            }
            if (!switches.isEmpty()) {
                replaces.add(switches.size() + " home screen and drawer switches");
            }
            if (activeTab != null || collapsed != null) {
                replaces.add("The open drawer tab and collapsed categories");
            }
        }

        Map<String, String> categories = null;
        JSONObject categoriesJson = Prefs.section(root, "custom_categories");
        if (categoriesJson != null) {
            categories = new HashMap<>();
            Iterator<String> keys = categoriesJson.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                String cat = typed(categoriesJson, pkg, String.class);
                if (KaeruDrawerPrefs.isValidCategory(cat)) {
                    categories.put(pkg, cat);
                }
            }
            replaces.add("Every app category you chose, with " + categories.size()
                    + " from the file");
        }

        JSONObject kaeruJson = Prefs.section(root, "kaeru_settings");
        int kaeruCount = kaeruJson == null ? 0 : Prefs.checkKaeruSettings(kaeruJson);
        if (kaeruCount > 0) {
            replaces.add(Prefs.kaeruSettingsLine(kaeruCount));
        }
        if (replaces.isEmpty()) {
            throw new IllegalArgumentException("the backup has no settings to restore");
        }

        final String tab = activeTab;
        final Set<String> closed = collapsed;
        final Map<String, String> overrides = categories;
        final JSONObject kaeru = kaeruCount > 0 ? kaeruJson : null;
        return new PendingImport(replaces,
                () -> apply(context, switches, tab, closed, overrides, kaeru));
    }

    @NonNull
    private static <T> T typed(JSONObject obj, String key, Class<T> type) {
        Object value = obj.opt(key);
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException("the setting \"" + key + "\" is damaged");
        }
        return type.cast(value);
    }

    @NonNull
    private static String apply(Context context, Map<String, Boolean> switches,
            @Nullable String activeTab, @Nullable Set<String> collapsed,
            @Nullable Map<String, String> categories, @Nullable JSONObject kaeru) {
        SharedPreferences.Editor editor = KaeruDrawerPrefs.getPrefs(context).edit();
        for (Map.Entry<String, Boolean> e : switches.entrySet()) {
            editor.putBoolean(e.getKey(), e.getValue());
        }
        if (activeTab != null) {
            editor.putString(KaeruDrawerPrefs.PREF_ACTIVE_TAB, activeTab);
        }
        if (collapsed != null) {
            editor.putStringSet(KaeruDrawerPrefs.PREF_COLLAPSED_CATEGORIES, collapsed);
        }
        editor.apply();
        if (categories != null) {
            KaeruDrawerPrefs.setCustomCategoryOverrides(context, categories);
        } else {
            KaeruDrawerPrefs.notifyListeners();
        }
        int kaeruCount = kaeru == null ? 0 : Prefs.importKaeruSettingsJson(context, kaeru);
        return "Restored " + (switches.size() + kaeruCount) + " settings and "
                + (categories == null ? 0 : categories.size()) + " custom categories";
    }

    @NonNull
    private static JSONArray readWorkspaceSnapshot(@NonNull Context context) {
        JSONArray arr = new JSONArray();
        try {
            String dbName = LauncherPrefs.get(context).get(LauncherPrefs.DB_FILE);
            if (TextUtils.isEmpty(dbName)) {
                dbName = "launcher.db";
            }
            File dbFile = context.getDatabasePath(dbName);
            if (dbFile == null || !dbFile.exists()) {
                return arr;
            }
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(
                    dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
                 Cursor c = db.rawQuery(
                         "SELECT _id, title, intent, container, screen, cellX, cellY, "
                                 + "spanX, spanY, itemType FROM favorites ORDER BY container, screen, cellY, cellX",
                         null)) {
                while (c.moveToNext()) {
                    JSONObject item = new JSONObject();
                    item.put("id", c.getLong(0));
                    if (!c.isNull(1)) item.put("title", c.getString(1));
                    if (!c.isNull(2)) item.put("intent", c.getString(2));
                    item.put("container", c.getInt(3));
                    item.put("screen", c.getInt(4));
                    item.put("cellX", c.getInt(5));
                    item.put("cellY", c.getInt(6));
                    item.put("spanX", c.getInt(7));
                    item.put("spanY", c.getInt(8));
                    item.put("itemType", c.getInt(9));
                    arr.put(item);
                }
            }
        } catch (SQLiteException | IllegalStateException | JSONException e) {
            // Only the type is logged: the message can contain shortcut titles or paths.
            Log.w(TAG, "Home screen snapshot incomplete after " + arr.length() + " items: "
                    + e.getClass().getSimpleName());
        }
        return arr;
    }
}
