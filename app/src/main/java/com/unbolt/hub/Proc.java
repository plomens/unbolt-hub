// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

/**
 * Process helpers that work on every supported API level.
 *
 * <p>{@link Process#waitFor(long, java.util.concurrent.TimeUnit)} and
 * {@link Process#destroyForcibly()} are API 26, but Hub supports Android 7
 * (min SDK 24). This uses the API 1 {@link Process#waitFor()} on a daemon
 * watchdog thread so a stuck child can never block the caller.
 */
public final class Proc {
    private Proc() {}

    /** Wait up to {@code ms} for the process; destroy it and return false on timeout. */
    public static boolean waitFor(final Process process, long ms) {
        if (process == null) return true;
        Thread watchdog = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    process.waitFor();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "unbolt-proc-wait");
        watchdog.setDaemon(true);
        watchdog.start();
        try {
            watchdog.join(ms);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (watchdog.isAlive()) {
            process.destroy();
            return false;
        }
        return true;
    }
}
