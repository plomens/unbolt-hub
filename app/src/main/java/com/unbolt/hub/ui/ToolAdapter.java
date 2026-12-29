// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.unbolt.hub.R;
import com.unbolt.hub.core.AppRequirements;
import com.unbolt.hub.core.SuiteSync;
import com.unbolt.hub.core.ToolRegistry;
import com.unbolt.hub.core.UpdateRepository;
import com.unbolt.hub.core.Version;

import java.util.ArrayList;
import java.util.List;
import java.util.ArrayList;

/**
 * Tool rows. One primary action per row (tap the row); the secondary action
 * (app info, link, lab) is behind a long-press menu so the list stays calm.
 */
public class ToolAdapter extends RecyclerView.Adapter<ToolAdapter.Holder> {

    public interface Listener {
        void onPrimary(ToolRegistry.Tool tool, ToolRegistry.State state);

        void onSecondary(ToolRegistry.Tool tool, ToolRegistry.State state);

        /** The visible "Open" chip: launch the app that is already installed. */
        void onOpen(ToolRegistry.Tool tool, ToolRegistry.State state);

        /** A sync problem's fix action; the fragment decides where it goes. */
        void onFix(ToolRegistry.Tool tool, ToolRegistry.State state, SuiteSync.Report report);

        /** A requirement chip was tapped: open the system screen that grants it. */
        void onRequirement(ToolRegistry.Tool tool, AppRequirements.Req req);

        /** The Update button on a card was tapped: download, verify and install. */
        void onUpdate(ToolRegistry.Tool tool, UpdateRepository.ToolUpdate published,
                      String installed);
    }

    private final List<Item> items = new ArrayList<>();
    /** The tool whose APK is installing right now, and what stage it is at. */
    private String busyId;
    private String busyStage;
    private final Listener listener;

    public ToolAdapter(Listener listener) {
        this.listener = listener;
    }

    /** Show an install stage on a card's Update button (null clears it). */
    public void stage(String toolId, String text) {
        busyId = text == null ? null : toolId;
        busyStage = text;
        notifyDataSetChanged();
    }

    public void submit(List<Item> next) {
        items.clear();
        items.addAll(next);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_tool, parent, false);
        // Playground's card, exactly: the GlowCard paints its own bloom, so no
        // halo wrapper sits between the row and the list.
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Item item = items.get(position);
        Context context = holder.itemView.getContext();
        ToolRegistry.Tool tool = item.tool;
        holder.itemView.setAlpha(1f);
        holder.itemView.setTranslationY(0f);

        holder.name.setText(tool.name);
        holder.tagline.setText(tool.tagline);

        // Same accent source as Playground: the card's position along the
        // family spectrum, not a per-product constant.
        int accent = Ui.familyAccent(context, position, Math.max(1, getItemCount()));
        Ui.badge(holder.badge, accent, Ui.firstLetter(tool.name));
        holder.badge.setTextColor(accent);
        holder.badge.setBackgroundTintList(
                ColorStateList.valueOf(Ui.withAlpha(accent, 0x33)));

        String chipText;
        if (ToolRegistry.KIND_DESKTOP.equals(tool.kind)) {
            chipText = context.getString(R.string.tools_desktop);
        } else if (item.state.installed) {
            chipText = item.state.version == null
                    ? context.getString(R.string.tools_installed_plain)
                    : context.getString(R.string.tools_installed, item.state.version);
        } else {
            chipText = context.getString(R.string.tools_not_installed);
        }
        holder.state.setText(chipText);
        Ui.caption(holder.state);
        holder.state.setTextColor(accent);

