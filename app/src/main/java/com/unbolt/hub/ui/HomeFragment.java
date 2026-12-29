// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.unbolt.hub.MainActivity;
import com.unbolt.hub.R;
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.core.BatteryMath;
import com.unbolt.hub.core.BatteryReport;
import com.unbolt.hub.core.DeviceInfo;
import com.unbolt.hub.core.Formatters;
import com.unbolt.hub.core.Intents;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.core.ThemePreset;
import com.unbolt.hub.core.ThemeSync;
import com.unbolt.hub.play.Haptics;
import com.unbolt.hub.play.PlaygroundActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Device dashboard: identity, integrity, resources and PolyQon palette. */
public class HomeFragment extends Fragment implements Refreshable {

    private static final String STATE_DEVICE_OPEN = "home_device";
    private static final String STATE_CHECKS_OPEN = "home_checks";

    private TextView deviceName;
    private TextView deviceSubtitle;
    private TextView deviceBuild;
    private TextView chipRoot;
    private TextView chipBoot;
    private TextView textStorage;
    private TextView textMemory;
    private TextView textBattery;
    private TextView textDeviceSummary;
    private LinearLayout infoContainer;
    private MaterialCardView errorCard;
    private MaterialCardView playgroundCard;
    private MaterialCardView deviceCard;
    private MaterialButton btnCopy;
    private MaterialButton btnShare;
    private MaterialButton btnRetry;
    private ImageButton btnRefresh;
    private CircularProgressIndicator heroProgress;
    private LinearProgressIndicator progressStorage;
    private LinearProgressIndicator progressMemory;
    private LinearProgressIndicator progressBattery;
    private StatusRingView heroRing;
    private final Motion.EdgePulse chipEdgePulse = new Motion.EdgePulse();
    private boolean entrancePlayed;

    private ExecutorService executor;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private DeviceInfo info;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_home, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        deviceName = view.findViewById(R.id.device_name);
        deviceSubtitle = view.findViewById(R.id.device_subtitle);
        deviceBuild = view.findViewById(R.id.device_build);
        chipRoot = view.findViewById(R.id.chip_root);
        chipBoot = view.findViewById(R.id.chip_boot);
        textStorage = view.findViewById(R.id.text_storage);
        textMemory = view.findViewById(R.id.text_memory);
        textBattery = view.findViewById(R.id.text_battery);
        textDeviceSummary = view.findViewById(R.id.text_device_summary);
        infoContainer = view.findViewById(R.id.info_container);
        errorCard = view.findViewById(R.id.error_card);
        playgroundCard = view.findViewById(R.id.playground_card);
        deviceCard = view.findViewById(R.id.device_card);
        btnCopy = view.findViewById(R.id.btn_copy);
        btnShare = view.findViewById(R.id.btn_share);
        btnRetry = view.findViewById(R.id.btn_retry);
        btnRefresh = view.findViewById(R.id.btn_refresh);
        heroProgress = view.findViewById(R.id.hero_progress);
        progressStorage = view.findViewById(R.id.progress_storage);
        progressMemory = view.findViewById(R.id.progress_memory);
        progressBattery = view.findViewById(R.id.progress_battery);
        heroRing = view.findViewById(R.id.hero_ring);
        if (heroRing != null) {
            heroRing.setMotionMode(Motion.profile(requireContext()));
        }

        boolean deviceOpen = Prefs.accordionOpen(requireContext(), STATE_DEVICE_OPEN, false);
        Ui.disclosure(view.findViewById(R.id.device_toggle), view.findViewById(R.id.device_details_body),
                view.findViewById(R.id.device_chevron), deviceOpen,
                open -> Prefs.setAccordionOpen(requireContext(), STATE_DEVICE_OPEN, open));

        boolean checksOpen = Prefs.accordionOpen(requireContext(), STATE_CHECKS_OPEN, false);
        Ui.disclosure(view.findViewById(R.id.checks_toggle), view.findViewById(R.id.checks_body),
                view.findViewById(R.id.checks_chevron), checksOpen,
                open -> Prefs.setAccordionOpen(requireContext(), STATE_CHECKS_OPEN, open));

