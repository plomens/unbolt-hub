// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.fragment.app.Fragment;

import com.google.android.material.color.MaterialColors;
import com.unbolt.hub.BuildConfig;
import com.unbolt.hub.MainActivity;
import com.unbolt.hub.R;
import com.unbolt.hub.core.Prefs;

/**
 * The fifth destination: a short list for Activity, Settings, help and an
 * Advanced disclosure for the site and search. Nothing here is a second
 * screen except Activity and Settings, which keep the back arrow.
 */
public class MoreFragment extends Fragment implements Refreshable {

    private static final String KEY_ADVANCED_OPEN = "more_advanced";
    private static final int REQ_PACK = 4201;

    private boolean entrancePlayed;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_more, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        LinearLayout primaryRows = view.findViewById(R.id.more_primary_rows);

        // Appearance moved to its own dock tab, so More no longer
        // repeats it. Activity/Settings/Tutorial stay out for the same reason.

        int pad = Math.round(getResources().getDisplayMetrics().density * 18);
        // Top of More: the read-only Samsung BL checker (toolsfv / CVE-2026-25302).
        LinearLayout blRows = view.findViewById(R.id.more_blcheck_rows);
        if (blRows != null) {
            addRow(blRows, R.drawable.ic_shield, R.string.more_blcheck_title,
                    R.string.more_blcheck_desc,
                    () -> show(MainActivity.SCREEN_BLCHECK));
        }
        // One haptics card, identical in every app (HapticsCardView), on its own
        // slot above the primary card so it is the same standalone card Home,
        // Unpaq and Manager show.
        android.widget.LinearLayout hapticsSlot = view.findViewById(R.id.more_haptics_slot);
        hapticsSlot.addView(new com.unbolt.hub.ui.HapticsCardView(requireContext()),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

        // Developer mode: the family's single switch for the pack ("Unpaq") system.
        // Every host reads the same file flag (design/devmode.on) — Hub, Home, Manager,
        // Dev and PolyQon — so one switch per app, and packs still come from Unpaq.
        LinearLayout devCard = new LinearLayout(requireContext());
        devCard.setOrientation(LinearLayout.VERTICAL);

        View devRow = LayoutInflater.from(requireContext())
                .inflate(R.layout.item_more_row, devCard, false);
        ((TextView) devRow.findViewById(R.id.more_row_title))
                .setText(R.string.more_dev_mode_title);
        ((TextView) devRow.findViewById(R.id.more_row_desc))
                .setText(R.string.more_dev_mode_desc);
        ((android.widget.ImageView) devRow.findViewById(R.id.more_row_icon))
                .setImageResource(R.drawable.ic_tools);

        final com.unbolt.hub.DesignPackBridge bridge =
                new com.unbolt.hub.DesignPackBridge(requireContext());
        com.google.android.material.materialswitch.MaterialSwitch devSwitch =
                new com.google.android.material.materialswitch.MaterialSwitch(requireContext());
        devSwitch.setChecked(bridge.devMode());
        ((android.view.ViewGroup) devRow).removeViewAt(
                ((android.view.ViewGroup) devRow).getChildCount() - 1);
        ((android.view.ViewGroup) devRow).addView(devSwitch);
        devRow.setOnClickListener(v -> devSwitch.toggle());
        devCard.addView(devRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // The import entry only exists while the switch is on.
        final com.google.android.material.button.MaterialButton importPack =
                new com.google.android.material.button.MaterialButton(requireContext());
        importPack.setText(R.string.more_dev_import);
        LinearLayout.LayoutParams importLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        importLp.setMarginStart(pad);
        importLp.bottomMargin = pad;
        importPack.setVisibility(bridge.devMode() ? View.VISIBLE : View.GONE);
        importPack.setOnClickListener(v -> {
            android.content.Intent pick = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            startActivityForResult(pick, REQ_PACK);
        });
        devCard.addView(importPack, importLp);

        devSwitch.setOnCheckedChangeListener((button, on) -> {
            bridge.setDevMode(on);
            importPack.setVisibility(on ? View.VISIBLE : View.GONE);
            com.unbolt.hub.Haptics.click(button);
            android.widget.Toast.makeText(requireContext(),
                    on ? R.string.more_dev_on : R.string.more_dev_off,
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        primaryRows.addView(devCard);
        // These are plain views, not MaterialCardViews, so springCards() skips
        // them: give them the same press spring by hand.
        Motion.springPress(devRow);
        Motion.springPress(importPack);

        // The same installed-suite matrix the studio shows, reduced to one honest line.
        StringBuilder suite = new StringBuilder("Installed suite: ");
        String[][] family = {
                {"Hub", "com.unbolt.hub"},
                {"PolyQon", "com.polyqon.app"},
                {"Manager", "com.unbolt.manager"},
                {"Home", "com.unbolt.home"},
        };
        for (int i = 0; i < family.length; i++) {
            if (i > 0) suite.append(" · ");
            try {
                suite.append(family[i][0]).append(' ')
                        .append(requireContext().getPackageManager()
                                .getPackageInfo(family[i][1], 0).versionName);
            } catch (Exception e) {
                suite.append(family[i][0]).append(" —");
            }
        }
        TextView installedLine = new TextView(requireContext());
        installedLine.setText(suite.toString());
        installedLine.setTextAppearance(android.R.style.TextAppearance_Small);
        int suitePad = Math.round(getResources().getDisplayMetrics().density * 18);
        installedLine.setPadding(suitePad, 0, suitePad, 0);
        // Footer, not a header: it describes what is installed, not what this page is.
        LinearLayout moreContent = view.findViewById(R.id.more_content);
        installedLine.setGravity(android.view.Gravity.CENTER);
        installedLine.setPadding(suitePad, Math.round(getResources().getDisplayMetrics().density * 6),
                suitePad, Math.round(getResources().getDisplayMetrics().density * 12));
        moreContent.addView(installedLine);

        // Info card: what this build is, and the two doors out of it.
        LinearLayout infoRows = view.findViewById(R.id.more_info_rows);
        if (infoRows != null) {
            addRow(infoRows, R.drawable.ic_info, 0, 0, null,
                    getString(R.string.more_version, BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE),
                    getString(R.string.more_info_desc));
            addRow(infoRows, R.drawable.ic_home, R.string.more_info_website,
                    R.string.more_info_website_desc,
                    () -> openUrl("https://www.getyahrootback.com/"), null, null);
            addRow(infoRows, R.drawable.ic_share, R.string.more_info_source,
                    R.string.more_info_source_desc,
                    () -> openUrl("https://codeberg.org/getbacktoyahroots"), null, null);
        }
        Ui.glowCards(view);
        Motion.springCards(view.findViewById(R.id.more_content));
    }

    @Override
    public void onShown() {
        if (isAdded()) {
            View current = getView();
            if (current != null) {
                Motion.springCards(current.findViewById(R.id.more_content));
            }
            playEntrance();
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
        ViewGroup content = view.findViewById(R.id.more_content);
        if (content == null) {
            return;
        }
        entrancePlayed = true;
        Motion.staggerGroup(content, content.getChildCount() > 0 ? content.getChildAt(0) : null);
    }

    private void show(int tab) {
        if (requireActivity() instanceof MainActivity) {
            ((MainActivity) requireActivity()).showTab(tab);
        }
    }

    private int rowCount;

    private void openUrl(String url) {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException ignored) {
            // No browser installed: the row simply does nothing.
        }
    }

    private void addRow(LinearLayout container, @DrawableRes int icon,
                        @StringRes int title, @StringRes int description, Runnable action) {
        addRow(container, icon, title, description, action, null, null);
    }

    /** A row with a literal title/description override (the info header). */
    private void addRow(LinearLayout container, @DrawableRes int icon,
                        @StringRes int title, @StringRes int description, Runnable action,
                        String titleText, String descText) {
        if (container.getChildCount() > 0) {
            View divider = new View(requireContext());
            divider.setBackgroundColor(MaterialColors.getColor(container,
                    com.google.android.material.R.attr.colorOutlineVariant, 0xFF24304C));
            container.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.max(1, Math.round(getResources().getDisplayMetrics().density))));
        }
        View row = LayoutInflater.from(requireContext())
                .inflate(R.layout.item_more_row, container, false);
        int accent = Ui.moreRowAccent(rowCount++);
        ImageView rowIcon = row.findViewById(R.id.more_row_icon);
        rowIcon.setImageResource(icon);
        rowIcon.setImageTintList(android.content.res.ColorStateList.valueOf(accent));
        ((TextView) row.findViewById(R.id.more_row_title))
                .setText(titleText != null ? titleText : getString(title));
        ((TextView) row.findViewById(R.id.more_row_desc))
                .setText(descText != null ? descText : getString(description));
        if (action != null) {
            row.setOnClickListener(v -> {
                com.unbolt.hub.Haptics.click(v);
                action.run();
            });
        }
        container.addView(row);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PACK || resultCode != android.app.Activity.RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        // Hand the picked file to the importer the family already uses, so a pack
        // installed from More is validated exactly like one shared from Unpaq.
        android.content.Intent open = new android.content.Intent(
                requireContext(), com.unbolt.hub.PackImportActivity.class);
        open.setAction(android.content.Intent.ACTION_VIEW);
        open.setData(data.getData());
        open.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(open);
    }
}
