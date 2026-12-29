// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.unbolt.hub.R;
import com.unbolt.hub.core.PayloadVerifier;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.core.UpdateRepository;

import java.util.ArrayList;
import java.util.List;

/** Version cards with download actions. */
public class UpdateAdapter extends RecyclerView.Adapter<UpdateAdapter.Holder> {

    public interface Listener {
        void onDownload(String url, String toolName);
    }

    private final List<Item> items = new ArrayList<>();
    private final Listener listener;

    public UpdateAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<Item> next) {
        items.clear();
        items.addAll(next);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_update, parent, false);
        return new Holder(CardHalo.wrap(view, parent.getContext()));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Item item = items.get(position);
        Context context = holder.itemView.getContext();
        UpdateRepository.ToolUpdate update = item.update;
        holder.itemView.setAlpha(1f);
        holder.itemView.setTranslationY(0f);

        holder.name.setText(update.name);
        holder.version.setText(context.getString(
                item.installedNewer ? R.string.updates_manifest : R.string.updates_latest,
                update.version));
        holder.notes.setText(update.notes);
        holder.notes.setVisibility(update.notes == null || update.notes.isEmpty()
                ? View.GONE : View.VISIBLE);

        if (item.newer) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText(R.string.updates_newer);
            int fg = Ui.primary(context);
            Ui.chip(holder.badge, fg, Ui.withAlpha(fg, 0x22));
            Motion.updateBadge(holder.badge, fg, true);
        } else if (item.installedNewer) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText(R.string.updates_local);
            int fg = Ui.secondary(holder.itemView);
            Ui.chip(holder.badge, fg, Ui.withAlpha(fg, 0x22));
            Motion.updateBadge(holder.badge, fg, false);
        } else {
            holder.badge.setVisibility(View.GONE);
            Motion.updateBadge(holder.badge, 0, false);
        }

        if (item.installed != null) {
            holder.installed.setText(context.getString(R.string.updates_installed, item.installed));
            holder.installed.setVisibility(View.VISIBLE);
        } else {
            holder.installed.setVisibility(View.GONE);
        }

        String hash = update.apkUrl != null ? update.apkSha256 : update.debSha256;
        if (hash != null && hash.length() == 64) {
            holder.hash.setVisibility(View.VISIBLE);
            holder.hash.setText(context.getString(R.string.update_hash_value,
                    hash.substring(0, 16)));
            holder.hash.setContentDescription(context.getString(R.string.update_hash_help));
            holder.hash.setOnLongClickListener(v -> {
                android.content.ClipboardManager clipboard =
                        (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("SHA-256", hash));
                android.widget.Toast.makeText(context, R.string.update_hash_copied,
                        android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
        } else {
            holder.hash.setVisibility(View.GONE);
        }

        bindDownload(holder.apk, update.apkUrl, update.name + " APK", update.apkSha256,
                update.apkSize, context);
        // The DEB is a Linux artifact; Simple keeps one download action per row.
        if (Prefs.simpleMode(context)) {
            holder.deb.setVisibility(View.GONE);
        } else {
            bindDownload(holder.deb, update.debUrl, update.name + " DEB", update.debSha256,
                    update.debSize, context);
        }
        Motion.springPress(holder.itemView);
        int accent = Ui.accentForName(context, update.name);
        if (accent == 0) {
            accent = Ui.sectionAccent(context, 3);
        }
        Ui.glowCard(Ui.cardOf(holder.itemView), accent);
        CardHalo halo = CardHalo.of(holder.itemView);
        if (halo != null) halo.setAccent(accent);
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        holder.itemView.animate().cancel();
        Motion.resetPress(holder.itemView);
        holder.itemView.setAlpha(1f);
        holder.itemView.setTranslationY(0f);
        Motion.updateBadge(holder.badge, 0, false);
        super.onViewRecycled(holder);
    }

    /**
     * A download button is only wired to the browser when the published entry
     * can actually be verified afterwards (checksum + size). When it cannot,
     * tapping shows the verifier's sentence instead of opening a link the Hub
     * would not be able to check.
     */
    private void bindDownload(MaterialButton button, String url, String label, String sha256,
                              long size, Context context) {
        if (url == null || url.isEmpty()) {
            button.setVisibility(View.GONE);
            return;
        }
        button.setVisibility(View.VISIBLE);
        PayloadVerifier.Result published = PayloadVerifier.checkPublishedEntry(label, sha256, size);
        button.setAlpha(published.ok ? 1f : 0.6f);
        button.setOnClickListener(v -> {
            if (!published.ok) {
                android.widget.Toast.makeText(context, published.message,
                        android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            listener.onDownload(url, label);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public static final class Item {
        public final UpdateRepository.ToolUpdate update;
        public final String installed;
        public final boolean newer;
        public final boolean installedNewer;

        public Item(UpdateRepository.ToolUpdate update, String installed,
                    boolean newer, boolean installedNewer) {
            this.update = update;
            this.installed = installed;
            this.newer = newer;
            this.installedNewer = installedNewer;
        }
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView version;
        final TextView notes;
        final TextView badge;
        final TextView installed;
        final TextView hash;
        final MaterialButton apk;
        final MaterialButton deb;

        Holder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.update_name);
            version = itemView.findViewById(R.id.update_version);
            notes = itemView.findViewById(R.id.update_notes);
            badge = itemView.findViewById(R.id.update_badge);
            installed = itemView.findViewById(R.id.update_installed);
            hash = itemView.findViewById(R.id.update_hash);
            apk = itemView.findViewById(R.id.update_apk);
            deb = itemView.findViewById(R.id.update_deb);
        }
    }
}
