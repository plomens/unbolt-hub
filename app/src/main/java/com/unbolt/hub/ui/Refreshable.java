// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

/** Implemented by fragments that should refresh when shown again. */
public interface Refreshable {
    void onShown();
}
