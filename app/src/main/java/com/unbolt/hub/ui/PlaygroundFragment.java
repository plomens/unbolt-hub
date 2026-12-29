// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.unbolt.hub.R;
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.play.Haptics;
import com.unbolt.hub.play.Toy;
import com.unbolt.hub.play.ToyActivity;
import com.unbolt.hub.play.ToyAdapter;

/** The Playground as a persistent bottom-navigation destination. */
public class PlaygroundFragment extends Fragment implements Refreshable {

    private RecyclerView grid;
    private ToyAdapter adapter;
    private boolean entrancePlayed;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_playground, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        grid = view.findViewById(R.id.playground_grid);
        int columns = getResources().getConfiguration().screenWidthDp >= 600 ? 3 : 2;
        GridLayoutManager manager = new GridLayoutManager(requireContext(), columns);
        manager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return position == 0 ? columns : 1;
            }
        });
        grid.setLayoutManager(manager);
        adapter = new ToyAdapter(Toy.sensorSummary(requireContext()), this::openToy);
        grid.setAdapter(adapter);
        grid.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View child) {
                if (child instanceof com.google.android.material.card.MaterialCardView) {
                    Motion.springPress(child);
                }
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
        adapter.submit(Toy.all());
    }

    @Override
    public void onShown() {
        Motion.springList(grid);
        playEntrance();
    }

    private void playEntrance() {
        if (entrancePlayed || grid == null || !isAdded() || isHidden()) {
            return;
        }
        if (adapter == null || adapter.getItemCount() == 0) {
            entrancePlayed = true;
            return;
        }
        grid.post(() -> {
            if (entrancePlayed || grid == null || !isAdded() || isHidden()) {
                return;
            }
            entrancePlayed = true;
            Motion.enterList(grid);
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private void openToy(Toy toy) {
        if (!Toy.available(requireContext(), toy.id)) {
            Haptics.oneShot(requireContext(), 20, 90);
            Toast.makeText(requireContext(),
                    getString(R.string.playground_unavailable_toast, toy.name),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Haptics.tick(requireView());
        ActivityLog.add(requireContext(), "play", getString(R.string.toy_log, toy.name),
                "Playground");
        startActivity(ToyActivity.intent(requireContext(), toy.id));
    }
}
