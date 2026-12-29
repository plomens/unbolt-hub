// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.unbolt.hub.R;

import java.util.ArrayList;
import java.util.List;

/** Renders search results. */
public class SearchAdapter extends RecyclerView.Adapter<SearchAdapter.Holder> {

    public interface Listener {
        void onEntry(SearchEntry entry);
    }

    private final List<SearchEntry> entries = new ArrayList<>();
    private final Listener listener;

    public SearchAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<SearchEntry> next) {
        entries.clear();
        entries.addAll(next);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_search, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        SearchEntry entry = entries.get(position);
        holder.title.setText(entry.title);
        holder.subtitle.setText(entry.subtitle);
        Ui.badge(holder.badge, entry.colour, Ui.firstLetter(entry.title));
        holder.itemView.setOnClickListener(v -> listener.onEntry(entry));
        Ui.glowCard(holder.itemView);
    }

    @Override
    public int getItemCount() {
        return entries.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView badge;
        final TextView title;
        final TextView subtitle;

        Holder(@NonNull View itemView) {
            super(itemView);
            badge = itemView.findViewById(R.id.search_badge);
            title = itemView.findViewById(R.id.search_title);
            subtitle = itemView.findViewById(R.id.search_subtitle);
        }
    }
}
