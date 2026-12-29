// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.os.Bundle;

/** Implemented by toys that own sensors, camera sessions or timers. */
public interface LifecycleToy {
    void start();

    void stop();

    void destroy();

    /**
     * Writes the small amount of play state that must survive a rotation or a
     * configuration change (maze level and clock, buzz pattern, gravity mode).
     * Views rebuild themselves in onCreate, so anything saved here is applied
     * again through {@link #restoreState(Bundle)} before the first layout pass.
     */
    default void saveState(Bundle out) {
    }

    default void restoreState(Bundle in) {
    }
}
