// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.unbolt.hub.BuildConfig;
import com.unbolt.hub.R;
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.core.Intents;
import com.unbolt.hub.core.SiteSync;
import com.unbolt.hub.core.SuiteUpdater;
import com.unbolt.hub.core.ToolRegistry;
import com.unbolt.hub.core.UpdateRepository;
import com.unbolt.hub.core.Version;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The family's apps against the published manifest: what this phone runs, what
 * the site offers, and a real update path — download, SHA-256 check, package and
 * signer check, install (silently on a rooted phone), then re-query the version
 * before the row may say "Up to date".
 */
public class UpdatesFragment extends Fragment implements Refreshable {

    private static final int FILTER_ALL = 0;
    private static final int FILTER_INSTALLED = 1;
    private static final int FILTER_UPDATES = 2;

    /** The apps that live on a phone; desktop-only products stay on the web. */
    private static final String[] SUITE_IDS = {
            "unbolt-home", "unbolt-hub", "unbolt-manager", "polyqon", "polyqon-xposed"
    };

    private RecyclerView list;
    private View empty;
    private TextView emptyText;
    private TextView source;
    private TextView summary;
    private MaterialButton updateAll;
    private MaterialAutoCompleteTextView filterView;
    private LinearProgressIndicator progress;
    private SuiteAdapter adapter;

    private final List<SuiteAdapter.Item> allItems = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;
    private int filter = FILTER_ALL;
    private boolean refreshing;
    private boolean updatingAll;
    private boolean entrancePlayed;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_updates, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        list = view.findViewById(R.id.updates_list);
        empty = view.findViewById(R.id.updates_empty);
        emptyText = view.findViewById(R.id.text_updates_empty);
        source = view.findViewById(R.id.updates_source);
        summary = view.findViewById(R.id.text_updates_summary);
        updateAll = view.findViewById(R.id.btn_update_all);
        if (BuildConfig.PLAY_BUILD) {
            // Play delivers updates itself; no suite self-update UI on this build.
            summary.setText(R.string.updates_play_managed);
        }
        progress = view.findViewById(R.id.update_progress);
        filterView = view.findViewById(R.id.updates_filter);

