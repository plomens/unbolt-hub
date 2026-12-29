// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.graphics.Color;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.unbolt.hub.HubApp;
import com.unbolt.hub.R;
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.ui.Ui;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A small, offline arcade made from the phone's own sensors. */
public class PlaygroundActivity extends AppCompatActivity {

    /**
     * Writing the activity feed re-serialises the whole log, so it must not sit
     * between the tap and the new screen.
     */
    private static final ExecutorService LOG_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "unbolt-play-log");
        thread.setDaemon(true);
        return thread;
    });

    private ToyAdapter adapter;
    private boolean resumedOnce;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        HubApp.applyTheme(this);
        super.onCreate(savedInstanceState);
        if (Prefs.dynamicColor(this) && HubApp.dynamicColourAvailable()) {
            DynamicColors.applyToActivityIfAvailable(this);
        }
        HubApp.applyPreset(this);
        setContentView(R.layout.activity_playground);
        Ui.padSystemBars(this, findViewById(R.id.app_bar), null);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        if (toolbar.getNavigationIcon() != null) {
            toolbar.getNavigationIcon().mutate().setTint(
                    MaterialColors.getColor(this,
                            com.google.android.material.R.attr.colorOnSurface, Color.WHITE));
        }

        RecyclerView grid = findViewById(R.id.toy_grid);
        GridLayoutManager manager = new GridLayoutManager(this, 2);
        manager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return position == 0 ? 2 : 1;
            }
        });
        grid.setLayoutManager(manager);
        adapter = new ToyAdapter(Toy.sensorSummary(this), this::openToy);
        grid.setAdapter(adapter);
        adapter.submit(Toy.all());

        int gridPaddingBottom = grid.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(grid, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                    gridPaddingBottom + bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(grid);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter == null) {
            return;
        }
        if (!resumedOnce) {
            // onCreate already submitted the list, so the first resume has
            // nothing to rebind.
            resumedOnce = true;
            return;
        }
        adapter.refreshStats();
    }

    private void openToy(Toy toy) {
        if (!adapter.isToyAvailable(this, toy)) {
            Haptics.oneShot(this, 20, 90);
            Toast.makeText(this, getString(R.string.playground_unavailable_toast, toy.name),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Haptics.tick(findViewById(android.R.id.content));
        startActivity(ToyActivity.intent(this, toy.id));
        String title = getString(R.string.toy_log, toy.name);
        android.content.Context appContext = getApplicationContext();
        LOG_EXECUTOR.execute(() -> ActivityLog.add(appContext, "play", title, "Playground"));
    }
}
