// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.textfield.TextInputEditText;
import com.unbolt.hub.core.ActivityLog;
import com.unbolt.hub.core.Intents;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.core.ToolRegistry;
import com.unbolt.hub.play.ToyActivity;
import com.unbolt.hub.ui.SearchAdapter;
import com.unbolt.hub.ui.SearchEntry;
import com.unbolt.hub.ui.SearchIndex;
import com.unbolt.hub.ui.Ui;

import java.util.List;

/** Global search across screens, tools and settings. */
public class SearchActivity extends AppCompatActivity {

    private RecyclerView results;
    private android.view.View emptyState;
    private android.widget.TextView emptyText;
    private SearchAdapter adapter;
    private List<SearchEntry> all;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        HubApp.applyTheme(this);
        super.onCreate(savedInstanceState);
        if (Prefs.dynamicColor(this) && HubApp.dynamicColourAvailable()) {
            DynamicColors.applyToActivityIfAvailable(this);
        }
        HubApp.applyPreset(this);
        setContentView(R.layout.activity_search);
        Ui.padSystemBars(this, findViewById(R.id.app_bar), null);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        if (toolbar.getNavigationIcon() != null) {
            toolbar.getNavigationIcon().mutate().setTint(
                    com.google.android.material.color.MaterialColors.getColor(this,
                            com.google.android.material.R.attr.colorOnSurface, Color.BLACK));
        }

        results = findViewById(R.id.results);
        emptyState = findViewById(R.id.empty_state);
        emptyText = findViewById(R.id.empty_text);
        results.setLayoutManager(new LinearLayoutManager(this));
        adapter = new SearchAdapter(this::open);
        results.setAdapter(adapter);
        int resultPaddingBottom = results.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(results, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                    resultPaddingBottom + bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(results);

        all = SearchIndex.build(this);
        adapter.submit(SearchIndex.filter(all, ""));

        TextInputEditText input = findViewById(R.id.search_input);
        findViewById(R.id.btn_search_clear).setOnClickListener(v -> {
            input.setText("");
            input.requestFocus();
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                render(s == null ? "" : s.toString());
            }
        });
        input.requestFocus();
        input.postDelayed(() -> {
            InputMethodManager keyboard =
                    (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) {
                keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 200);
    }

    private void render(String query) {
        List<SearchEntry> filtered = SearchIndex.filter(all, query);
        adapter.submit(filtered);
        boolean empty = filtered.isEmpty();
        emptyState.setVisibility(empty ? android.view.View.VISIBLE : android.view.View.GONE);
        results.setVisibility(empty ? android.view.View.GONE : android.view.View.VISIBLE);
        if (empty) {
            emptyText.setText(getString(R.string.search_no_results,
                    query.trim().isEmpty() ? "…" : query.trim()));
        }
    }

    private void open(SearchEntry entry) {
        if (entry.playground) {
            Intent result = new Intent();
            result.putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_PLAYGROUND);
            setResult(RESULT_OK, result);
            finish();
            return;
        }
        if (entry.toyId != null) {
            startActivity(ToyActivity.intent(this, entry.toyId));
            finish();
            return;
        }
        if (entry.toolId != null) {
            ToolRegistry.Tool tool = ToolRegistry.byId(entry.toolId);
            if (tool != null) {
                ToolRegistry.State state = ToolRegistry.state(this, tool);
                String label = ToolRegistry.primary(this, tool, state);
                if (label != null) {
                    ActivityLog.add(this, "tool", label, tool.name);
                }
            }
            finish();
            return;
        }
        if (entry.url != null) {
            Intents.openUrl(this, entry.url);
            ActivityLog.add(this, "link", "Opened link", entry.url);
            finish();
            return;
        }
        Intent result = new Intent();
        result.putExtra(MainActivity.EXTRA_TAB, entry.tab);
        setResult(RESULT_OK, result);
        finish();
    }
}
