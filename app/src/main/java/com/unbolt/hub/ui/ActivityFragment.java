// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.unbolt.hub.MainActivity;
import com.unbolt.hub.R;
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.core.Intents;

import java.util.List;

/** The local activity feed with an explicit clear action. */
public class ActivityFragment extends Fragment implements Refreshable {

    private RecyclerView list;
    private View empty;
    private ActivityAdapter adapter;
    private MaterialButton clear;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_activity, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        list = view.findViewById(R.id.activity_list);
        empty = view.findViewById(R.id.activity_empty);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new ActivityAdapter();
        list.setAdapter(adapter);

        MaterialButton clear = view.findViewById(R.id.btn_clear);
        this.clear = clear;
        clear.setOnClickListener(v -> confirmClear());
        view.findViewById(R.id.btn_activity_empty).setOnClickListener(v -> {
            if (requireActivity() instanceof MainActivity) {
                ((MainActivity) requireActivity()).showTab(MainActivity.TAB_TOOLS);
            }
        });
        reload();
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    @Override
    public void onShown() {
        reload();
    }

    private void reload() {
        if (adapter == null || !isAdded()) {
            return;
        }
        List<ActivityLog.Item> items = ActivityLog.list(requireContext());
        adapter.submit(items);
        boolean isEmpty = items.isEmpty();
        empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        clear.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void confirmClear() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.activity_clear_confirm)
                .setMessage(R.string.activity_clear_body)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.action_clear, (dialog, which) -> {
                    ActivityLog.clear(requireContext());
                    reload();
                    Intents.toast(requireContext(), getString(R.string.activity_cleared));
                })
                .show();
    }
}
