// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: Apache-2.0
package org.froggerpro.esimmode;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.SystemProperties;
import android.telephony.TelephonyManager;
import android.util.Log;

import com.qti.extphone.Client;
import com.qti.extphone.ExtPhoneCallbackListener;
import com.qti.extphone.ExtTelephonyManager;
import com.qti.extphone.QtiSimType;
import com.qti.extphone.ServiceCallback;
import com.qti.extphone.Status;
import com.qti.extphone.Token;

import java.util.Arrays;

/**
 * Puts the modem's slot-2 SIM type back to what persist.radio.nt.esim_switch asks for.
 *
 * Mirrors stock Nothing OS (nt-telephony-common, NtESimConfigUtilQc.onConnected and
 * setSlotTwoSimType): read the current types from ExtTelephony; if slot 2 differs from the
 * wanted type, call setSimType({PHYSICAL, wanted}). Runs once per boot, then stops.
 */
public class EsimModeService extends Service {
    static final String TAG = "FroggerEsimMode";

    /** Stock's property name and values: 1 = eSIM, 0 = physical SIM2, -1 = do not touch. */
    private static final String PROP_ESIM_SWITCH = "persist.radio.nt.esim_switch";
    private static final int DEFAULT_WANTED = QtiSimType.SIM_TYPE_ESIM;

    private static final int SLOT_2 = 1;
    private static final long RETRY_DELAY_MS = 10_000;
    private static final int MAX_ATTEMPTS = 12;          // ~2 minutes for QtiTelephony/modem
    private static final long RESPONSE_TIMEOUT_MS = 15_000;
    private static final long CONNECT_TIMEOUT_MS = 45_000;
    private static final long VERIFY_DELAY_MS = 5_000;

    private HandlerThread mThread;
    private Handler mHandler;
    private ExtTelephonyManager mExt;
    private Client mClient;
    private boolean mRunning;
    private boolean mCleanedUp;
    private boolean mWaitingForResponse;
    private int mAttempt;
    private int mWanted;

    private final Runnable mCheckRunnable = this::check;

    private final Runnable mConnectTimeout = () -> {
        Log.e(TAG, "timed out waiting for ExtTelephonyService connection");
        finish();
    };

    private final ServiceCallback mServiceCallback = new ServiceCallback() {
        @Override
        public void onConnected() {
            Log.i(TAG, "ExtTelephony connected");
            mHandler.post(() -> {
                mHandler.removeCallbacks(mConnectTimeout);
                mHandler.removeCallbacks(mCheckRunnable);
                check();
            });
        }

        @Override
        public void onDisconnected() {
            Log.w(TAG, "ExtTelephony disconnected");
            mHandler.post(() -> mClient = null);
        }
    };

    private final ExtPhoneCallbackListener mListener = new ExtPhoneCallbackListener() {
        @Override
        public void setSimTypeResponse(Token token, Status status) {
            Log.i(TAG, "setSimType response token=" + token + " status=" + status);
            mHandler.post(() -> {
                if (!mWaitingForResponse) return;
                mWaitingForResponse = false;
                mHandler.removeCallbacks(mResponseTimeout);
                mHandler.postDelayed(EsimModeService.this::verify, VERIFY_DELAY_MS);
            });
        }

        @Override
        public void onSimTypeChanged(QtiSimType[] types) {
            Log.i(TAG, "modem SIM types changed: " + Arrays.toString(types));
        }
    };

    private final Runnable mResponseTimeout = () -> {
        if (!mWaitingForResponse) return;
        mWaitingForResponse = false;
        Log.w(TAG, "no setSimType response, checking the current type anyway");
        verify();
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (mRunning) return START_NOT_STICKY;
        mRunning = true;

        mWanted = readWanted();
        if (mWanted < 0) {
            Log.i(TAG, PROP_ESIM_SWITCH + " is -1, leaving the slot-2 SIM type alone");
            stopSelf();
            return START_NOT_STICKY;
        }
        TelephonyManager tm = getSystemService(TelephonyManager.class);
        int modems = tm != null ? tm.getActiveModemCount() : 0;
        if (modems < 2) {
            Log.i(TAG, "active modem count " + modems + ", no slot 2 to configure");
            stopSelf();
            return START_NOT_STICKY;
        }

        mThread = new HandlerThread(TAG);
        mThread.start();
        mHandler = new Handler(mThread.getLooper());
        mExt = ExtTelephonyManager.getInstance(this);
        Log.i(TAG, "wanted slot-2 type " + typeName(mWanted) + ", connecting to ExtTelephony");
        mHandler.postDelayed(mConnectTimeout, CONNECT_TIMEOUT_MS);
        if (!mExt.connectService(mServiceCallback)) {
            Log.e(TAG, "bindService to com.qti.phone/.ExtTelephonyService failed");
            mHandler.post(this::finish);
        }
        return START_NOT_STICKY;
    }

