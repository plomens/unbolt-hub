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
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.core.Formatters;

import java.util.ArrayList;
import java.util.List;

/** Recent actions, newest first. */
public class ActivityAdapter extends RecyclerView.Adapter<ActivityAdapter.Holder> {

    private final List<ActivityLog.Item> items = new ArrayList<>();

    public void submit(List<ActivityLog.Item> next) {
        items.clear();
        items.addAll(next);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_activity, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ActivityLog.Item item = items.get(position);
        holder.title.setText(item.title);
        holder.detail.setText(item.detail);
        holder.detail.setVisibility(item.detail == null || item.detail.isEmpty()
                ? View.GONE : View.VISIBLE);
        holder.time.setText(Formatters.relative(item.time, System.currentTimeMillis()));
        Ui.badge(holder.badge, colourFor(item.type), letterFor(item.type));
        Ui.glowCard(holder.itemView);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static String letterFor(String type) {
        if (type == null) {
            return "•";
        }
        switch (type) {
            case "tool":
                return "T";
            case "copy":
                return "C";
            case "share":
                return "S";
            case "update":
                return "U";
            case "link":
                return "L";
            default:
                return "•";
        }
    }

    private static int colourFor(String type) {
        if (type == null) {
            return 0xFF3787FF;
        }
        switch (type) {
            case "tool":
                return 0xFF30D158;
            case "copy":
                return 0xFF3787FF;
            case "share":
                return 0xFF8B5CF6;
            case "update":
                return 0xFFFFB84D;
            case "link":
                return 0xFF3787FF;
            default:
                return 0xFF3787FF;
        }
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView badge;
        final TextView title;
        final TextView detail;
        final TextView time;

        Holder(@NonNull View itemView) {
            super(itemView);
            badge = itemView.findViewById(R.id.activity_badge);
            title = itemView.findViewById(R.id.activity_title);
            detail = itemView.findViewById(R.id.activity_detail);
            time = itemView.findViewById(R.id.activity_time);
        }
    }
}