        // Update state on the card: the published build is newer than what is on the
        // phone. This replaced a separate Updates screen that the Toolbox linked to —
        // the same information now sits where the tool is.
        UpdateRepository.ToolUpdate published = ToolRegistry.published(context, tool);
        String latest = published == null ? null
                : (published.apkVersion == null || published.apkVersion.isEmpty()
                        ? published.version : published.apkVersion);
        // The version the card already displays: PackageManager answered it for the
        // chip, so the badge cannot disagree with the line above it. Hub reports its
        // own build, because it is the app doing the asking.
        String installedHere = "unbolt_hub".equals(tool.id)
                ? com.unbolt.hub.BuildConfig.VERSION_NAME
                : item.state.version;
        boolean hasUpdate = !com.unbolt.hub.BuildConfig.PLAY_BUILD
                && latest != null && !latest.isEmpty()
                && installedHere != null && !installedHere.isEmpty()
                && Version.compare(latest, installedHere) > 0;
        if (hasUpdate) {
            final UpdateRepository.ToolUpdate target = published;
            final String installedNow = installedHere;
            boolean working = tool.id.equals(busyId);
            holder.update.setText(working && busyStage != null && !busyStage.isEmpty()
                    ? busyStage
                    : context.getString(R.string.tool_update, latest));
            holder.update.setTextColor(0xFFFFB84D);
            holder.update.setBackgroundTintList(
                    ColorStateList.valueOf(Ui.withAlpha(0xFFFFB84D, 0x22)));
            holder.update.setEnabled(!working);
            holder.update.setAlpha(working ? 0.6f : 1f);
            holder.update.setContentDescription(tool.name + ": update to " + latest + " available");
            holder.update.setVisibility(View.VISIBLE);
            holder.update.setOnClickListener(v -> listener.onUpdate(tool, target, installedNow));
        } else {
            holder.update.setVisibility(View.GONE);
            holder.update.setOnClickListener(null);
        }

        // Sync: what the suite link actually answers, plus the permission it needs.
        SuiteSync.Report report = SuiteSync.cached(context, tool);
        bindSync(holder, context, tool, item.state, report, accent);

        bindRequirements(holder, context, tool, accent);

        String primary = ToolRegistry.primaryLabel(context, tool, item.state);
        holder.itemView.setContentDescription(tool.name + ". " + tool.tagline + ". "
                + chipText + ". " + primary);

        // The card is a GlowCard (Playground's surface); listeners go on it, which
        // is also what carries the ripple and the focus ring.
        View card = Ui.cardOf(holder.itemView);
        card.setContentDescription(holder.itemView.getContentDescription());
        card.setOnClickListener(v -> listener.onPrimary(tool, item.state));
        card.setOnLongClickListener(v -> {
            PopupMenu menu = new PopupMenu(context, v);
            menu.getMenu().add(ToolRegistry.secondaryLabel(context, tool, item.state));
            menu.setOnMenuItemClickListener(menuItem -> {
                listener.onSecondary(tool, item.state);
                return true;
            });
            menu.show();
            return true;
        });

