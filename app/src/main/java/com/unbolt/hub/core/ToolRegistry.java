// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.unbolt.hub.BuildConfig;
import com.unbolt.hub.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The Unbolt ecosystem as the Hub sees it: installed, missing, or desktop-only. */
public final class ToolRegistry {

    public static final String KIND_APP = "app";
    public static final String KIND_MODULE = "module";
    public static final String KIND_DESKTOP = "desktop";

    /** Vector (Matrix) is the LSPosed fork that is current; keep the legacy id too. */
    public static final String MANAGER_PACKAGE = "org.matrix.vector.manager";
    public static final String LEGACY_MANAGER_PACKAGE = "org.lsposed.manager";

    /**
     * Tool id → product id in the site manifest. The manifest is the single
     * source of truth for what the download buttons point at, so a versioned
     * file name can never rot inside the APK again
     * (see CONSISTENCY-AUDIT H-01: a bundled 404 shipped in 0.6.1).
     */
    private static final java.util.Map<String, String> MANIFEST_IDS =
            new java.util.HashMap<String, String>();

    static {
        MANIFEST_IDS.put("unbolt_manager", "unbolt-manager");
        MANIFEST_IDS.put("polyqon", "polyqon");
        MANIFEST_IDS.put("polyqon_xposed", "polyqon-xposed");
        MANIFEST_IDS.put("unbolt_home", "unbolt-home");
        // Dev, Unpaq, RootForge and Orbit were missing from this map, so their cards
        // could never show an update and their download buttons used the hardcoded
        // fallback instead of the manifest (found 2026-12-11 while wiring the badges).
        MANIFEST_IDS.put("unbolt_dev", "unbolt-dev");
        MANIFEST_IDS.put("unpaq", "unpaq");
        MANIFEST_IDS.put("rootforge", "rootforge");
        MANIFEST_IDS.put("orbit", "orbit");
    }

    private ToolRegistry() {
    }

    /**
     * Newest published APK for this tool. Read from the bundled manifest on
     * every action, so the link always matches what the site actually serves;
     * the constant in {@link #tools()} is only the last-resort fallback.
     */
    public static String downloadUrl(Context context, Tool tool) {
        String product = MANIFEST_IDS.get(tool.id);
        if (product != null) {
            for (UpdateRepository.ToolUpdate update : UpdateRepository.loadLocal(context)) {
                if (product.equals(update.id) && update.apkUrl != null && !update.apkUrl.isEmpty()) {
                    return update.apkUrl;
                }
            }
        }
        return tool.downloadUrl;
    }

    /**
     * The manifest entry for this tool, or null when the bundled manifest has none
     * (desktop-only products, or a manifest that failed to parse). One lookup so the
     * Toolbox card badge and the download link can never disagree.
     */
    public static UpdateRepository.ToolUpdate published(Context context, Tool tool) {
        String product = MANIFEST_IDS.get(tool.id);
        java.util.List<UpdateRepository.ToolUpdate> manifest = UpdateRepository.loadLocal(context);
        for (UpdateRepository.ToolUpdate update : manifest) {
            if (product != null && product.equals(update.id)) return update;
        }
        // Second route: match on the package the installer would target, so a tool
        // missing from the id map still resolves (Dev and Unpaq were).
        for (UpdateRepository.ToolUpdate update : manifest) {
            String pkg = com.unbolt.hub.core.SuiteUpdater.packageFor(update);
            if (pkg != null && pkg.equals(tool.packageName)) return update;
        }
        return null;
    }