        executor = Executors.newSingleThreadExecutor();
        btnCopy.setOnClickListener(v -> copyInfo());
        btnShare.setOnClickListener(v -> shareInfo());
        playgroundCard.setOnClickListener(v -> openPlayground());
        btnRefresh.setOnClickListener(v -> load(true));
        btnRetry.setOnClickListener(v -> load(true));
        Ui.glowCards(view);
        // The hero is a flat identity block now, not a card: no halo, no rim.
        ThemePreset.Colors palette = ThemePreset.current(requireContext())
                .colors(requireContext());
        if (playgroundCard != null) Ui.glowCard(playgroundCard, palette.secondary);
        if (deviceCard != null) Ui.glowCard(deviceCard, palette.primary);
        Motion.springCards(view.findViewById(R.id.home_content));
        load(info == null);
    }

    @Override
    public void onShown() {
        if (isAdded()) {
            if (heroRing != null) {
                heroRing.setMotionMode(Motion.profile(requireContext()));
            }
            View current = getView();
            if (current != null) {
                Motion.springCards(current.findViewById(R.id.home_content));
            }
            playEntrance();
            startChipPulse();
            load(info == null);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (isAdded() && !isHidden()) {
            startChipPulse();
        }
    }

    @Override
    public void onPause() {
        chipEdgePulse.stop();
        super.onPause();
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) {
            chipEdgePulse.stop();
        } else if (isAdded() && isResumed()) {
            startChipPulse();
        }
    }

    private void playEntrance() {
        if (entrancePlayed) {
            return;
        }
        View view = getView();
        if (view == null) {
            return;
        }
        ViewGroup content = view.findViewById(R.id.home_content);
        if (content == null) {
            return;
        }
        entrancePlayed = true;
        Motion.staggerGroup(content, view.findViewById(R.id.home_hero));
    }

    private void startChipPulse() {
        if (!isAdded() || isHidden() || !isResumed() || getView() == null) {
            return;
        }
        chipEdgePulse.start(requireContext());
    }

    private void load(boolean showSpinner) {
        if (getView() == null || executor == null || executor.isShutdown()) {
            return;
        }
        final Context appContext = requireContext().getApplicationContext();
        if (showSpinner) {
            heroProgress.setVisibility(View.VISIBLE);
        }
        errorCard.setVisibility(View.GONE);
        try {
            executor.execute(() -> {
                try {
                    DeviceInfo collected = DeviceInfo.collect(appContext);
                    handler.post(() -> {
                        if (!isAdded()) {
                            return;
                        }
                        info = collected;
                        bind(collected);
                    });
                } catch (Throwable error) {
                    handler.post(() -> {
                        if (!isAdded()) {
                            return;
                        }
                        heroProgress.setVisibility(View.GONE);
                        errorCard.setVisibility(View.VISIBLE);
                    });
                }
            });
        } catch (Throwable ignored) {
            // Executor raced with onDestroyView; nothing to update.
        }
    }

    private void bind(DeviceInfo data) {
        Context context = requireContext();
        deviceName.setText(getString(R.string.device_title, data.manufacturer, data.model));
        String subtitle = getString(R.string.hero_android, data.androidRelease);
        if (data.oneUi != null) {
            subtitle = subtitle + " · " + data.oneUi;
        }
        deviceSubtitle.setText(subtitle);
        deviceBuild.setText(getString(R.string.hero_build, data.buildId));

        bindRootChip(data.root);
        bindBootChip(data.boot);
        bindHeroRing(data.boot);
        textDeviceSummary.setText(getString(R.string.home_device_summary, data.model,
                data.androidRelease,
                data.root.detected ? getString(R.string.root_detected)
                        : getString(R.string.root_not_detected)));

        infoContainer.removeAllViews();
        addRow(getString(R.string.label_model), data.model);
        if (data.device != null && !data.device.isEmpty()) {
            addRow(getString(R.string.label_device), data.device);
        }
        addRow(getString(R.string.label_android), data.androidRelease + " (SDK " + data.sdk + ")");
        if (data.oneUi != null) {
            addRow(getString(R.string.label_oneui), data.oneUi);
        }
        addRow(getString(R.string.label_build), data.buildId);
        addRow(getString(R.string.label_security), data.securityPatch);
        addRow(getString(R.string.label_fingerprint), data.fingerprint);
        addRow(getString(R.string.label_abi), data.abi);
        addRow(getString(R.string.label_root),
                data.root.detected ? getString(R.string.root_detected) + " · " + data.root.method
                        : getString(R.string.root_not_detected));
        String boot = data.boot.label;
        if (data.boot.detail != null && !data.boot.detail.isEmpty()) {
            boot = boot + " · " + data.boot.detail;
        }
        addRow(getString(R.string.label_bootloader), boot);

        bindBattery(context);

        bindResources(data);

        int accent = ThemeSync.accent(context);
        progressStorage.setIndicatorColor(accent);
        progressMemory.setIndicatorColor(accent);
        progressBattery.setIndicatorColor(accent);

        startChipPulse();
        heroProgress.setVisibility(View.GONE);
        errorCard.setVisibility(View.GONE);
    }

    private void bindResources(DeviceInfo data) {
        long used = Math.max(0, data.storageTotal - data.storageFree);
        int storagePercent = data.storageTotal > 0
                ? (int) Math.min(1000, used * 1000 / data.storageTotal) : 0;
        progressStorage.setProgressCompat(storagePercent, true);
        textStorage.setText(getString(R.string.storage_free_of,
                Formatters.bytes(data.storageFree), Formatters.bytes(data.storageTotal)));

        long memoryUsed = Math.max(0, data.memoryTotal - data.memoryFree);
        int memoryPercent = data.memoryTotal > 0
                ? (int) Math.min(1000, memoryUsed * 1000 / data.memoryTotal) : 0;
        progressMemory.setProgressCompat(memoryPercent, true);
        textMemory.setText(getString(R.string.memory_free_of,
                Formatters.bytes(data.memoryFree), Formatters.bytes(data.memoryTotal)));

        if (data.batteryPercent < 0) {
            progressBattery.setProgressCompat(0, false);
            textBattery.setText(R.string.battery_unknown);
        } else {
            progressBattery.setProgressCompat(Math.min(1000, data.batteryPercent * 10), true);
            textBattery.setText(data.charging
                    ? getString(R.string.battery_charging, data.batteryPercent)
                    : getString(R.string.battery_level, data.batteryPercent));
        }
    }

    private void bindRootChip(DeviceInfo.Root root) {
        int fg = root.detected ? green() : dim();
        chipRoot.setText(root.detected
                ? R.string.root_detected : R.string.root_not_detected);
        chipRoot.setTextColor(fg);
    }

    private void bindBootChip(DeviceInfo.Boot boot) {
        String label = boot.label;
        int fg;
        // Locked is the blocking state for this line, not a success: green is
        // reserved for Unlocked, amber warns that the bootloader still blocks.
        if ("Locked".equals(label)) {
            fg = gold();
        } else if ("Unlocked".equals(label)) {
            fg = green();
        } else {
            fg = dim();
        }
        chipBoot.setText(label);
        chipBoot.setTextColor(fg);
    }

    /** Keep the hero ring tied to the verified-boot state, not just decoration. */
    private void bindHeroRing(DeviceInfo.Boot boot) {
        if (heroRing == null) {
            return;
        }
        String state = verifiedState(boot);
        int colour;
        if ("green".equalsIgnoreCase(state)) {
            colour = green();
        } else if ("orange".equalsIgnoreCase(state) || "yellow".equalsIgnoreCase(state)) {
            colour = gold();
        } else if ("red".equalsIgnoreCase(state)) {
            colour = lava();
        } else if ("Locked".equals(boot.label)) {
            colour = Ui.primary(requireContext());
        } else {
            colour = dim();
        }
        heroRing.setAccent(colour);
    }

    private boolean nightMode() {
        return (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private int green() { return nightMode() ? 0xFF4ADE80 : 0xFF1B8A44; }
    private int gold() { return nightMode() ? 0xFFFFC46B : 0xFF9A6400; }
    private int lava() { return nightMode() ? 0xFFFF7A59 : 0xFFC44A2A; }
    private int cyan() { return nightMode() ? 0xFF22D3EE : 0xFF0B7C9A; }
    private int dim() { return nightMode() ? 0xFF9AA6C3 : 0xFF6E6E73; }

    /** Theme-aware token chip backgrounds. */
    private int chipBg(int fg) {
        boolean night = nightMode();
        if (fg == green()) return night ? 0xFF123222 : 0xFFDDF5E5;
        if (fg == gold()) return night ? 0xFF33280E : 0xFFF5EBCF;
        if (fg == lava()) return night ? 0xFF3A1712 : 0xFFF8E0D8;
        if (fg == cyan()) return night ? 0xFF102A3A : 0xFFD9F1F7;
        return night ? 0xFF1A2438 : 0xFFEDF0F5;
    }

    private static String verifiedState(DeviceInfo.Boot boot) {        if (boot.detail == null) {
            return null;
        }
        String prefix = "verified boot ";
        int start = boot.detail.indexOf(prefix);
        if (start < 0) {
            return null;
        }
        start += prefix.length();
        int end = boot.detail.indexOf(" · ", start);
        return end < 0 ? boot.detail.substring(start) : boot.detail.substring(start, end);
    }

    /**
     * Battery health, cycles, thermals and live electrical readings. Everything
     * here comes from public Android APIs plus best-effort sysfs reads, so it
     * works on a stock, unrooted phone — the same numbers the Samsung Members
     * diagnostic reports, but without leaving the app.
     */
    private void bindBattery(Context context) {
        BatteryReport report = BatteryReport.collect(context);
        int percent = report.healthPercent();
        String healthValue;
        if (percent >= 0) {
            healthValue = getString(R.string.battery_health_value,
                    percent, BatteryMath.healthVerdict(percent));
        } else {
            healthValue = getString(R.string.battery_health_hidden);
        }
        addRow(getString(R.string.label_battery_health), healthValue);

        String cycles = BatteryMath.cycleLabel(report.cycleCount);
        if (!cycles.isEmpty()) {
            addRow(getString(R.string.label_battery_cycles), cycles);
        }
        String temp = BatteryMath.formatCelsius(report.temperatureTenths);
        if (!temp.isEmpty()) {
            addRow(getString(R.string.label_battery_temperature), temp);
        }
        String volts = BatteryMath.formatVolts(report.voltageMv);
        String amps = BatteryMath.formatMilliAmps(report.currentUa);
        if (!volts.isEmpty() || !amps.isEmpty()) {
            String value = volts;
            if (!amps.isEmpty()) {
                value = value.isEmpty() ? amps : value + " · " + amps;
            }
            addRow(getString(R.string.label_battery_power_draw), value);
        }
        String watts = BatteryMath.formatWatts(report.voltageMv, report.currentUa);
        if (!watts.isEmpty()) {
            addRow(getString(R.string.label_battery_watts), watts);
        }
        String counter = BatteryMath.formatMah(report.chargeCounterUah);
        if (!counter.isEmpty()) {
            addRow(getString(R.string.label_battery_charge_counter), counter);
        }
        if (report.thermalStatus >= 0) {
            String thermal = BatteryMath.thermalLabel(report.thermalStatus);
            if (!Float.isNaN(report.thermalHeadroom) && report.thermalHeadroom > 0) {
                thermal = thermal + " · " + getString(R.string.battery_headroom_value,
                        String.format(java.util.Locale.US, "%.2f", report.thermalHeadroom));
            }
            addRow(getString(R.string.label_battery_thermal), thermal);
        }
        addRow(getString(R.string.label_battery_state),
                BatteryMath.statusLabel(report.status) + " · "
                        + BatteryMath.healthLabel(report.health));
    }

    private void addRow(String label, String value) {
        View row = getLayoutInflater().inflate(R.layout.item_info, infoContainer, false);
        ((TextView) row.findViewById(R.id.info_label)).setText(label);
        ((TextView) row.findViewById(R.id.info_value)).setText(value);
        infoContainer.addView(row);
    }

    private void openPlayground() {
        Haptics.tick(playgroundCard);
        ActivityLog.add(requireContext(), "play", getString(R.string.playground_log), "Playground");
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).showTab(MainActivity.TAB_PLAYGROUND);
        } else {
            startActivity(new Intent(requireContext(), PlaygroundActivity.class));
        }
    }

    private void copyInfo() {
        if (info == null) {
            Intents.toast(requireContext(), getString(R.string.home_loading));
            return;
        }
        Intents.copy(requireContext(), "Unbolt Hub device info", info.summary());
        ActivityLog.add(requireContext(), "copy", "Copied device info", info.model);
    }

    private void shareInfo() {
        if (info == null) {
            Intents.toast(requireContext(), getString(R.string.home_loading));
            return;
        }
        Intents.share(requireContext(), "Unbolt Hub device report", info.summary());
        ActivityLog.add(requireContext(), "share", "Shared device report", info.model);
    }

    @Override
    public void onDestroyView() {
        chipEdgePulse.clear();
        if (executor != null) {
            executor.shutdownNow();
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroyView();
    }
}
