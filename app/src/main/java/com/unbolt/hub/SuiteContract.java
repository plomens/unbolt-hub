// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
// Generated from unbolt-dev/spec/suite-link.json by tools/gen_suite_link.py — do not hand-edit.

package com.unbolt.hub;

public final class SuiteContract {
    private SuiteContract() {}

    public static final int CONTRACT_VERSION = 2;
    public static final int CONTRACT_MIN_VERSION = 1;
    public static final int[] KNOWN_CONTRACT_VERSIONS = new int[] {0, 1, 2};
    public static final String THEME_PERMISSION = "com.polyqon.app.permission.THEME";
    public static final String EVENT_SCHEMA = "suite-event/1";
    public static final String RECEIPTS_PREFS = "suite_receipts";

    public static final class Action {
        private Action() {}
        public static final String THEME_CHANGED = "com.polyqon.app.action.THEME_CHANGED";
        public static final String PACK_APPLIED = "com.polyqon.app.action.PACK_APPLIED";
        public static final String PACK_REMOVED = "com.polyqon.app.action.PACK_REMOVED";
        public static final String THEME_RESET = "com.polyqon.app.action.THEME_RESET";
        public static final String PACK_INSTALLED = "com.unbolt.unpaq.action.PACK_INSTALLED";
    }

    public static final class Extra {
        private Extra() {}
        public static final String SOURCE = "source";
        public static final String EVENT_ID = "event_id";
        public static final String CONTRACT_VERSION = "contractVersion";
        public static final String PACK_ID = "pack_id";
        public static final String HOST = "host";
        public static final String RESULT = "result";
        public static final String MESSAGE = "message";
        public static final String TS = "ts";
    }

    public static final class Target {
        public final String pkg;
        public final String cls;
        public Target(String pkg, String cls) { this.pkg = pkg; this.cls = cls; }
    }

    public static final Target[] BROADCAST_TARGETS = new Target[] {
        new Target("com.unbolt.dev", "com.unbolt.dev.SuiteEventReceiver"),
        new Target("com.unbolt.hub", "com.unbolt.hub.SuiteEventReceiver"),
        new Target("com.unbolt.manager", "com.unbolt.manager.SuiteEventReceiver"),
        new Target("com.polyqon.app", "com.polyqon.app.SuiteEventReceiver"),
        new Target("com.unbolt.home", "com.unbolt.home.SuiteEventReceiver"),
    };

    public static boolean isKnownContractVersion(int v) {
        for (int k : KNOWN_CONTRACT_VERSIONS) if (k == v) return true;
        return false;
    }

    public static boolean isSupportedContractVersion(int v) {
        return (v >= CONTRACT_MIN_VERSION && v <= CONTRACT_VERSION) || isKnownContractVersion(v);
    }
}