        filterView.setSimpleItems(new String[]{
                getString(R.string.updates_filter_all),
                getString(R.string.updates_filter_installed),
                getString(R.string.updates_filter_newer)
        });
        filterView.setText(filterLabel(filter), false);
        filterView.setOnItemClickListener((parent, selected, position, id) -> {
            filter = position;
            render();
        });

        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new SuiteAdapter(new SuiteAdapter.Listener() {
            @Override
            public void onRollback(SuiteAdapter.Item item) {
                java.io.File f = SuiteUpdater.rollbackFile(requireContext(), item.packageName);
                if (f == null) {
                    android.widget.Toast.makeText(requireContext(),
                            "No rollback saved for this app yet.", android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Roll back " + item.update.name + "?")
                        .setMessage("Install the APK saved before the last update?")
                        .setPositiveButton("Roll back", (d, w) -> executor.execute(() -> {
                            boolean ok = SuiteUpdater.installRollback(requireContext(), f);
                            handler.post(() -> {
                                android.widget.Toast.makeText(requireContext(),
                                        ok ? "Rollback installed." : "Rollback failed.",
                                        android.widget.Toast.LENGTH_SHORT).show();
                                refresh();
                            });
                        }))
                        .setNegativeButton("Cancel", null)
                        .show();
            }

            @Override
            public void onUpdate(SuiteAdapter.Item item) {
                updateOne(item);
            }

            @Override
            public void onOpen(SuiteAdapter.Item item) {
                open(item);
            }

            @Override
            public void onNotes(SuiteAdapter.Item item) {
                showNotes(item);
            }
        });
        list.setAdapter(adapter);
        list.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View child) {
                Motion.springPress(child);
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View child) {
                child.animate().cancel();
                child.setScaleX(1f);
                child.setScaleY(1f);
                child.setAlpha(1f);
                child.setTranslationY(0f);
            }
        });

        updateAll.setOnClickListener(v -> updateAll());
        executor = Executors.newSingleThreadExecutor();
        reload();
    }

    /** A sync younger than this is trusted; older and opening Updates refetches. */
    private static final long SYNC_FRESH_MS = 60_000L;

    @Override
    public void onShown() {
        reload();
        Motion.springList(list);
        playEntrance();
        // The tab must never show a stale list: pull the live manifest when this
        // process has not done it recently.
        long age = System.currentTimeMillis() - SiteSync.lastSyncAt();
        if (SiteSync.lastSyncAt() == 0L || age > SYNC_FRESH_MS) {
            refresh();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        // Returning from the system installer is the moment the version changed.
        if (isAdded() && adapter != null) {
            reload();
        }
    }

    private void playEntrance() {
        if (entrancePlayed || list == null || !isAdded() || isHidden()) {
            return;
        }
        if (adapter == null || adapter.getItemCount() == 0) {
            entrancePlayed = true;
            return;
        }
        list.post(() -> {
            if (entrancePlayed || list == null || !isAdded() || isHidden()) {
                return;
            }
            entrancePlayed = true;
            Motion.enterList(list);
        });
    }

    // ------------------------------------------------------------------ data

    /** Re-reads the manifest and the installed versions; never touches the network. */
    private void reload() {
        if (adapter == null || !isAdded()) {
            return;
        }
        Context context = requireContext();
        SiteSync.Snapshot snapshot = SiteSync.load(context);
        paintSource(snapshot);
        List<UpdateRepository.ToolUpdate> manifest = UpdateRepository.loadLocal(context);

        allItems.clear();
        for (String id : SUITE_IDS) {
            // The Xposed module is not part of the Play build.
            if (BuildConfig.PLAY_BUILD && "polyqon-xposed".equals(id)) {
                continue;
            }
            UpdateRepository.ToolUpdate update = find(manifest, id);
            if (update == null) {
                continue;
            }
            String packageName = SuiteUpdater.packageFor(update);
            String installed = "unbolt-hub".equals(id)
                    ? BuildConfig.VERSION_NAME
                    : SuiteUpdater.installedVersionOf(context, packageName);
            String latest = update.apkVersion == null || update.apkVersion.isEmpty()
                    ? update.version : update.apkVersion;
            allItems.add(new SuiteAdapter.Item(update, installed, packageName,
                    SuiteAdapter.stateOf(latest, installed)));
        }
        render();
    }

    private static UpdateRepository.ToolUpdate find(List<UpdateRepository.ToolUpdate> list,
                                                    String id) {
        for (UpdateRepository.ToolUpdate update : list) {
            if (id.equals(update.id)) {
                return update;
            }
        }
        return null;
    }

    private void paintSource(SiteSync.Snapshot snapshot) {
        if (source == null) {
            return;
        }
        String stamp = snapshot.shortStamp();
        if (snapshot.fromSite && SiteSync.syncedThisProcess()) {
            source.setText(getString(R.string.site_source_live, stamp));
        } else if (snapshot.fromSite) {
            source.setText(getString(R.string.site_source_saved, stamp));
        } else {
            source.setText(R.string.site_source_bundled);
        }
        if (snapshot.error != null) {
            source.setText(getString(R.string.suite_source_failed, source.getText()));
        }
    }

    private void render() {
        if (adapter == null || !isAdded()) {
            return;
        }
        List<SuiteAdapter.Item> shown = new ArrayList<>();
        int updatable = 0;
        for (SuiteAdapter.Item item : allItems) {
            if (item.needsUpdate()) {
                updatable++;
            }
            if (filter == FILTER_INSTALLED && item.installed == null) {
                continue;
            }
            if (filter == FILTER_UPDATES && !item.needsUpdate()) {
                continue;
            }
            shown.add(item);
        }
        // Available updates first, then the rest by name — the newest thing the
        // user can act on is always at the top of the list.
        java.util.Collections.sort(shown, (a, b) -> {
            if (a.needsUpdate() != b.needsUpdate()) {
                return a.needsUpdate() ? -1 : 1;
            }
            return a.update.name.compareToIgnoreCase(b.update.name);
        });
        adapter.submit(shown);

        boolean isEmpty = shown.isEmpty();
        empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        if (isEmpty) {
            emptyText.setText(allItems.isEmpty()
                    ? R.string.updates_empty
                    : filter == FILTER_UPDATES ? R.string.suite_all_current
                    : R.string.updates_filter_empty);
        }
        if (summary != null) {
            summary.setText(updatable == 0
                    ? getString(R.string.suite_summary_current, allItems.size())
                    : getString(R.string.suite_summary_updates, updatable, allItems.size()));
        }
        updateAll.setVisibility(!BuildConfig.PLAY_BUILD && updatable > 0 ? View.VISIBLE : View.GONE);
        updateAll.setEnabled(!updatingAll && !refreshing);
    }

    private String filterLabel(int value) {
        switch (value) {
            case FILTER_INSTALLED:
                return getString(R.string.updates_filter_installed);
            case FILTER_UPDATES:
                return getString(R.string.updates_filter_newer);
            default:
                return getString(R.string.updates_filter_all);
        }
    }

    // ---------------------------------------------------------------- actions

    /** The toolbar refresh action and the "update all" precondition both land here. */
    public void check() {
        if (BuildConfig.PLAY_BUILD) {
            return;
        }
        refresh();
    }

    /** Runs the live sync, then repaints. The spinner is always cleared. */
    public void refresh() {
        if (BuildConfig.PLAY_BUILD || refreshing || executor == null || !isAdded()) {
            return;
        }
        refreshing = true;
        progress.setVisibility(View.VISIBLE);
        if (summary != null) {
            summary.setText(R.string.suite_checking);
        }
        final Context app = requireContext().getApplicationContext();
        executor.execute(() -> {
            final SiteSync.Snapshot snapshot = SiteSync.sync(app);
            handler.post(() -> {
                if (!isAdded()) {
                    return;
                }
                refreshing = false;
                progress.setVisibility(View.GONE);
                reload();
                Context context = requireContext();
                if (snapshot.error != null) {
                    ActivityLog.add(context, "update", "Site sync failed", snapshot.error);
                } else {
                    ActivityLog.add(context, "update", "Checked the site",
                            snapshot.updated ? "new manifest" : "already current");
                }
            });
        });
    }

    private void updateOne(SuiteAdapter.Item item) {
        if (item.busy || updatingAll || executor == null || !isAdded()) {
            return;
        }
        item.busy = true;
        item.progress = getString(R.string.suite_stage_start);
        adapter.notifyDataSetChanged();
        Context app = requireContext().getApplicationContext();
        executor.execute(() -> {
            SuiteUpdater.Outcome outcome = SuiteUpdater.update(app, item.update, item.installed,
                    stage -> handler.post(() -> {
                        item.progress = stage;
                        if (isAdded() && adapter != null) {
                            adapter.notifyDataSetChanged();
                        }
                    }));
            handler.post(() -> {
                if (!isAdded()) {
                    return;
                }
                item.busy = false;
                item.progress = outcome.message;
                ActivityLog.add(requireContext(), "update", item.update.name + ": " + outcome.state,
                        outcome.message);
                reload();
                for (SuiteAdapter.Item row : allItems) {
                    if (row.update.id.equals(item.update.id)) {
                        row.progress = outcome.message;
                    }
                }
                adapter.notifyDataSetChanged();
            });
        });
    }

    /** Verified download → install → verify for every app that is behind, one at a time. */
    private void updateAll() {
        if (updatingAll || executor == null || !isAdded()) {
            return;
        }
        List<SuiteAdapter.Item> queue = new ArrayList<>();
        for (SuiteAdapter.Item item : allItems) {
            if (item.needsUpdate()) {
                queue.add(item);
            }
        }
        if (queue.isEmpty()) {
            return;
        }
        updatingAll = true;
        updateAll.setEnabled(false);
        progress.setVisibility(View.VISIBLE);
        Context app = requireContext().getApplicationContext();

        executor.execute(() -> {
            int updated = 0;
            int current = 0;
            List<String> failures = new ArrayList<>();
            for (SuiteAdapter.Item item : queue) {
                final SuiteAdapter.Item row = item;
                handler.post(() -> {
                    row.busy = true;
                    row.progress = getString(R.string.suite_stage_start);
                    if (isAdded() && adapter != null) {
                        adapter.notifyDataSetChanged();
                    }
                });
                SuiteUpdater.Outcome outcome = SuiteUpdater.update(app, row.update, row.installed,
                        stage -> handler.post(() -> {
                            row.progress = stage;
                            if (isAdded() && adapter != null) {
                                adapter.notifyDataSetChanged();
                            }
                        }));
                switch (outcome.state) {
                    case UPDATED:
                        updated++;
                        break;
                    case ALREADY_CURRENT:
                        current++;
                        break;
                    default:
                        failures.add(row.update.name + ": " + outcome.message);
                        break;
                }
                final String message = outcome.message;
                handler.post(() -> {
                    row.busy = false;
                    row.progress = message;
                    if (isAdded() && adapter != null) {
                        adapter.notifyDataSetChanged();
                    }
                });
            }
            final int done = updated;
            final int already = current;
            final List<String> failed = failures;
            handler.post(() -> {
                if (!isAdded()) {
                    return;
                }
                updatingAll = false;
                progress.setVisibility(View.GONE);
                reload();
                showSummary(done, already, failed);
            });
        });
    }

    private void showSummary(int updated, int current, List<String> failures) {
        StringBuilder body = new StringBuilder(getString(R.string.suite_summary_done,
                updated, current, failures.size()));
        for (String failure : failures) {
            body.append('\n').append("• ").append(failure);
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.suite_summary_title)
                .setMessage(body.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
        ActivityLog.add(requireContext(), "update", "Update all finished",
                updated + " updated, " + current + " already current, " + failures.size() + " failed");
    }

    private void open(SuiteAdapter.Item item) {
        if (item.packageName == null) {
            return;
        }
        Context context = requireContext();
        String packageName = item.packageName;
        if ("unbolt-hub".equals(item.update.id)) {
            ActivityLog.add(context, "update", "Already here", "Unbolt Hub");
            return;
        }
        if (ToolRegistry.isInstalled(context, packageName)) {
            if (Intents.launchPackage(context, packageName)) {
                ActivityLog.add(context, "update", "Opened " + item.update.name, packageName);
                return;
            }
        }
        if (Intents.appDetails(context, packageName)) {
            ActivityLog.add(context, "update", "Opened info for " + item.update.name, packageName);
        }
    }

    private void showNotes(SuiteAdapter.Item item) {
        StringBuilder body = new StringBuilder();
        if (item.update.notes != null && !item.update.notes.isEmpty()) {
            body.append(item.update.notes);
        }
        if (item.update.whatsNew != null && !item.update.whatsNew.isEmpty()) {
            if (body.length() > 0) {
                body.append("\n\n");
            }
            body.append(item.update.whatsNew);
        }
        if (body.length() == 0) {
            body.append(getString(R.string.suite_no_notes));
        }
        body.append("\n\n").append(getString(R.string.suite_versions_both,
                item.installed == null ? "—" : item.installed, item.latest()));
        if (item.update.apkSha256 != null && item.update.apkSha256.length() == 64) {
            body.append('\n').append(item.update.apkSha256);
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(item.update.name)
                .setMessage(body.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    @Override
    public void onDestroyView() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroyView();
    }

    /** Comparator kept for callers that only need the ordering rule. */
    static int compare(String a, String b) {
        return Version.compare(a, b);
    }
}
