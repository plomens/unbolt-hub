// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

/** Multi-app eventing: no-throw listener for suite events. Records idempotent receipts. */
public class SuiteEventReceiver extends BroadcastReceiver {
    private static final String TAG = "SuiteEventReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            String action = intent == null ? "" : String.valueOf(intent.getAction());
            if (intent == null || action == null || action.isEmpty() || "null".equals(action)) return;
            String eventId = str(intent, SuiteContract.Extra.EVENT_ID);
            int contractVersion = intent.getIntExtra(SuiteContract.Extra.CONTRACT_VERSION, 0);
            String source = str(intent, SuiteContract.Extra.SOURCE);
            String packId = str(intent, SuiteContract.Extra.PACK_ID);
            String host = str(intent, SuiteContract.Extra.HOST);
            long ts = intent.hasExtra(SuiteContract.Extra.TS)
                    ? intent.getLongExtra(SuiteContract.Extra.TS, System.currentTimeMillis())
                    : System.currentTimeMillis();

            if (!SuiteContract.isKnownContractVersion(contractVersion)) {
                Log.w(TAG, "unknown contractVersion=" + contractVersion + " action=" + action + " source=" + source);
            }
            Log.i(TAG, "got " + action + (packId.isEmpty() ? "" : " pack=" + packId));

            if (context != null) {
                SharedPreferences prefs = context.getSharedPreferences(SuiteContract.RECEIPTS_PREFS, Context.MODE_PRIVATE);
                if (!eventId.isEmpty() && eventId.equals(prefs.getString("last_event_id", null))) {
                    Log.i(TAG, "duplicate event ignored: " + eventId);
                    return;
                }
                SharedPreferences.Editor e = prefs.edit();
                if (!eventId.isEmpty()) e.putString("last_event_id", eventId);
                e.putString("last_event_action", action);
                e.putString("last_event_source", source);
                e.putLong("last_event_at", ts);
                e.putInt("last_event_contract_version", contractVersion);

                if (SuiteContract.Action.PACK_INSTALLED.equals(action)) {
                    if (!packId.isEmpty()) {
                        e.putString("last_pack_installed_id", packId);
                        e.putString("last_pack_installed_host", host);
                        e.putLong("last_pack_installed_at", ts);
                    }
                } else if (SuiteContract.Action.PACK_APPLIED.equals(action) || SuiteContract.Action.PACK_REMOVED.equals(action)) {
                    if (!packId.isEmpty()) {
                        e.putString("last_pack_applied_id", packId);
                        e.putString("last_pack_applied_host", host);
                        e.putLong("last_pack_applied_at", ts);
                    }
                }
                // THEME_CHANGED/THEME_RESET: receipt recorded; Hub re-reads state via SuiteEventBus.
                e.apply();
            }
            SuiteEventBus.markDirty();
        } catch (Throwable ignored) {
        }
    }

    private static String str(Intent intent, String key) {
        String v = intent.getStringExtra(key);
        return v == null || "null".equals(v) ? "" : v;
    }
}
