// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.unbolt.hub.R;
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.core.SiteSync;
import com.unbolt.hub.core.AppRequirements;
import com.unbolt.hub.core.SuiteSync;
import com.unbolt.hub.core.ToolRegistry;
import com.unbolt.hub.core.UpdateRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One-tap launcher for everything in the Unbolt ecosystem. */
public class ToolsFragment extends Fragment implements Refreshable {

    private RecyclerView list;
    private View empty;
    private TextView emptyText;
    private com.google.android.material.button.MaterialButton emptyAction;
    private ToolAdapter adapter;
    private final List<ToolAdapter.Item> allItems = new ArrayList<>();
    private boolean loadError;
    private boolean entrancePlayed;
    /** One updater at a time: the same limit the Updates screen used. */
    private ExecutorService executor;
    private final android.os.Handler handler =
            new android.os.Handler(android.os.Looper.getMainLooper());

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_tools, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        list = view.findViewById(R.id.tools_list);
        empty = view.findViewById(R.id.tools_empty);
        emptyText = view.findViewById(R.id.tools_empty_text);
        emptyAction = view.findViewById(R.id.tools_empty_action);
        executor = Executors.newSingleThreadExecutor();
        list.setLayoutManager(new LinearLayoutManager(requireContext()));

        adapter = new ToolAdapter(new ToolAdapter.Listener() {
            @Override
            public void onPrimary(ToolRegistry.Tool tool, ToolRegistry.State state) {
                Context context = requireContext();
                String label = ToolRegistry.primary(context, tool, state);
                if (label != null) {
                    ActivityLog.add(context, "tool", label, tool.name);
                }
                reload();
            }

            @Override
            public void onSecondary(ToolRegistry.Tool tool, ToolRegistry.State state) {
                Context context = requireContext();
                String label = ToolRegistry.secondary(context, tool, state);
                if (label != null) {
                    ActivityLog.add(context, "tool", label, tool.name);
                }
                reload();
            }

            @Override
            public void onOpen(ToolRegistry.Tool tool, ToolRegistry.State state) {
                // The explicit Go-to button: same launch the card performs, named.
                Context context = requireContext();
                String label = ToolRegistry.primary(context, tool, state);
                if (label != null) {
                    ActivityLog.add(context, "tool", label, tool.name);
                }
                reload();
            }

            @Override
            public void onUpdate(ToolRegistry.Tool tool, UpdateRepository.ToolUpdate published,
                                 String installed) {
                // The Update button on a card: download, verify the SHA-256, install.
                // Same worker the Updates screen used, so one install runs at a time.
                if (executor == null || !isAdded()) {
                    return;
                }
                Context app = requireContext().getApplicationContext();
                adapter.stage(tool.id, getString(R.string.suite_stage_start));
                executor.execute(() -> {
                    com.unbolt.hub.core.SuiteUpdater.Outcome outcome =
                            com.unbolt.hub.core.SuiteUpdater.update(app, published, installed,
                                    stage -> handler.post(() -> {
                                        if (isAdded() && adapter != null) adapter.stage(tool.id, stage);
                                    }));
                    handler.post(() -> {
                        if (!isAdded()) return;
                        if (adapter != null) adapter.stage(tool.id, null);
                        ActivityLog.add(requireContext(), "update",
                                (published == null ? tool.name : published.name) + ": " + outcome.state,
                                outcome.message);
                        android.widget.Toast.makeText(requireContext(), outcome.message,
                                android.widget.Toast.LENGTH_LONG).show();
                        reload();
                    });
                });
            }

            @Override
            public void onRequirement(ToolRegistry.Tool tool, AppRequirements.Req req) {
                // A permission chip: open the exact system screen that grants it.
                if (req.fix == null) {
                    return;
                }
                try {
                    requireContext().startActivity(req.fix);
                    ActivityLog.add(requireContext(), "sync", "Grant " + req.label, tool.name);
                } catch (Throwable missing) {
                    android.widget.Toast.makeText(requireContext(),
                            tool.name + ": " + req.label + " settings unavailable",
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onFix(ToolRegistry.Tool tool, ToolRegistry.State state, SuiteSync.Report report) {
                // The fix line is actionable: it installs a missing app or opens the
                // one that needs a permission granted.
                Context context = requireContext();
                String label = ToolRegistry.primary(context, tool, state);
                if (label != null) {
                    ActivityLog.add(context, "sync", "Fix: " + report.issue, tool.name);
                }
                reload();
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
        // No explanatory copy at the top: the tab is the list.
        // Syncs once per process if the start-up fetch has not landed yet.
        if (!SiteSync.syncedThisProcess()) {
            SiteSync.syncInBackground(requireContext(), this::reload);
        }

        emptyAction.setOnClickListener(v -> reload());
        reload();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (isAdded()) {
            reload();
        }
    }

    @Override
    public void onShown() {
        if (isAdded()) {
            reload();
            Motion.springList(list);
            playEntrance();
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

    private void reload() {
        if (adapter == null || !isAdded()) {
            return;
        }
        Context context = requireContext();
        allItems.clear();
        loadError = false;
        try {
            for (ToolRegistry.Tool tool : ToolRegistry.tools()) {
                allItems.add(new ToolAdapter.Item(tool, ToolRegistry.state(context, tool)));
            }
        } catch (Throwable error) {
            loadError = true;
        }
        render();
        // Sync probes run off the UI thread (the root check can take 2 s); the
        // list repaints itself when the fresh answers land.
        SuiteSync.refresh(context, this::reload);
    }

    private void render() {
        if (adapter == null) {
            return;
        }
        List<ToolAdapter.Item> shown = new ArrayList<>();
        for (ToolAdapter.Item item : allItems) {
            if (ToolRegistry.KIND_DESKTOP.equals(item.tool.kind)) {
                continue;
            }
            shown.add(item);
        }
        adapter.submit(shown);
        boolean isEmpty = shown.isEmpty();
        empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        if (isEmpty) {
            if (loadError) {
                emptyText.setText(R.string.tools_error);
            } else {
                emptyText.setText(R.string.tools_empty_all);
            }
            emptyAction.setText(R.string.tools_empty_action_retry);
            emptyAction.setVisibility(View.VISIBLE);
        }
    }


    @Override
    public void onDestroyView() {
        // The install worker must not outlive the view that shows its progress.
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        super.onDestroyView();
    }
}
