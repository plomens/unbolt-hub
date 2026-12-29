// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.Context;

/**
 * In-process signal from SuiteEventReceiver to the foreground app: a suite event
 * (theme/pack applied/removed) arrived, so the host should re-read its state.
 * The receiver runs in the same process, so a static flag is enough; the app
 * checks it on resume and refreshes (state is also re-read on demand).
 */
public final class SuiteEventBus {
    private SuiteEventBus() {}

    private static volatile boolean sDirty;
    private static volatile long sDirtyAt;

    public static void markDirty() {
        sDirty = true;
        sDirtyAt = System.currentTimeMillis();
    }

    public static boolean isDirty() { return sDirty; }

    public static long dirtyAt() { return sDirtyAt; }

    public static void clear() { sDirty = false; sDirtyAt = 0L; }

    /** Re-reads any suite state that may have changed. Safe to call from the main thread. */
    public static void refreshIfDirty(Context context) {
        if (!sDirty) return;
        try {
            com.unbolt.hub.core.SiteSync.syncInBackground(context, null);
        } catch (Throwable ignored) {
        }
        clear();
    }
}