    public static List<Tool> tools() {
        List<Tool> tools = new ArrayList<>();
        tools.add(new Tool("unbolt_manager", "Unbolt Manager", "Root status, modules, terminal and app control.",
                "com.unbolt.manager", KIND_APP, 0xFFC49BFF,
                BuildConfig.SITE_BASE + "/downloads/",
                BuildConfig.SITE_BASE + "/downloads/UnboltManager-1.1.107-release.apk"));
        tools.add(new Tool("polyqon", "PolyQon", "Theme One UI with colours you choose.",
                "com.polyqon.app", KIND_APP, 0xFF3787FF,
                BuildConfig.SITE_BASE + "/tools/polyqon/",
                BuildConfig.SITE_BASE + "/downloads/polyqon-app-0.9.499-webview.apk"));
        // Play build: no Xposed module card or module download link, and no
        // rooting-guide card. Play treats module installs and rooting instructions as
        // interference with the device/elevated privileges; the full build keeps both.
        if (!BuildConfig.PLAY_BUILD) {
            tools.add(new Tool("polyqon_xposed", "PolyQon Xposed", "Optional add-on for launcher tweaks. Needs Vector (the LSPosed fork) to load it.",
                    "com.polyqon.xposed", KIND_MODULE, 0xFF30D158,
                    BuildConfig.SITE_BASE + "/tools/polyqon/",
                    BuildConfig.SITE_BASE + "/downloads/polyqon-xposed-0.9.80.apk"));
        }
        // The launcher ships a production id and a .debug id (the build the bench
        // runs); without both, Tools read "Not installed" on a phone that has it.
        tools.add(new Tool("unbolt_home", "Unbolt Home", "Unbolt's home screen with app grid, dock and Spaces.",
                "com.unbolt.home", KIND_APP, 0xFFFFB84D,
                BuildConfig.SITE_BASE + "/tools/unbolt-home/",
                BuildConfig.SITE_BASE + "/downloads/UnboltHome-0.21.66-release.apk",
                "com.unbolt.home.debug"));
        // Newer suite members: Dev and Unpaq were missing from both tabs. (Stemcell is a
        // separate project and does not belong in the suite list.)
        // Play build: Dev and Unpaq are developer/unpacker tools, so the
        // store variant has no cards, wiring or package queries for them.
        if (!BuildConfig.PLAY_BUILD) {
            tools.add(new Tool("unbolt_dev", "Unbolt Dev", "Builder lab for suite icons, widgets, workspaces and themes.",
                    "com.unbolt.dev", KIND_APP, 0xFFA78BFA,
                    BuildConfig.SITE_BASE + "/apks/unbolt-dev/",
                    BuildConfig.SITE_BASE + "/downloads/UnboltDev-1.2.39-release.apk"));
            tools.add(new Tool("unpaq", "Unpaq", "Unpack and patch One UI packages without a full decompile.",
                    "com.unbolt.unpaq", KIND_APP, 0xFF38BDF8,
                    BuildConfig.SITE_BASE + "/downloads/",
                    BuildConfig.SITE_BASE + "/downloads/com.unbolt.unpaq-0.1.38.apk"));
        }

        if (!BuildConfig.PLAY_BUILD) {
            tools.add(new Tool("rootforge", "RootForge", "Guides you through rooting a Samsung phone on a computer.",
                    null, KIND_DESKTOP, 0xFFFF6A3D,
                    BuildConfig.SITE_BASE + "/downloads/",
                    BuildConfig.SITE_BASE + "/downloads/"));
        }
        tools.add(new Tool("orbit", "Orbit", "Downloads official Samsung firmware on a computer.",
                null, KIND_DESKTOP, 0xFF8B5CF6,
                BuildConfig.SITE_BASE + "/tools/orbit/",
                BuildConfig.SITE_BASE + "/tools/orbit/"));
        return Collections.unmodifiableList(tools);
    }

    public static Tool byId(String id) {
        for (Tool tool : tools()) {
            if (tool.id.equals(id)) {
                return tool;
            }
        }
        return null;
    }

    public static State state(Context context, Tool tool) {
        if (tool.packageNames.length == 0) {
            return new State(false, null, false, false, null);
        }
        boolean installed = false;
        String version = null;
        boolean hasLauncher = false;
        String resolved = null;
        PackageManager manager = context.getPackageManager();
        for (String candidate : tool.packageNames) {
            try {
                PackageInfo info = manager.getPackageInfo(candidate, 0);
                installed = true;
                resolved = candidate;
                version = info.versionName;
                hasLauncher = manager.getLaunchIntentForPackage(candidate) != null;
                break;
            } catch (Throwable ignored) {
            }
        }
        boolean managerInstalled = isInstalled(context, MANAGER_PACKAGE)
                || isInstalled(context, LEGACY_MANAGER_PACKAGE);
        return new State(installed, version, hasLauncher, managerInstalled, resolved);
    }

