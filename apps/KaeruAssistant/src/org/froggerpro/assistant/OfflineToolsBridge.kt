// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.froggerpro.assistant.core.OfflineToolCall
import org.froggerpro.assistant.core.OfflineToolResult
import org.froggerpro.assistant.core.OfflineTools

/** Android bridge running allowlisted, read-only offline tools for local GGUF inference. */
internal object OfflineToolsBridge {
    suspend fun execute(ctx: Context, call: OfflineToolCall): OfflineToolResult = runInterruptible(Dispatchers.IO) {
        val appCtx = ctx.applicationContext
        OfflineTools.dispatch(call, healthSnapshotProvider = { runCatching { health(appCtx) }.getOrDefault("") })
    }
}