    private int readWanted() {
        String raw = SystemProperties.get(PROP_ESIM_SWITCH, "");
        if (raw.isEmpty()) return DEFAULT_WANTED;
        try {
            int v = Integer.parseInt(raw.trim());
            if (v == QtiSimType.SIM_TYPE_PHYSICAL || v == QtiSimType.SIM_TYPE_ESIM || v == -1) {
                return v;
            }
        } catch (NumberFormatException e) {
            // fall through
        }
        Log.w(TAG, "ignoring " + PROP_ESIM_SWITCH + "=" + raw + ", using eSIM");
        return DEFAULT_WANTED;
    }

    private void check() {
        if (mClient == null) {
            mClient = mExt.registerCallbackWithEvents(getPackageName(), mListener, new int[] {
                    ExtPhoneCallbackListener.EVENT_ON_SIM_TYPE_CHANGED,
                    ExtPhoneCallbackListener.EVENT_SET_SIM_TYPE_RESPONSE});
            if (mClient == null) {
                retry("registerCallbackWithEvents returned null");
                return;
            }
        }

        QtiSimType[] current = mExt.getCurrentSimType();
        if (current == null || current.length <= SLOT_2 || current[SLOT_2] == null
                || current[SLOT_2].get() == QtiSimType.SIM_TYPE_INVALID) {
            retry("current SIM type not available yet: " + Arrays.toString(current));
            return;
        }
        int now = current[SLOT_2].get();
        if (now == mWanted) {
            Log.i(TAG, "slot 2 already " + typeName(now) + ", nothing to do");
            finish();
            return;
        }

        QtiSimType[] supported = mExt.getSupportedSimTypes();
        Log.i(TAG, "slot 2 is " + typeName(now) + ", forcing " + typeName(mWanted)
                + " (supported " + Arrays.toString(supported) + ")");
        int slot1Type = (current[0] != null && current[0].get() != QtiSimType.SIM_TYPE_INVALID)
                ? current[0].get() : QtiSimType.SIM_TYPE_PHYSICAL;
        QtiSimType[] request = {
                new QtiSimType(slot1Type),
                new QtiSimType(mWanted)};
        Token token;
        try {
            token = mExt.setSimType(mClient, request);
        } catch (RemoteException e) {
            retry("setSimType threw " + e);
            return;
        }
        if (token == null) {
            retry("setSimType returned no token");
            return;
        }
        mWaitingForResponse = true;
        mHandler.postDelayed(mResponseTimeout, RESPONSE_TIMEOUT_MS);
    }

    private void verify() {
        QtiSimType[] current = mExt.getCurrentSimType();
        int now = (current != null && current.length > SLOT_2 && current[SLOT_2] != null)
                ? current[SLOT_2].get() : QtiSimType.SIM_TYPE_INVALID;
        if (now == mWanted) {
            Log.i(TAG, "slot 2 is now " + typeName(now));
            finish();
        } else {
            retry("slot 2 is still " + typeName(now) + " after setSimType");
        }
    }

    private void retry(String why) {
        mAttempt++;
        if (mAttempt >= MAX_ATTEMPTS) {
            Log.e(TAG, "giving up after " + mAttempt + " attempts: " + why);
            finish();
            return;
        }
        Log.w(TAG, why + "; retry " + mAttempt + "/" + MAX_ATTEMPTS);
        mHandler.removeCallbacks(mCheckRunnable);
        mHandler.postDelayed(mCheckRunnable, RETRY_DELAY_MS);
    }

    private void cleanup() {
        if (mCleanedUp) return;
        mCleanedUp = true;
        if (mHandler != null) mHandler.removeCallbacksAndMessages(null);
        if (mExt != null) {
            try {
                if (mClient != null) mExt.unregisterCallback(mListener);
            } catch (RuntimeException e) {
                // already gone
            }
            mClient = null;
            try {
                mExt.disconnectService(mServiceCallback);
            } catch (RuntimeException e) {
                // already unbound
            }
        }
    }

    private void finish() {
        cleanup();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        cleanup();
        if (mThread != null) mThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static String typeName(int type) {
        switch (type) {
            case QtiSimType.SIM_TYPE_PHYSICAL: return "physical";
            case QtiSimType.SIM_TYPE_ESIM: return "eSIM";
            case QtiSimType.SIM_TYPE_IUICC: return "iUICC";
            case QtiSimType.SIM_TYPE_INVALID: return "invalid";
            default: return "type " + type;
        }
    }
}
