// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: Apache-2.0
package org.froggerpro.esimmode;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Starts the slot-2 check on LOCKED_BOOT_COMPLETED (and BOOT_COMPLETED as a fallback). */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            return;
        }
        Log.i(EsimModeService.TAG, "boot event " + action);
        // The service ignores a second start while a check is already running.
        context.startService(new Intent(context, EsimModeService.class));
    }
}
