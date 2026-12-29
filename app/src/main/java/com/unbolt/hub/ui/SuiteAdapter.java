package com.unbolt.hub.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.unbolt.hub.R;
import com.unbolt.hub.core.SuiteUpdater;
import com.unbolt.hub.core.UpdateRepository;
import com.unbolt.hub.core.Version;

import java.util.ArrayList;
import java.util.List;

/**
 * The family's apps, one card each: installed version against the latest the
 * manifest publishes, the exact APK with its size and checksum, and the three
 * actions that matter — update, open, read the notes.
 */
public class SuiteAdapter extends RecyclerView.Adapter<SuiteAdapter.Holder> {

    public enum State { CURRENT, UPDATE_AVAILABLE, NOT_INSTALLED, NEWER_HERE }

    public interface Listener {
        void onUpdate(Item item);

        void onOpen(Item item);

        void onNotes(Item item);

        /** Long-press row: restore the APK saved before the last update. */
        default void onRollback(Item item) {}
    }

    public static final class Item {
        public final UpdateRepository.ToolUpdate update;
        /** The version PackageManager reports; for Hub itself, its own build. */
        public final String installed;
        public final String packageName;
        public final State state;

        /** Live progress line while an update runs; null when idle. */
        public String progress;
        /** The update button is locked while this row is working. */
        public boolean busy;

        public Item(UpdateRepository.ToolUpdate update, String installed, String packageName,
                    State state) {
            this.update = update;
            this.installed = installed;
            this.packageName = packageName;
            this.state = state;
        }

        public String latest() {
            return update.apkVersion == null || update.apkVersion.isEmpty()
                    ? update.version : update.apkVersion;
        }

        public boolean needsUpdate() {
            return state == State.UPDATE_AVAILABLE || state == State.NOT_INSTALLED;
        }
    }

    private final List<Item> items = new ArrayList<>();
    private final Listener listener;

    public SuiteAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<Item> next) {
        items.clear();
        items.addAll(next);
        notifyDataSetChanged();
    }

    public static State stateOf(String latest, String installed) {
        if (latest == null || latest.isEmpty()) {
            return State.NOT_INSTALLED;
        }
        if (installed == null || installed.isEmpty()) {
            return State.NOT_INSTALLED;
        }
        int compare = Version.compare(latest, installed);
        if (compare > 0) {
            return State.UPDATE_AVAILABLE;
        }
        return compare < 0 ? State.NEWER_HERE : State.CURRENT;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_suite_update, parent, false);
        // Playground's card: the GlowCard draws its own bloom, so there is no
        // halo wrapper and the row keeps its exact width and margins.
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Item item = items.get(position);
        Context context = holder.itemView.getContext();
        UpdateRepository.ToolUpdate update = item.update;

        holder.name.setText(update.name);

        String latest = item.latest();
        holder.versions.setText(item.installed == null || item.installed.isEmpty()
                ? context.getString(R.string.suite_versions_latest, latest)
                : context.getString(R.string.suite_versions_both, item.installed, latest));

        if (update.apkSha256 != null && update.apkSha256.length() == 64) {
            holder.artefact.setVisibility(View.VISIBLE);
            holder.artefact.setText(context.getString(R.string.suite_artefact,
                    SuiteUpdater.humanSize(update.apkSize), update.apkSha256.substring(0, 16)));
        } else {
            holder.artefact.setVisibility(View.GONE);
        }
        String file = fileName(update.apkUrl);
        if (file.isEmpty()) {
            holder.file.setVisibility(View.GONE);
        } else {
            holder.file.setVisibility(View.VISIBLE);
            holder.file.setText(context.getString(R.string.suite_file, file));
        }

        // Same accent source as Playground (and Tools): the card's position
        // along the family spectrum.
        int accent = Ui.familyAccent(context, position, Math.max(1, getItemCount()));
        switch (item.state) {
            case UPDATE_AVAILABLE:
                holder.state.setText(R.string.suite_state_update);
                Ui.chip(holder.state, accent, Ui.withAlpha(accent, 0x26));
                break;
            case NOT_INSTALLED:
                holder.state.setText(R.string.suite_state_missing);
                Ui.chip(holder.state, accent, Ui.withAlpha(accent, 0x14));
                break;
            default:
                holder.state.setText(item.state == State.NEWER_HERE
                        ? R.string.suite_state_newer : R.string.suite_state_current);
                Ui.chip(holder.state, Ui.surfaceVariant(holder.itemView),
                        Ui.withAlpha(Ui.surfaceVariant(holder.itemView), 0x14));
        }

        if (item.progress == null || item.progress.isEmpty()) {
            holder.progress.setVisibility(View.GONE);
        } else {
            holder.progress.setVisibility(View.VISIBLE);
            holder.progress.setText(item.progress);
        }

        boolean canUpdate = item.state == State.UPDATE_AVAILABLE || item.state == State.NOT_INSTALLED;
        boolean hasApk = !com.unbolt.hub.BuildConfig.PLAY_BUILD
                && update.apkUrl != null && !update.apkUrl.isEmpty()
                && update.apkSha256 != null && update.apkSha256.length() == 64;
        holder.update.setVisibility(hasApk ? View.VISIBLE : View.INVISIBLE);
        holder.update.setEnabled(canUpdate && !item.busy);
        holder.update.setText(item.state == State.NOT_INSTALLED
                ? R.string.suite_install : R.string.suite_update);
        holder.update.setAlpha(item.busy ? 0.6f : 1f);

        holder.open.setVisibility(item.packageName == null ? View.GONE : View.VISIBLE);
        holder.open.setEnabled(!item.busy);
        holder.notes.setEnabled(!item.busy);

        holder.update.setOnClickListener(v -> listener.onUpdate(item));
        holder.open.setOnClickListener(v -> listener.onOpen(item));
        holder.notes.setOnClickListener(v -> listener.onNotes(item));
        holder.itemView.setOnLongClickListener(v -> {
            if (com.unbolt.hub.BuildConfig.PLAY_BUILD) {
                return false;
            }
            listener.onRollback(item);
            return true;
        });

        holder.card.setAccent(accent, 0xFF10131C);
    }

    public static String fileName(@Nullable String url) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        int slash = url.lastIndexOf('/');
        return slash >= 0 ? url.substring(slash + 1) : url;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final com.unbolt.hub.ui.GlowCard card;
        final TextView name;
        final TextView state;
        final TextView versions;
        final TextView artefact;
        final TextView file;
        final TextView progress;
        final MaterialButton update;
        final MaterialButton open;
        final MaterialButton notes;

        Holder(@NonNull View itemView) {
            super(itemView);
            card = (com.unbolt.hub.ui.GlowCard) itemView;
            name = itemView.findViewById(R.id.suite_name);
            state = itemView.findViewById(R.id.suite_state);
            versions = itemView.findViewById(R.id.suite_versions);
            artefact = itemView.findViewById(R.id.suite_artefact);
            file = itemView.findViewById(R.id.suite_file);
            progress = itemView.findViewById(R.id.suite_progress);
            update = itemView.findViewById(R.id.suite_update);
            open = itemView.findViewById(R.id.suite_open);
            notes = itemView.findViewById(R.id.suite_notes);
        }
    }
}
