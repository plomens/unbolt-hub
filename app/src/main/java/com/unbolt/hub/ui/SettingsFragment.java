// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.slider.Slider;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.unbolt.hub.BuildConfig;
import com.unbolt.hub.HubApp;
import com.unbolt.hub.MainActivity;
import com.unbolt.hub.R;
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.core.DeviceInfo;
import com.unbolt.hub.core.Formatters;
import com.unbolt.hub.core.Intents;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.core.ThemeAccent;
import com.unbolt.hub.core.ThemePreset;
import com.unbolt.hub.core.ThemeSync;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Essentials first, then persisted accordions for appearance, data and about. */
public class SettingsFragment extends Fragment implements Refreshable {

    private static final String KEY_APPEARANCE_OPEN = "settings_appearance";
    private static final String KEY_DATA_OPEN = "settings_data";
    private static final String KEY_ABOUT_OPEN = "settings_about";

    private MaterialButtonToggleGroup modeGroup;
    private MaterialButtonToggleGroup themeGroup;
    private MaterialButtonToggleGroup presetGroup;
    private MaterialButtonToggleGroup presetGroup2;
    private MaterialButtonToggleGroup presetGroup3;
    private MaterialSwitch switchDynamic;
    private MaterialSwitch switchPolyqon;
    private TextView textDynamicDesc;
    private TextView textPolyqonStatus;
    private TextView textModeSummary;
    private TextView textAppearanceSummary;
    private TextView textPresetSummary;
    private LinearLayout swatches;
    private View swatchPrimary;
    private View swatchSecondary;
    private View swatchTertiary;

    private ExecutorService executor;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        // Simple/Advanced is retired for now: it hid controls and duplicated the bottom rail.
        View modeCard = view.findViewById(R.id.card_mode);
        if (modeCard != null) modeCard.setVisibility(View.GONE);

        Context context = requireContext();

        modeGroup = view.findViewById(R.id.mode_group);
        themeGroup = view.findViewById(R.id.theme_group);
        presetGroup = view.findViewById(R.id.preset_group);
        presetGroup2 = view.findViewById(R.id.preset_group2);
        presetGroup3 = view.findViewById(R.id.preset_group3);
        switchDynamic = view.findViewById(R.id.switch_dynamic);
        switchPolyqon = view.findViewById(R.id.switch_polyqon);
        textDynamicDesc = view.findViewById(R.id.text_dynamic_desc);
        textPolyqonStatus = view.findViewById(R.id.text_polyqon_status);
        textModeSummary = view.findViewById(R.id.text_mode_summary);
        textAppearanceSummary = view.findViewById(R.id.text_appearance_summary);
        textPresetSummary = view.findViewById(R.id.text_preset_summary);
        swatches = view.findViewById(R.id.settings_swatches);
        swatchPrimary = view.findViewById(R.id.settings_swatch_primary);
        swatchSecondary = view.findViewById(R.id.settings_swatch_secondary);
        swatchTertiary = view.findViewById(R.id.settings_swatch_tertiary);

        executor = Executors.newSingleThreadExecutor();

        bindMode(view);
        bindTutorial(view);
        bindDisclosures(view);
        bindTheme(view);
        bindPresets();
        bindMotion(view);
        bindAccent(view);
        bindData(view);
        bindAbout(view);

        TextView purpose = view.findViewById(R.id.text_settings_purpose);
        purpose.setText(Prefs.simpleMode(requireContext())
                ? R.string.settings_purpose_simple : R.string.settings_purpose);

