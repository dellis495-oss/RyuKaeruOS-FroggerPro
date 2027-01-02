// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser

import android.system.Os

/** Closes every way out of this app except TCP, see jni/onlytcp.c. Has to happen before the web engine starts. */
internal object OnlyTcp {
    /** False when it did not work; then nothing may be opened. */
    val locked: Boolean by lazy {
        runCatching {
            // Older Android versions need this to stop answering name lookups.
            Os.setenv("ANDROID_DNS_MODE", "local", true)
            System.loadLibrary("kaeru_onlytcp")
            lock()
        }.getOrDefault(false)
    }

    /** Makes the web engine take UTC for the phone's time zone, see jni/clock.c. Only after the engine was started. */
    fun setClock() { if (locked) android.util.Log.i("KaeruOnion", "clock: ${utc()}") }

    @JvmStatic private external fun lock(): Boolean
    @JvmStatic private external fun utc(): Int
}