        Motion.springPress(Ui.cardOf(holder.itemView));
        holder.chevron.setImageTintList(ColorStateList.valueOf(
                Ui.withAlpha(accent, 0xB0)));
        View toolCard = Ui.cardOf(holder.itemView);
        Ui.glowCard(toolCard, accent);
        if (toolCard instanceof GlowCard) ((GlowCard) toolCard).setIntensity(1f);

    }

    /** One chip per requirement: green when granted, amber and tappable when not. */
    private void bindRequirements(Holder holder, Context context, ToolRegistry.Tool tool, int accent) {
        holder.perms.removeAllViews();
        List<AppRequirements.Req> reqs = AppRequirements.forPackage(context, tool.packageName);
        if (reqs.isEmpty()) {
            holder.perms.setVisibility(View.GONE);
            return;
        }
        holder.perms.setVisibility(View.VISIBLE);
        float density = context.getResources().getDisplayMetrics().density;
        int padH = (int) (8 * density);
        int padV = (int) (3 * density);
        int gap = (int) (6 * density);
        for (AppRequirements.Req req : reqs) {
            TextView chip = new TextView(context);
            chip.setText((req.granted ? "\u2713 " : "! ") + req.label);
            chip.setTextSize(10.5f);
            chip.setTextColor(AppRequirements.tint(req.granted));
            chip.setBackgroundResource(R.drawable.bg_sync_pill);
            chip.setBackgroundTintList(ColorStateList.valueOf(
                    Ui.withAlpha(req.granted ? 0xFF34D399 : 0xFFFBBF24, 0x1F)));
            chip.setPadding(padH, padV, padH, padV);
            chip.setSingleLine(true);
            chip.setContentDescription(tool.name + ": " + req.label
                    + (req.granted ? " granted" : " needs attention"));
            if (!req.granted && req.fix != null) {
                chip.setOnClickListener(v -> listener.onRequirement(tool, req));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(gap);
            holder.perms.addView(chip, lp);
        }
    }

    private void bindSync(Holder holder, Context context, ToolRegistry.Tool tool,
                          ToolRegistry.State state, SuiteSync.Report report, int accent) {
        String label;
        int tint;
        if (SuiteSync.PILL_SYNCED.equals(report.pill)) {
            label = context.getString(R.string.sync_pill_synced);
            tint = 0xFF30D158;
        } else if (SuiteSync.PILL_DESKTOP.equals(report.pill)) {
            label = context.getString(R.string.sync_pill_desktop);
            tint = 0xFF8B93A7;
        } else if (SuiteSync.PILL_MISSING.equals(report.pill)) {
            label = context.getString(R.string.sync_pill_missing);
            tint = 0xFFFF5C7A;
        } else {
            label = context.getString(R.string.sync_pill_check);
            tint = 0xFFFFB84D;
        }
        holder.syncPill.setText(label);
        holder.syncPill.setTextColor(tint);
        holder.syncPill.setBackgroundTintList(ColorStateList.valueOf(Ui.withAlpha(tint, 0x22)));
        holder.syncPill.setContentDescription(tool.name + ": " + label);

        boolean hasIssue = report.issue != null && !report.issue.isEmpty();
        holder.issue.setVisibility(hasIssue ? View.VISIBLE : View.GONE);
        if (hasIssue) {
            String text = report.fix == null || report.fix.isEmpty()
                    ? report.issue : report.issue + "  ·  " + report.fix;
            holder.issue.setText(text);
            holder.issue.setTextColor(SuiteSync.PILL_MISSING.equals(report.pill)
                    ? 0xFFFF8FA3 : 0xFFFFC978);
        }

        boolean canOpen = state.installed && state.hasLauncher
                && !ToolRegistry.KIND_DESKTOP.equals(tool.kind);
        holder.open.setVisibility(canOpen ? View.VISIBLE : View.GONE);
        if (canOpen) {
            holder.open.setTextColor(accent);
            holder.open.setBackgroundTintList(ColorStateList.valueOf(Ui.withAlpha(accent, 0x22)));
            holder.open.setContentDescription(context.getString(R.string.tool_open) + " " + tool.name);
            holder.open.setOnClickListener(v -> listener.onOpen(tool, state));
        }
        if (hasIssue) {
            holder.issue.setOnClickListener(v -> listener.onFix(tool, state, report));
        }
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        holder.itemView.animate().cancel();
        Motion.resetPress(holder.itemView);
        holder.itemView.setAlpha(1f);
        holder.itemView.setTranslationY(0f);
        super.onViewRecycled(holder);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public static final class Item {
        public final ToolRegistry.Tool tool;
        public final ToolRegistry.State state;

        public Item(ToolRegistry.Tool tool, ToolRegistry.State state) {
            this.tool = tool;
            this.state = state;
        }
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView badge;
        final TextView name;
        final TextView tagline;
        final TextView state;
        final TextView syncPill;
        final com.google.android.material.button.MaterialButton update;
        final TextView issue;
        final TextView open;
        final LinearLayout perms;
        final ImageView chevron;

        Holder(@NonNull View itemView) {
            super(itemView);
            badge = itemView.findViewById(R.id.tool_badge);
            name = itemView.findViewById(R.id.tool_name);
            tagline = itemView.findViewById(R.id.tool_tagline);
            state = itemView.findViewById(R.id.tool_state);
            syncPill = itemView.findViewById(R.id.tool_sync_pill);
            update = itemView.findViewById(R.id.tool_update);
            issue = itemView.findViewById(R.id.tool_issue);
            open = itemView.findViewById(R.id.tool_open);
            perms = itemView.findViewById(R.id.tool_perms);
            chevron = itemView.findViewById(R.id.tool_chevron);
        }
    }
}