        updatePolyqon();
        // Each settings block carries its own colour instead of one flat accent.
        int modeAccent = 0xFF6F8CFF;
        int appearanceAccent = 0xFFB07CFF;
        int dataAccent = 0xFF4FD8E8;
        int aboutAccent = 0xFFFFC24D;
        Ui.glowCard(view.findViewById(R.id.card_mode), modeAccent);
        Ui.glowCard(view.findViewById(R.id.card_appearance), appearanceAccent);
        Ui.glowCard(view.findViewById(R.id.card_data), dataAccent);
        Ui.glowCard(view.findViewById(R.id.card_about), aboutAccent);
        // Section colour on the headers, icons and summaries, so the page is
        // not four grey blocks.
        tintText(view, R.id.text_mode_title, modeAccent);
        tintText(view, R.id.text_mode_summary, modeAccent);
        tintImage(view, R.id.icon_appearance, appearanceAccent);
        tintText(view, R.id.text_appearance_title, appearanceAccent);
        tintText(view, R.id.text_appearance_summary, appearanceAccent);
        tintImage(view, R.id.appearance_chevron, appearanceAccent);
        tintImage(view, R.id.icon_data, dataAccent);
        tintText(view, R.id.text_data_title, dataAccent);
        tintImage(view, R.id.data_chevron, dataAccent);
        tintImage(view, R.id.icon_about, aboutAccent);
        tintText(view, R.id.text_about_title, aboutAccent);
        tintText(view, R.id.text_about_summary, aboutAccent);
    }

    private void bindMode(View view) {
        Context context = requireContext();
        boolean simple = Prefs.simpleMode(context);
        modeGroup.check(simple ? R.id.btn_mode_simple : R.id.btn_mode_advanced);
        textModeSummary.setText(simple
                ? R.string.mode_summary_simple : R.string.mode_summary_advanced);
        view.findViewById(R.id.text_advanced_hint).setVisibility(View.GONE);
        modeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            boolean nextSimple = checkedId == R.id.btn_mode_simple;
            if (nextSimple == Prefs.simpleMode(requireContext())) {
                return;
            }
            Prefs.setSimpleMode(requireContext(), nextSimple);
            Intents.toast(requireContext(), getString(nextSimple
                    ? R.string.mode_simple_on : R.string.mode_advanced_on));
            requireActivity().recreate();
        });
    }


    private void bindMotion(View view) {
        MaterialButton button = view.findViewById(R.id.btn_motion_profile);
        if (button == null) return;
        updateMotionLabel(button);
        button.setOnClickListener(v -> {
            String[] values = {"auto", "full", "balanced", "reduced"};
            String[] labels = {
                getString(R.string.settings_motion_auto),
                getString(R.string.settings_motion_full),
                getString(R.string.settings_motion_balanced),
                getString(R.string.settings_motion_reduced),
            };
            String current = Prefs.motionProfile(requireContext());
            int checked = 0;
            for (int i = 0; i < values.length; i++) if (values[i].equals(current)) checked = i;
            new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_motion)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    Prefs.setMotionProfile(requireContext(), values[which]);
                    dialog.dismiss();
                    updateMotionLabel(button);
                    requireActivity().recreate();
                })
                .show();
        });
    }

    private void updateMotionLabel(MaterialButton button) {
        String value = Prefs.motionProfile(requireContext());
        String label;
        switch (value) {
            case "full": label = getString(R.string.settings_motion_full); break;
            case "balanced": label = getString(R.string.settings_motion_balanced); break;
            case "reduced": label = getString(R.string.settings_motion_reduced); break;
            default: label = getString(R.string.settings_motion_auto); break;
        }
        button.setText(getString(R.string.settings_motion_value,
                getString(R.string.settings_motion), label));
    }

    private void bindAccent(View view) {
        MaterialButton button = view.findViewById(R.id.btn_accent_scheme);
        if (button != null) {
            updateAccentLabel(button);
            button.setOnClickListener(v -> {
                String[] ids = ThemeAccent.ids();
                String[] values = new String[ids.length + 1];
                String[] labels = new String[ids.length + 1];
                values[0] = "preset";
                labels[0] = getString(R.string.accent_preset);
                for (int i = 0; i < ids.length; i++) {
                    values[i + 1] = ids[i];
                    labels[i + 1] = getString(ThemeAccent.labelRes(ids[i]));
                }
                String current = Prefs.accentScheme(requireContext());
                int checked = 0;
                for (int i = 0; i < values.length; i++) {
                    if (values[i].equals(current)) {
                        checked = i;
                        break;
                    }
                }
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.accent_scheme_label)
                        .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                            Prefs.setAccentScheme(requireContext(), values[which]);
                            dialog.dismiss();
                            updateAccentLabel(button);
                            applyAccentToActivity();
                        })
                        .show();
            });
        }

        com.google.android.material.materialswitch.MaterialSwitch glowSweep =
                view.findViewById(R.id.switch_glow_sweep);
        if (glowSweep != null) {
            glowSweep.setChecked(Prefs.glowSweep(requireContext()));
            glowSweep.setOnCheckedChangeListener((sw, checked) -> {
                Prefs.setGlowSweep(requireContext(), checked);
                applyAccentToActivity();
            });
        }
    }

    private void updateAccentLabel(MaterialButton button) {
        String id = Prefs.accentScheme(requireContext());
        String label = "preset".equals(id)
                ? getString(R.string.accent_preset)
                : getString(ThemeAccent.labelRes(id));
        button.setText(getString(R.string.accent_scheme_value,
                getString(R.string.accent_scheme_label), label));
    }
    private void bindTutorial(View view) {
        view.findViewById(R.id.row_show_tutorial)
                .setOnClickListener(v -> Tutorial.show(requireContext()));
        view.findViewById(R.id.row_reset_tutorial).setOnClickListener(v -> {
            Prefs.resetTutorial(requireContext());
            Intents.toast(requireContext(), getString(R.string.tutorial_reset_toast));
            Tutorial.show(requireContext());
        });
    }

    private void bindDisclosures(View view) {
        boolean advanced = !Prefs.simpleMode(requireContext());

        View appearanceToggle = view.findViewById(R.id.appearance_toggle);
        View appearanceBody = view.findViewById(R.id.appearance_body);
        // Theme is a family essential, not an advanced-only control.
        com.google.android.material.button.MaterialButtonToggleGroup iconGroup =
                view.findViewById(R.id.icon_group);
        String look = com.unbolt.hub.AppIconSwitcher.current(requireContext());
        int checked = R.id.btn_icon_original;
        if ("mint".equals(look)) checked = R.id.btn_icon_mint;
        else if ("lava".equals(look)) checked = R.id.btn_icon_lava;
        else if ("mono".equals(look)) checked = R.id.btn_icon_mono;
        iconGroup.check(checked);
        iconGroup.addOnButtonCheckedListener((group, id, on) -> {
            if (!on) return;
            String v = "original";
            if (id == R.id.btn_icon_mint) v = "mint";
            else if (id == R.id.btn_icon_lava) v = "lava";
            else if (id == R.id.btn_icon_mono) v = "mono";
            com.unbolt.hub.AppIconSwitcher.apply(requireContext(), v);
        });

        boolean appearanceOpen = Prefs.accordionOpen(requireContext(), KEY_APPEARANCE_OPEN, false);
        Ui.disclosure(appearanceToggle, appearanceBody,
                view.findViewById(R.id.appearance_chevron), appearanceOpen,
                open -> Prefs.setAccordionOpen(requireContext(), KEY_APPEARANCE_OPEN, open));

        View dataToggle = view.findViewById(R.id.data_toggle);
        View dataBody = view.findViewById(R.id.data_body);
        boolean dataOpen = advanced
                && Prefs.accordionOpen(requireContext(), KEY_DATA_OPEN, false);
        Ui.disclosure(dataToggle, dataBody,
                view.findViewById(R.id.data_chevron), dataOpen,
                open -> Prefs.setAccordionOpen(requireContext(), KEY_DATA_OPEN, open));

        View aboutToggle = view.findViewById(R.id.about_toggle);
        View aboutBody = view.findViewById(R.id.about_body);
        boolean aboutOpen = Prefs.accordionOpen(requireContext(), KEY_ABOUT_OPEN, false);
        Ui.disclosure(aboutToggle, aboutBody,
                view.findViewById(R.id.about_chevron), aboutOpen,
                open -> Prefs.setAccordionOpen(requireContext(), KEY_ABOUT_OPEN, open));

        view.findViewById(R.id.card_appearance).setVisibility(View.VISIBLE);
        // In Simple the copy/share/clear rows live on Home and Activity; the
        // whole card is advanced-only so the first view stays three cards.
        view.findViewById(R.id.card_data).setVisibility(advanced ? View.VISIBLE : View.GONE);
    }

    private void bindTheme(View view) {
        Context context = requireContext();
        themeGroup.check(themeButton(Prefs.themeMode(context)));
        themeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            int mode = Prefs.THEME_SYSTEM;
            if (checkedId == R.id.btn_theme_light) {
                mode = Prefs.THEME_LIGHT;
            } else if (checkedId == R.id.btn_theme_dark) {
                mode = Prefs.THEME_DARK;
            }
            if (mode != Prefs.themeMode(requireContext())) {
                Prefs.setThemeMode(requireContext(), mode);
                HubApp.applyTheme(requireContext());
            }
        });

        boolean dynamicAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        switchDynamic.setChecked(Prefs.dynamicColor(context));
        switchDynamic.setEnabled(dynamicAvailable);
        if (!dynamicAvailable) {
            textDynamicDesc.setText(R.string.settings_dynamic_unavailable);
        }
        switchDynamic.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setDynamicColor(requireContext(), checked);
            Intents.toast(requireContext(), getString(checked
                    ? R.string.settings_dynamic_on : R.string.settings_dynamic_off));
            requireActivity().recreate();
        });

        switchPolyqon.setChecked(Prefs.polyqonSync(context));
        switchPolyqon.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setPolyqonSync(requireContext(), checked);
            updatePolyqon();
            applyAccentToActivity();
            Intents.toast(requireContext(), getString(checked
                    ? R.string.settings_sync_on : R.string.settings_sync_off));
            ActivityLog.add(requireContext(), "theme",
                    checked ? "PolyQon sync enabled" : "PolyQon sync disabled", "PolyQon");
        });

        MaterialButton refreshPalette = view.findViewById(R.id.btn_refresh_palette);
        refreshPalette.setOnClickListener(v -> {
            ThemeSync.Palette palette = ThemeSync.read(requireContext());
            if (palette == null) {
                Intents.toast(requireContext(), getString(R.string.settings_palette_missing));
            } else {
                updatePolyqon();
                applyAccentToActivity();
                Intents.toast(requireContext(), getString(R.string.settings_palette_refreshed));
                ActivityLog.add(requireContext(), "theme", "Refreshed PolyQon palette",
                        palette.iconShape == null ? "PolyQon" : palette.iconShape);
            }
        });
    }

    /**
     * Six preset chips in two rows of three. A single scrolling row clipped the
     * fourth chip mid-word at 360 dp, which read as broken layout.
     */
    private void bindPresets() {
        Context context = requireContext();
        LayoutInflater inflater = LayoutInflater.from(context);
        String selected = Prefs.preset(context);
        int gap = Math.round(6 * getResources().getDisplayMetrics().density);
        presetGroup.removeAllViews();
        presetGroup2.removeAllViews();
        presetGroup3.removeAllViews();
        int index = 0;
        for (ThemePreset preset : ThemePreset.all()) {
            MaterialButtonToggleGroup row = index < 3 ? presetGroup
                    : (index < 6 ? presetGroup2 : presetGroup3);
            MaterialButton chip = (MaterialButton) inflater.inflate(
                    R.layout.view_preset_chip, row, false);
            chip.setId(View.generateViewId());
            chip.setText(preset.nameRes);
            chip.setTag(preset.id);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMarginEnd(index % 3 == 2 ? 0 : gap);
            row.addView(chip, lp);
            if (preset.id.equals(selected)) {
                row.check(chip.getId());
            }
            index++;
        }
        textPresetSummary.setText(getString(R.string.settings_preset_current,
                getString(ThemePreset.current(context).nameRes)));
        stylePresetChips();
        MaterialButtonToggleGroup.OnButtonCheckedListener listener =
                (group, checkedId, isChecked) -> {
                    if (!isChecked || !isAdded()) {
                        return;
                    }
                    View chip = group.findViewById(checkedId);
                    Object tag = chip == null ? null : chip.getTag();
                    if (!(tag instanceof String)) {
                        return;
                    }
                    // The two rows are separate groups; clear the other row so
                    // exactly one preset ever reads as selected.
                    MaterialButtonToggleGroup[] rows = {presetGroup, presetGroup2, presetGroup3};
                    for (MaterialButtonToggleGroup other : rows) {
                        if (other != group) {
                            other.clearChecked();
                        }
                    }
                    ThemePreset picked = ThemePreset.byId((String) tag);
                    if (picked.id.equals(Prefs.preset(requireContext()))) {
                        stylePresetChips();
                        return;
                    }
                    Prefs.setPreset(requireContext(), picked.id);
                    textPresetSummary.setText(getString(R.string.settings_preset_current,
                            getString(picked.nameRes)));
                    Intents.toast(requireContext(), getString(R.string.settings_preset_applied,
                            getString(picked.nameRes)));
                    ActivityLog.add(requireContext(), "theme", "Preset " + picked.id, "Unbolt");
                    requireActivity().recreate();
                };
        presetGroup.addOnButtonCheckedListener(listener);
        presetGroup2.addOnButtonCheckedListener(listener);
        presetGroup3.addOnButtonCheckedListener(listener);
        bindCornerSlider(presetGroup3.getRootView());
    }

    /**
     * Corner radius is stored per preset: the slider reads the shape of the
     * theme you are looking at and writes straight back to it.
     */
    private void bindCornerSlider(View view) {
        if (view == null) {
            return;
        }
        Slider slider = view.findViewById(R.id.slider_corner);
        TextView label = view.findViewById(R.id.text_corner_label);
        if (slider == null) {
            return;
        }
        Context context = requireContext();
        float scale = Prefs.cornerScale(context, Prefs.preset(context));
        slider.setValue(Math.max(0.6f, Math.min(1.6f, scale)));
        updateCornerLabel(label, scale);
        if (slider.getTag() == null) {
            slider.setTag(Boolean.TRUE);
            slider.addOnChangeListener((s, value, fromUser) -> {
                if (!fromUser) {
                    return;
                }
                Context c = requireContext();
                Prefs.setCornerScale(c, Prefs.preset(c), value);
                updateCornerLabel(label, value);
                ThemePreset.applyCardRadii(view.getRootView());
            });
        }
    }

    private void updateCornerLabel(TextView label, float scale) {
        if (label == null) {
            return;
        }
        int dp = Math.round(ThemePreset.current(requireContext()).cornerDp * scale);
        label.setText(getString(R.string.settings_corner_value,
                getString(R.string.settings_corner), dp));
    }

    /** Fills the selected chip with its own primary, others with their surface. */
    private void stylePresetChips() {
        Context context = requireContext();
        String selected = Prefs.preset(context);
        float density = getResources().getDisplayMetrics().density;
        stylePresetRow(presetGroup, selected, density);
        stylePresetRow(presetGroup2, selected, density);
        stylePresetRow(presetGroup3, selected, density);
    }

    private void stylePresetRow(MaterialButtonToggleGroup row, String selected, float density) {
        Context context = requireContext();
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (!(child instanceof MaterialButton)) {
                continue;
            }
            MaterialButton chip = (MaterialButton) child;
            Object tag = chip.getTag();
            if (!(tag instanceof String)) {
                continue;
            }
            ThemePreset preset = ThemePreset.byId((String) tag);
            boolean checked = preset.id.equals(selected);
            int accent = Ui.primary(context);
            int surface = MaterialColors.getColor(chip,
                    com.google.android.material.R.attr.colorSurfaceVariant, 0);
            int onSurface = MaterialColors.getColor(chip,
                    com.google.android.material.R.attr.colorOnSurface, 0);
            int outline = MaterialColors.getColor(chip,
                    com.google.android.material.R.attr.colorOutline, 0);
            chip.setTextColor(checked ? 0xFFFFFFFF : onSurface);
            chip.setBackgroundTintList(ColorStateList.valueOf(checked ? accent : surface));
            chip.setStrokeColor(ColorStateList.valueOf(checked ? accent : outline));
            chip.setStrokeWidth(Math.round((checked ? 0f : 1f) * density));
        }
    }

    private void bindData(View view) {
        view.findViewById(R.id.row_copy).setOnClickListener(v -> copyDeviceInfo(false));
        view.findViewById(R.id.row_share).setOnClickListener(v -> copyDeviceInfo(true));
        view.findViewById(R.id.row_clear).setOnClickListener(v -> confirmClear());
    }

    private void bindAbout(View view) {
        TextView version = view.findViewById(R.id.text_version);
        version.setText(getString(R.string.settings_version,
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        TextView packageName = view.findViewById(R.id.text_package);
        packageName.setText(getString(R.string.settings_package, BuildConfig.APPLICATION_ID));
        TextView aboutSummary = view.findViewById(R.id.text_about_summary);
        aboutSummary.setText(getString(R.string.settings_about_summary, BuildConfig.VERSION_NAME));

        MaterialButton website = view.findViewById(R.id.btn_website);
        website.setOnClickListener(v -> Intents.openUrl(requireContext(), BuildConfig.SITE_BASE));
        MaterialButton downloads = view.findViewById(R.id.btn_downloads);
        downloads.setOnClickListener(v -> Intents.openUrl(requireContext(),
                BuildConfig.SITE_BASE + "/downloads/"));
        MaterialButton licence = view.findViewById(R.id.btn_licence);
        licence.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_licence)
                .setMessage(R.string.settings_licence_body)
                .setPositiveButton(android.R.string.ok, null)
                .show());
    }

    @Override
    public void onShown() {
        if (isAdded()) {
            updatePolyqon();
        }
    }

    private void updatePolyqon() {
        if (!isAdded() || textPolyqonStatus == null) {
            return;
        }
        Context context = requireContext();
        if (!Prefs.polyqonSync(context)) {
            textPolyqonStatus.setText(R.string.settings_polyqon_status_off);
            textAppearanceSummary.setText(R.string.settings_appearance_summary_off);
            swatches.setVisibility(View.GONE);
            return;
        }
        ThemeSync.Palette palette = ThemeSync.read(context);
        if (palette == null) {
            textPolyqonStatus.setText(R.string.settings_polyqon_status_missing);
            textAppearanceSummary.setText(R.string.settings_appearance_summary_missing);
            swatches.setVisibility(View.GONE);
            return;
        }
        textPolyqonStatus.setText(getString(R.string.settings_polyqon_status_on,
                Formatters.relative(palette.updatedAt, System.currentTimeMillis())));
        textAppearanceSummary.setText(R.string.settings_appearance_summary_on);
        swatches.setVisibility(View.VISIBLE);
        tint(swatchPrimary, palette.primary);
        tint(swatchSecondary, palette.secondary);
        tint(swatchTertiary, palette.tertiary);
    }

    private void applyAccentToActivity() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).applyAccent();
        }
    }

    private void copyDeviceInfo(boolean share) {
        if (executor == null || executor.isShutdown()) {
            return;
        }
        final Context appContext = requireContext().getApplicationContext();
        try {
            executor.execute(() -> {
                try {
                    DeviceInfo info = DeviceInfo.collect(appContext);
                    handler.post(() -> {
                        if (!isAdded()) {
                            return;
                        }
                        if (share) {
                            Intents.share(requireContext(), "Unbolt Hub device report", info.summary());
                            ActivityLog.add(requireContext(), "share", "Shared device report", info.model);
                        } else {
                            Intents.copy(requireContext(), "Unbolt Hub device info", info.summary());
                            ActivityLog.add(requireContext(), "copy", "Copied device info", info.model);
                        }
                    });
                } catch (Throwable error) {
                    handler.post(() -> {
                        if (isAdded()) {
                            Intents.toast(requireContext(), getString(R.string.home_error_title));
                        }
                    });
                }
            });
        } catch (Throwable ignored) {
            // Executor raced with onDestroyView.
        }
    }

    private void confirmClear() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.activity_clear_confirm)
                .setMessage(R.string.activity_clear_body)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.action_clear, (dialog, which) -> {
                    ActivityLog.clear(requireContext());
                    Intents.toast(requireContext(), getString(R.string.activity_cleared));
                })
                .show();
    }

    private static void tintText(View root, int id, int colour) {
        View view = root.findViewById(id);
        if (view instanceof TextView) {
            ((TextView) view).setTextColor(colour);
        }
    }

    private static void tintImage(View root, int id, int colour) {
        View view = root.findViewById(id);
        if (view instanceof ImageView) {
            ((ImageView) view).setImageTintList(ColorStateList.valueOf(colour));
        }
    }

    /** Background tint for the solid PolyQon swatches. */
    private static void tint(View view, int colour) {
        ViewCompat.setBackgroundTintList(view, ColorStateList.valueOf(colour));
    }

    private static int themeButton(int mode) {
        if (mode == Prefs.THEME_LIGHT) {
            return R.id.btn_theme_light;
        }
        if (mode == Prefs.THEME_DARK) {
            return R.id.btn_theme_dark;
        }
        return R.id.btn_theme_system;
    }

    @Override
    public void onDestroyView() {
        if (executor != null) {
            executor.shutdownNow();
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroyView();
    }
}
