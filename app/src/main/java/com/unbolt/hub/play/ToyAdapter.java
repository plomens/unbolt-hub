// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.unbolt.hub.R;
import com.unbolt.hub.ui.Motion;
import com.unbolt.hub.ui.Ui;

import java.util.ArrayList;
import java.util.List;

/** Header plus the toy grid. Kept small: no nested scrolling, no extra adapters. */
public class ToyAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** Family accent order used by the dock and the desktop tiles: every toy
     *  gets its own colour instead of one flat theme primary. */
    private static final int[] ACCENTS = {
            R.color.uf_accent, R.color.uf_purple, R.color.uf_cyan,
            R.color.uf_green, R.color.uf_gold
    };


    public interface Listener {
        void onToy(Toy toy);
    }

    private static final int TYPE_HEADER = 0;
    private static final int TYPE_TOY = 1;

    /** Partial-update token: only the score line changed, not the whole card. */
    private static final Object PAYLOAD_STATS = new Object();

    private final List<Toy> toys = new ArrayList<>();
    private final String sensorSummary;
    private final Listener listener;
    /**
     * Hardware probes (camera characteristics in particular) are binder calls.
     * They used to run on every bind, so every resume and every rebind of the
     * grid paid for them again. They are resolved once per adapter now.
     */
    private final java.util.Map<String, Boolean> availability = new java.util.HashMap<>();

    public ToyAdapter(String sensorSummary, Listener listener) {
        this.sensorSummary = sensorSummary;
        this.listener = listener;
    }

    public void submit(List<Toy> next) {
        toys.clear();
        toys.addAll(next);
        availability.clear();
        notifyDataSetChanged();
    }

    /** Cheap refresh for onResume: rebinds the score line only. */
    public void refreshStats() {
        if (!toys.isEmpty()) {
            notifyItemRangeChanged(1, toys.size(), PAYLOAD_STATS);
        }
    }

    private boolean isAvailable(Context context, Toy toy) {
        Boolean cached = availability.get(toy.id);
        if (cached == null) {
            cached = Toy.available(context, toy.id);
            availability.put(toy.id, cached);
        }
        return cached;
    }

    /** Single source of truth for the hardware probe, shared with the activity. */
    public boolean isToyAvailable(Context context, Toy toy) {
        return isAvailable(context, toy);
    }

    @Override
    public int getItemViewType(int position) {
        return position == 0 ? TYPE_HEADER : TYPE_TOY;
    }

    @Override
    public int getItemCount() {
        return toys.size() + 1;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_HEADER) {
            return new HeaderHolder(
                    inflater.inflate(R.layout.item_playground_header, parent, false));
        }
        ToyHolder holder = new ToyHolder(inflater.inflate(R.layout.item_toy, parent, false));
        // The accent rim never changes for a given card, so it is applied once
        // per holder instead of on every bind.
        Ui.glowCard(Ui.cardOf(holder.itemView));
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position,
                                 @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_STATS)
                && holder instanceof ToyHolder && position > 0 && position <= toys.size()) {
            bindStats((ToyHolder) holder, toys.get(position - 1));
            return;
        }
        onBindViewHolder(holder, position);
    }


    /** Colour at {@code index} of {@code total}: one spectrum for the whole app. */
    private static int spectrumAt(android.content.Context context, int index, int total) {
        return Ui.familyAccent(context, index, total);
    }

    private void bindStats(ToyHolder toyHolder, Toy toy) {
        Context context = toyHolder.itemView.getContext();
        if (isAvailable(context, toy)) {
            toyHolder.stat.setVisibility(View.VISIBLE);
            toyHolder.stat.setText(ToyStats.line(context, toy));
        } else {
            toyHolder.stat.setVisibility(View.GONE);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof HeaderHolder) {
            ((HeaderHolder) holder).sensorCount.setText(sensorSummary);
            return;
        }
        Toy toy = toys.get(position - 1);
        ToyHolder toyHolder = (ToyHolder) holder;
        Context context = toyHolder.itemView.getContext();
        boolean available = isAvailable(context, toy);
        toyHolder.name.setText(toy.name);
        toyHolder.tagline.setText(toy.tagline);
        // One gradient down the whole list: each card takes the
        // colour at its own position along the family spectrum, like PolyQon's grid.
        int accent = spectrumAt(context, position - 1, Math.max(1, getItemCount() - 1));
        Ui.glowCard(Ui.cardOf(toyHolder.itemView), accent);
        toyHolder.icon.setImageResource(toy.icon);
        toyHolder.icon.setColorFilter(accent);
        ViewCompat.setBackgroundTintList(toyHolder.iconBackground,
                ColorStateList.valueOf(Ui.withAlpha(accent, 0x33)));
        if (available) {
            Ui.chip(toyHolder.sensor, accent, Ui.withAlpha(accent, 0x26));
            toyHolder.sensor.setText(toy.sensor);
        } else {
            int muted = Ui.surfaceVariant(toyHolder.itemView);
            Ui.chip(toyHolder.sensor, muted, Ui.withAlpha(muted, 0x14));
            toyHolder.sensor.setText(Toy.unavailableLabel(toy.id));
        }
        toyHolder.icon.setAlpha(available ? 1f : 0.5f);
        bindStats(toyHolder, toy);
        String desc = toy.name + ". " + toy.tagline + " "
                + toy.sensor + (available ? "" : ". " + context.getString(R.string.playground_unavailable));
        toyHolder.itemView.setContentDescription(desc);
        // The clickable view is the GlowCard; a clickable child consumes taps, so
        // the listener goes on the card itself (same contract as ToolAdapter).
        View card = Ui.cardOf(toyHolder.itemView);
        card.setContentDescription(desc);
        card.setOnClickListener(v -> listener.onToy(toy));
        Motion.springPress(card);
    }

    static class HeaderHolder extends RecyclerView.ViewHolder {
        final TextView sensorCount;

        HeaderHolder(@NonNull View itemView) {
            super(itemView);
            sensorCount = itemView.findViewById(R.id.playground_sensor_count);
        }
    }

    static class ToyHolder extends RecyclerView.ViewHolder {
        final View iconBackground;
        final ImageView icon;
        final TextView name;
        final TextView tagline;
        final TextView sensor;
        final TextView stat;

        ToyHolder(@NonNull View itemView) {
            super(itemView);
            iconBackground = itemView.findViewById(R.id.toy_icon_bg);
            icon = itemView.findViewById(R.id.toy_icon);
            name = itemView.findViewById(R.id.toy_name);
            tagline = itemView.findViewById(R.id.toy_tagline);
            sensor = itemView.findViewById(R.id.toy_sensor);
            stat = itemView.findViewById(R.id.toy_stat);
        }
    }
}
