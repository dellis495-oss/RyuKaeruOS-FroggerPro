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

import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.allapps.KaeruDrawerPrefs;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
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
        JSONObject kaeruSettings = org.froggerpro.launcher.settings.Prefs.exportKaeruSettingsJson(context);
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

    private static final int MAX_IMPORT_CHARS = 2 * 1024 * 1024;

    @NonNull
    public static String importFromUri(@NonNull Context context, @NonNull Uri uri)
            throws Exception {
        StringBuilder sb = new StringBuilder();
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                throw new IllegalStateException("Could not open input stream");
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(is, StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                while ((n = reader.read(buf)) != -1) {
                    if (sb.length() + n > MAX_IMPORT_CHARS) {
                        throw new IllegalArgumentException("Backup file exceeds 2 MiB limit");
                    }
                    sb.append(buf, 0, n);
                }
            }
        }

        JSONObject root = new JSONObject(sb.toString());
        SharedPreferences prefs = KaeruDrawerPrefs.getPrefs(context);
        SharedPreferences.Editor editor = prefs.edit();

        int restoredPrefs = 0;
        JSONObject prefsJson = root.optJSONObject("preferences");
        if (prefsJson != null) {
            for (String key : BOOLEAN_PREF_KEYS) {
                if (prefsJson.has(key)) {
                    editor.putBoolean(key, prefsJson.optBoolean(key, false));
                    restoredPrefs++;
                }
            }
            String activeTab = prefsJson.optString(
                    KaeruDrawerPrefs.PREF_ACTIVE_TAB, KaeruDrawerPrefs.TAB_ALL);
            if (KaeruDrawerPrefs.TAB_ALL.equals(activeTab)
                    || KaeruDrawerPrefs.isValidCategory(activeTab)) {
                editor.putString(KaeruDrawerPrefs.PREF_ACTIVE_TAB, activeTab);
            }
            JSONArray collapsedArr = prefsJson.optJSONArray(
                    KaeruDrawerPrefs.PREF_COLLAPSED_CATEGORIES);
            if (collapsedArr != null) {
                Set<String> collapsed = new HashSet<>();
                for (int i = 0; i < collapsedArr.length(); i++) {
                    String cat = collapsedArr.optString(i, null);
                    if (KaeruDrawerPrefs.isValidCategory(cat)) {
                        collapsed.add(cat);
                    }
                }
                editor.putStringSet(KaeruDrawerPrefs.PREF_COLLAPSED_CATEGORIES, collapsed);
            }
        }
        editor.apply();

        int restoredCats = 0;
        JSONObject customCatJson = root.optJSONObject("custom_categories");
        if (customCatJson != null) {
            Map<String, String> overrides = new HashMap<>();
            Iterator<String> keys = customCatJson.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                String cat = customCatJson.optString(pkg, null);
                if (KaeruDrawerPrefs.isValidCategory(cat)) {
                    overrides.put(pkg, cat);
                    restoredCats++;
                }
            }
            KaeruDrawerPrefs.setCustomCategoryOverrides(context, overrides);
        } else {
            KaeruDrawerPrefs.notifyListeners();
        }

        int restoredKaeru = 0;
        JSONObject kaeruJson = root.optJSONObject("kaeru_settings");
        if (kaeruJson != null) {
            restoredKaeru = org.froggerpro.launcher.settings.Prefs.importKaeruSettingsJson(context, kaeruJson);
        }

        return "Restored " + (restoredPrefs + restoredKaeru) + " settings and " + restoredCats
                + " custom categories";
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
