// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputLayout;
import com.unbolt.hub.HubApp;
import com.unbolt.hub.R;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.ui.Ui;

import java.util.function.IntConsumer;

/** Hosts one toy, its explanation and its controls. */
public class ToyActivity extends AppCompatActivity {

    public static final String EXTRA_TOY = "toy";
    private static final int REQUEST_CAMERA = 71;
    private static final String STATE_TOY = "toy_state";

    private Toy toy;
    /** Applied inside each setup*() before the controls read their initial value. */
    private Bundle savedToyState;
    private MaterialToolbar toolbar;
    private View toyView;
    private TextView status;
    private TextView help;
    private LinearLayout controls;
    private PulseView pulseView;
    private TiltMazeView mazeView;
    private MaterialButton pulseButton;
    private MaterialButton buzzPlayButton;

    public static Intent intent(Context context, String toyId) {
        return new Intent(context, ToyActivity.class).putExtra(EXTRA_TOY, toyId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        HubApp.applyTheme(this);
        super.onCreate(savedInstanceState);
        if (Prefs.dynamicColor(this) && HubApp.dynamicColourAvailable()) {
            DynamicColors.applyToActivityIfAvailable(this);
        }
        HubApp.applyPreset(this);
        setContentView(R.layout.activity_toy);
        Ui.padSystemBars(this, findViewById(R.id.app_bar), findViewById(R.id.toy_bottom));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        toy = Toy.byId(getIntent().getStringExtra(EXTRA_TOY));
        if (toy == null) {
            finish();
            return;
        }
        savedToyState = savedInstanceState == null ? null : savedInstanceState.getBundle(STATE_TOY);
        toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(toy.name);
        toolbar.setSubtitle(toy.sensor);
        toolbar.setNavigationOnClickListener(v -> finish());
        if (toolbar.getNavigationIcon() != null) {
            toolbar.getNavigationIcon().mutate().setTint(
                    MaterialColors.getColor(this,
                            com.google.android.material.R.attr.colorOnSurface, Color.WHITE));
        }
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_info) {
                showLearnDialog();
                return true;
            }
            if (item.getItemId() == R.id.action_new_maze && mazeView != null) {
                Haptics.tick(toolbar);
                mazeView.newMaze();
                return true;
            }
            return false;
        });
        tintToolbarAction(R.id.action_info);
        tintToolbarAction(R.id.action_new_maze);
        if (toolbar.getMenu().findItem(R.id.action_new_maze) != null) {
            toolbar.getMenu().findItem(R.id.action_new_maze)
                    .setVisible(Toy.MAZE.equals(toy.id));
        }

        status = findViewById(R.id.toy_status);
        help = findViewById(R.id.toy_help);
        controls = findViewById(R.id.toy_controls);

        if (!Toy.available(this, toy.id)) {
            showUnavailable();
            return;
        }
        switch (toy.id) {
            case Toy.MAZE:
                setupMaze();
                break;
            case Toy.FIELD:
                setupField();
                break;
            case Toy.PULSE:
                setupPulse();
                break;
            case Toy.BUZZ:
                setupBuzz();
                break;
            case Toy.GRAVITY:
                setupGravity();
                break;
            case Toy.REACTION:
                setupReaction();
                break;
            case Toy.RHYTHM:
                setupRhythm();
                break;
            case Toy.PLASMA:
                setupPlasma();
                break;
            case Toy.SAND:
                setupSand();
                break;
            default:
                showUnavailable();
        }
    }

    private void setupPlasma() {
        PlasmaView view = new PlasmaView(this);
        restoreInto(view);
        view.setListener(this::setStatus);
        addToyView(view);
        setHelp(R.string.toy_learn_plasma);
        findViewById(R.id.toy_bottom).setVisibility(View.GONE);
    }

    private void setupSand() {
        SandView view = new SandView(this);
        restoreInto(view);
        view.setListener(this::setStatus);
        addToyView(view);
        setHelp(R.string.toy_learn_sand);
        findViewById(R.id.toy_bottom).setVisibility(View.GONE);

        // the bottom bar is gone, so the canvas has to keep clear of the
        // navigation bar or the pile settles underneath it
        View container = findViewById(R.id.toy_container);
        ViewCompat.setOnApplyWindowInsetsListener(container, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(container);
    }

    private void setupRhythm() {
        RhythmView view = new RhythmView(this);
        restoreInto(view);
        view.setListener(text -> {
            setStatus(text);
            toolbar.setSubtitle(compactStatus(text));
        });
        addToyView(view);
        findViewById(R.id.toy_bottom).setVisibility(View.GONE);

        View container = findViewById(R.id.toy_container);
        ViewCompat.setOnApplyWindowInsetsListener(container, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(container);
    }

    private void setupReaction() {
        ReactionView view = new ReactionView(this);
        restoreInto(view);
        view.setListener(text -> {
            setStatus(text);
            toolbar.setSubtitle(compactStatus(text));
        });
        addToyView(view);
        findViewById(R.id.toy_bottom).setVisibility(View.GONE);
    }

    private void setupMaze() {
        TiltMazeView view = new TiltMazeView(this);
        restoreInto(view);
        mazeView = view;
        view.setListener(text -> {
            setStatus(text);
            toolbar.setSubtitle(compactStatus(text));
        });
        addToyView(view);
        findViewById(R.id.toy_bottom).setVisibility(View.GONE);

        View container = findViewById(R.id.toy_container);
        ViewCompat.setOnApplyWindowInsetsListener(container, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(container);
    }

    private String compactStatus(String text) {
        int separator = text.indexOf(" · ");
        return separator > 0 ? text.substring(0, separator) : text;
    }

    private void tintToolbarAction(int id) {
        android.view.MenuItem item = toolbar.getMenu().findItem(id);
        if (item != null && item.getIcon() != null) {
            item.getIcon().mutate().setTint(MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorOnSurface, Color.WHITE));
        }
    }

    private void setupField() {
        FieldView view = new FieldView(this);
        restoreInto(view);
        view.setListener(this::setStatus);
        addToyView(view);
        setHelp(R.string.toy_help_field);
        LinearLayout row = newRow();
        addAction(row, R.string.action_calibrate, v -> view.calibrate());
        addAction(row, view.isSoundEnabled()
                ? R.string.action_sound_on : R.string.action_sound_off, v -> {
            boolean enabled = view.toggleSound();
            ((MaterialButton) v).setText(enabled
                    ? R.string.action_sound_on : R.string.action_sound_off);
        });
    }

    private void setupPulse() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            setStatus(getString(R.string.pulse_permission_body));
            setHelp(R.string.toy_help_pulse);
            LinearLayout row = newRow();
            addAction(row, R.string.action_allow_camera,
                    v -> requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA));
            addAction(row, R.string.action_open_settings, v -> openAppSettings());
            return;
        }
        PulseView view = new PulseView(this);
        restoreInto(view);
        view.setListener(text -> {
            setStatus(text);
            updatePulseButton();
        });
        pulseView = view;
        addToyView(view);
        setStatus(getString(R.string.pulse_ready));
        setHelp(R.string.toy_help_pulse);
        LinearLayout row = newRow();
        pulseButton = addAction(row, R.string.action_start_reading, v -> {
            if (view.isReading()) {
                view.stopReading();
            } else {
                view.startReading();
            }
            updatePulseButton();
        });
        updatePulseButton();
    }

    private void setupBuzz() {
        BuzzView view = new BuzzView(this);
        restoreInto(view);
        view.setListener(this::setStatus);
        addToyView(view);
        setHelp(R.string.toy_help_buzz);

        addDropdown(R.string.toy_preset_label, new int[]{
                R.string.buzz_preset_starter,
                R.string.buzz_preset_four,
                R.string.buzz_preset_heart,
                R.string.buzz_preset_sparse
        }, Math.max(0, view.getPreset()), view::applyPreset);

        LinearLayout tempoRow = new LinearLayout(this);
        tempoRow.setOrientation(LinearLayout.HORIZONTAL);
        tempoRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tempoParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        controls.addView(tempoRow, tempoParams);

        TextView tempoLabel = new TextView(this);
        tempoLabel.setText(R.string.action_tempo);
        tempoLabel.setTypeface(android.graphics.Typeface.MONOSPACE);
        tempoLabel.setTextSize(10);
        tempoLabel.setTextColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
        tempoRow.addView(tempoLabel, new LinearLayout.LayoutParams(dp(58),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        SeekBar seek = new SeekBar(this);
        seek.setMax(120);
        seek.setProgress(Math.max(0, Math.min(120, view.getBpm() - 60)));
        seek.setContentDescription(getString(R.string.action_tempo));
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tempoRow.addView(seek, seekParams);

        TextView tempoValue = new TextView(this);
        tempoValue.setTypeface(android.graphics.Typeface.MONOSPACE);
        tempoValue.setTextSize(11);
        tempoValue.setText(getString(R.string.bpm_value, view.getBpm()));
        tempoValue.setGravity(Gravity.END);
        tempoRow.addView(tempoValue, new LinearLayout.LayoutParams(dp(48),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int bpm = 60 + progress;
                tempoValue.setText(getString(R.string.bpm_value, bpm));
                view.setBpm(bpm);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        LinearLayout row = newRow();
        buzzPlayButton = addAction(row, R.string.action_play, v -> {
            view.togglePlay();
            updateBuzzButton(view);
        });
        addAction(row, R.string.action_clear_pattern, v -> {
            view.clear();
            updateBuzzButton(view);
        });
    }

    private void setupGravity() {
        GravityView view = new GravityView(this);
        restoreInto(view);
        view.setListener(this::setStatus);
        addToyView(view);
        setHelp(R.string.toy_help_gravity);

        addDropdown(R.string.toy_gravity_label, new int[]{
                R.string.gravity_mode_earth,
                R.string.gravity_mode_moon,
                R.string.gravity_mode_zero,
                R.string.gravity_mode_orbit,
                R.string.gravity_mode_reverse
        }, view.getMode(), view::setMode);

        LinearLayout row = newRow();
        addAction(row, R.string.action_reset, v -> view.reset());
    }

    private void updatePulseButton() {
        if (pulseButton == null || pulseView == null) {
            return;
        }
        pulseButton.setText(pulseView.isReading()
                ? R.string.action_stop_reading : R.string.action_start_reading);
    }

    private void updateBuzzButton(BuzzView view) {
        if (buzzPlayButton != null) {
            buzzPlayButton.setText(view.isPlaying() ? R.string.action_stop : R.string.action_play);
        }
    }

    private void addToyView(View view) {
        if (toyView instanceof LifecycleToy && toyView != view) {
            ((LifecycleToy) toyView).destroy();
        }
        FrameLayout container = findViewById(R.id.toy_container);
        container.removeAllViews();
        container.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        toyView = view;
    }

    private LinearLayout newRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        controls.addView(row, params);
        return row;
    }

    private MaterialButton addAction(LinearLayout row, int text, View.OnClickListener listener) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setOnClickListener(v -> {
            Haptics.tick(v);
            listener.onClick(v);
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMarginStart(dp(4));
        params.setMarginEnd(dp(4));
        row.addView(button, params);
        return button;
    }

    /** A single-row dropdown; replaces chip walls and keeps the 48dp target. */
    private MaterialAutoCompleteTextView addDropdown(@StringRes int hint, int[] optionIds,
                                                     int initial, IntConsumer onSelected) {
        View group = getLayoutInflater().inflate(R.layout.item_toy_dropdown, controls, false);
        TextInputLayout layout = group.findViewById(R.id.toy_dropdown_layout);
        MaterialAutoCompleteTextView field = group.findViewById(R.id.toy_dropdown);
        layout.setHint(getString(hint));
        String[] options = new String[optionIds.length];
        for (int i = 0; i < optionIds.length; i++) {
            options[i] = getString(optionIds[i]);
        }
        field.setSimpleItems(options);
        field.setText(options[Math.max(0, Math.min(initial, options.length - 1))], false);
        field.setOnItemClickListener((parent, view, position, id) -> {
            Haptics.tick(view);
            onSelected.accept(position);
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        controls.addView(group, params);
        return field;
    }

    private void setHelp(@StringRes int text) {
        if (help == null) {
            return;
        }
        help.setText(text);
        help.setVisibility(View.VISIBLE);
    }

    private void showUnavailable() {
        setStatus(getString(R.string.toy_unavailable_body));
        TextView message = new TextView(this);
        message.setText(getString(R.string.toy_unavailable_body));
        message.setTextSize(15);
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(28), dp(28), dp(28), dp(28));
        message.setTextColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
        FrameLayout container = findViewById(R.id.toy_container);
        container.removeAllViews();
        container.addView(message, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
    }

    private void setStatus(String text) {
        if (status == null || text == null) {
            return;
        }
        // Every frame that changes the number in the status line would otherwise
        // relayout the bottom sheet; skip the work when the text is unchanged.
        if (text.contentEquals(status.getText())) {
            return;
        }
        status.setText(text);
    }

    private void showLearnDialog() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(toy.name)
                .setMessage(learnFor(toy.id))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private int learnFor(String id) {
        switch (id) {
            case Toy.MAZE:
                return R.string.toy_learn_maze;
            case Toy.FIELD:
                return R.string.toy_learn_field;
            case Toy.PULSE:
                return R.string.toy_learn_pulse;
            case Toy.GRAVITY:
                return R.string.toy_learn_gravity;
            case Toy.REACTION:
                return R.string.toy_learn_reaction;
            case Toy.RHYTHM:
                return R.string.toy_learn_rhythm;
            default:
                return R.string.toy_learn_buzz;
        }
    }

    private void openAppSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (Throwable error) {
            Toast.makeText(this, R.string.toy_unavailable_body, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (toyView instanceof LifecycleToy) {
            Bundle state = new Bundle();
            ((LifecycleToy) toyView).saveState(state);
            outState.putBundle(STATE_TOY, state);
        }
    }

    private void restoreInto(View view) {
        if (savedToyState != null && view instanceof LifecycleToy) {
            ((LifecycleToy) view).restoreState(savedToyState);
        }
        // One-shot: a later setup*() (for example after a permission grant) must
        // start from a clean slate, not from the pre-rotation snapshot.
        savedToyState = null;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_CAMERA) {
            return;
        }
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            controls.removeAllViews();
            setupPulse();
        } else {
            setStatus(getString(R.string.pulse_permission_denied));
            controls.removeAllViews();
            LinearLayout row = newRow();
            addAction(row, R.string.action_open_settings, v -> openAppSettings());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (toy != null && Toy.PULSE.equals(toy.id) && pulseView == null
                && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            controls.removeAllViews();
            setupPulse();
            return;
        }
        if (toy != null && Toy.PULSE.equals(toy.id) && pulseView != null
                && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            pulseView.destroy();
            pulseView = null;
            toyView = null;
            FrameLayout container = findViewById(R.id.toy_container);
            container.removeAllViews();
            controls.removeAllViews();
            setupPulse();
            return;
        }
        if (toyView instanceof LifecycleToy) {
            ((LifecycleToy) toyView).start();
        }
    }

    @Override
    protected void onPause() {
        if (toyView instanceof LifecycleToy) {
            ((LifecycleToy) toyView).stop();
        }
        if (toyView instanceof BuzzView) {
            updateBuzzButton((BuzzView) toyView);
        }
        updatePulseButton();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (toyView instanceof LifecycleToy) {
            ((LifecycleToy) toyView).destroy();
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
