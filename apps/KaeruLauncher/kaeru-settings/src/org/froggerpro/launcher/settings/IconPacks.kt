// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.settings

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.concurrent.ConcurrentHashMap

/** ADW/Nova-style icon packs: activities handling org.adw.launcher.THEMES, mapped by appfilter.xml. */
object IconPacks {
    const val ACTION = "org.adw.launcher.THEMES"

    data class Pack(val pkg: String, val label: String)

    private class Loaded(val pkg: String, val res: Resources, val map: Map<ComponentName, String>)

    @Volatile private var loaded: Loaded? = null
    private val ids = ConcurrentHashMap<String, Int>()

    fun available(ctx: Context): List<Pack> {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(ACTION), PackageManager.MATCH_ALL)
            .map { Pack(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }

    /** The current pack's drawable for [component], or null (no pack, not themed, or pack broken). */
    @JvmStatic
    fun iconFor(ctx: Context, component: ComponentName, dpi: Int): Drawable? {
        val pkg = ctx.applicationContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            .getString("icon_pack", null)?.takeIf { it.isNotBlank() } ?: return null
        val l = load(ctx, pkg) ?: return null
        val name = l.map[component] ?: return null
        @SuppressLint("DiscouragedApi")
        val id = ids.getOrPut(name) { l.res.getIdentifier(name, "drawable", l.pkg) }
        if (id == 0) return null
        return runCatching { l.res.getDrawableForDensity(id, dpi, null) }.getOrNull()
    }

    private fun load(ctx: Context, pkg: String): Loaded? {
        loaded?.let { if (it.pkg == pkg) return it }
        val l = runCatching {
            val res = ctx.packageManager.getResourcesForApplication(pkg)
            Loaded(pkg, res, parse(res, pkg))
        }.getOrNull() ?: return null
        ids.clear()
        loaded = l
        return l
    }

    @SuppressLint("DiscouragedApi")
    private fun parse(res: Resources, pkg: String): Map<ComponentName, String> {
        val parser: XmlPullParser = res.getIdentifier("appfilter", "xml", pkg).takeIf { it != 0 }
            ?.let { res.getXml(it) }
            ?: XmlPullParserFactory.newInstance().newPullParser().apply {
                setInput(res.assets.open("appfilter.xml"), null)
            }
        val map = HashMap<ComponentName, String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
            val comp = parser.getAttributeValue(null, "component") ?: continue
            val drawable = parser.getAttributeValue(null, "drawable") ?: continue
            // component="ComponentInfo{pkg/cls}"
            val inner = comp.substringAfter('{', "").substringBefore('}', "")
            ComponentName.unflattenFromString(inner)?.let { map[it] = drawable }
        }
        return map
    }

    /** Forget the loaded pack (after a pack change). */
    @JvmStatic
    fun reset() { loaded = null; ids.clear() }
}