    public static boolean isInstalled(Context context, String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String installedVersion(Context context, String packageName) {
        try {
            return context.getPackageManager().getPackageInfo(packageName, 0).versionName;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** First of the candidate package ids that is installed; null when none is. */
    public static String installedVersion(Context context, String... packageNames) {
        for (String candidate : packageNames) {
            String version = installedVersion(context, candidate);
            if (version != null) {
                return version;
            }
        }
        return null;
    }

    public static String primaryLabel(Context context, Tool tool, State state) {
        switch (tool.kind) {
            case KIND_APP:
                return state.installed
                        ? context.getString(R.string.action_open)
                        : context.getString(R.string.action_get_tool, tool.name);
            case KIND_MODULE:
                if (!state.installed) {
                    return context.getString(R.string.action_get_module);
                }
                return state.managerInstalled
                        ? context.getString(R.string.action_open_manager)
                        : context.getString(R.string.action_module_info);
            default:
                return context.getString(R.string.action_open_downloads);
        }
    }

    public static String secondaryLabel(Context context, Tool tool, State state) {
        if (KIND_DESKTOP.equals(tool.kind) || !state.installed) {
            return context.getString(R.string.action_copy_link);
        }
        if ("unbolt_home".equals(tool.id)) {
            return context.getString(R.string.action_home_settings);
        }
        if ("unbolt_manager".equals(tool.id)) {
            return context.getString(R.string.action_open_lab);
        }
        return context.getString(R.string.action_app_info);
    }

    /** Performs the primary action. Returns a short log label, or null if nothing happened. */
    public static String primary(Context context, Tool tool, State state) {
        if (KIND_DESKTOP.equals(tool.kind)) {
            return Intents.openUrl(context, downloadUrl(context, tool)) ? "Opened " + tool.name + " downloads" : null;
        }
        if (!state.installed) {
            return Intents.openUrl(context, downloadUrl(context, tool)) ? "Opened " + tool.name + " download" : null;
        }
        String pkg = state.packageName != null ? state.packageName : tool.packageName;
        if (KIND_MODULE.equals(tool.kind)) {
            if (state.managerInstalled
                    && (Intents.launchPackage(context, MANAGER_PACKAGE)
                        || Intents.launchPackage(context, LEGACY_MANAGER_PACKAGE))) {
                return "Opened Vector";
            }
            return Intents.appDetails(context, pkg) ? "Opened " + tool.name + " info" : null;
        }
        if (Intents.launchPackage(context, pkg)) {
            return "Launched " + tool.name;
        }
        return Intents.appDetails(context, pkg) ? "Opened " + tool.name + " info" : null;
    }

    /** Performs the secondary action. Returns a short log label, or null. */
    public static String secondary(Context context, Tool tool, State state) {
        if (KIND_DESKTOP.equals(tool.kind) || !state.installed) {
            Intents.copy(context, tool.name, downloadUrl(context, tool));
            return "Copied " + tool.name + " link";
        }
        if ("unbolt_home".equals(tool.id)) {
            return Intents.homeSettings(context) ? "Opened Home settings" : null;
        }
        String pkg = state.packageName != null ? state.packageName : tool.packageName;
        if ("unbolt_manager".equals(tool.id)) {
            return Intents.launchPackageTab(context, pkg, "lab")
                    ? "Opened Module Lab" : null;
        }
        return Intents.appDetails(context, pkg) ? "Opened " + tool.name + " info" : null;
    }

    public static final class Tool {
        public final String id;
        public final String name;
        public final String tagline;
        public final String packageName;
        public final String[] packageNames;
        public final String kind;
        public final int color;
        public final String detailsUrl;
        public final String downloadUrl;

        public Tool(String id, String name, String tagline, String packageName, String kind,
                    int color, String detailsUrl, String downloadUrl,
                    String... alternatePackages) {
            this.id = id;
            this.name = name;
            this.tagline = tagline;
            this.packageName = packageName;
            this.kind = kind;
            this.color = color;
            this.detailsUrl = detailsUrl;
            this.downloadUrl = downloadUrl;
            int extra = alternatePackages == null ? 0 : alternatePackages.length;
            this.packageNames = new String[packageName == null ? extra : extra + 1];
            int at = 0;
            if (packageName != null) this.packageNames[at++] = packageName;
            for (int i = 0; i < extra; i++) this.packageNames[at++] = alternatePackages[i];
        }
    }

    public static final class State {
        public final boolean installed;
        public final String version;
        public final boolean hasLauncher;
        public final boolean managerInstalled;
        /** The package id that actually answered on this phone, or null. */
        public final String packageName;

        public State(boolean installed, String version, boolean hasLauncher,
                     boolean managerInstalled, String packageName) {
            this.installed = installed;
            this.version = version;
            this.hasLauncher = hasLauncher;
            this.managerInstalled = managerInstalled;
            this.packageName = packageName;
        }
    }
}
