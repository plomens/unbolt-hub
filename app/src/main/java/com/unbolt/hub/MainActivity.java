// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;


import com.unbolt.hub.ui.GlowDriver;

import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.ColorUtils;
import androidx.core.splashscreen.SplashScreen;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.unbolt.hub.core.MotionProfile;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.core.ThemePreset;
import com.unbolt.hub.core.ThemeSync;
import com.unbolt.hub.ui.ActivityFragment;
import com.unbolt.hub.ui.BlCheckerFragment;
import com.unbolt.hub.ui.BoltSplashView;
import com.unbolt.hub.ui.HubDockView;
import com.unbolt.hub.ui.MoreFragment;
import com.unbolt.hub.ui.Motion;
import com.unbolt.hub.ui.AppearanceFragment;
import com.unbolt.hub.ui.PlaygroundFragment;
import com.unbolt.hub.ui.Refreshable;
import com.unbolt.hub.ui.SettingsFragment;
import com.unbolt.hub.ui.ToolsFragment;
import com.unbolt.hub.ui.Tutorial;
import com.unbolt.hub.ui.ThemeIconButton;
import com.unbolt.hub.ui.Ui;
import com.unbolt.hub.ui.UpdatesFragment;

/**
 * Single-activity shell with five top-level destinations: Home, Playground,
 * Tools, Updates and More. Activity and Settings are reachable from More and
 * keep the bottom bar on More, with a back arrow returning to it.
 */
public class MainActivity extends AppCompatActivity {

    public static final String EXTRA_TAB = "tab";

    public static final int TAB_HOME = 0;
    public static final int TAB_APPEARANCE = 1;
    public static final int TAB_PLAYGROUND = 2;
    public static final int TAB_TOOLS = 3;
    public static final int TAB_MORE = 4;
    /** Updates folded into Tools: still a destination, no longer a dock cell. */
    public static final int TAB_UPDATES = 5;
    public static final int SCREEN_ACTIVITY = 6;
    public static final int SCREEN_SETTINGS = 7;
    public static final int SCREEN_BLCHECK = 8;
    public static final int TAB_COUNT = 5;

    private static final String STATE_TAB = "state_tab";
    private static final String[] TAGS = {
            "home", "appearance", "playground", "tools", "more", "updates", "activity", "settings", "blcheck"
    };
    /** The dock's own names: the header says where you are, not what the app is. */
    private static final int[] TAB_TITLES = {
            R.string.nav_home, R.string.nav_appearance, R.string.nav_playground,
            R.string.nav_tools, R.string.nav_more, R.string.nav_updates,
            R.string.nav_activity, R.string.nav_settings, R.string.nav_blcheck
    };

    private static final int[] SUBTITLES = {
            R.string.subtitle_home, R.string.subtitle_appearance, R.string.subtitle_playground,
            R.string.subtitle_tools, R.string.subtitle_more, R.string.subtitle_updates,
            R.string.subtitle_activity,
            R.string.subtitle_settings,
            R.string.subtitle_blcheck
    };

    private MaterialToolbar toolbar;
    private HubDockView bottomNav;
    private int navAccent = 0xFF3787FF;
    private int currentTab = TAB_HOME;
    private ActivityResultLauncher<Intent> searchLauncher;
    private OnBackPressedCallback subScreenBack;

    // Launch handover. The system splash is released on the activity's first real
    // frame (non-blocking), and the bolt intro is armed from its exit callback so the
    // two never overlap.
    private BoltSplashView boltSplash;
    private boolean appReady;
    private boolean introPending;
    private boolean introStarted;
    private boolean introReduced;
    private long introSeekMs = -1L;

    /**
     * Status and navigation icon ink: dark icons on a light bar, light icons on
     * a dark one. The stored mode wins over uiMode because a cold start can
     * still carry the system configuration while the app already renders the
     * stored theme (white icons on a light bar, measured 2026-12-22). Called
     * from onCreate and again from onResume, because the platform can reset
     * the appearance on window updates.
     */
    private void applyBarAppearance() {
        int themeMode = Prefs.themeMode(this);
        boolean systemNight = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        boolean lightTheme = themeMode == Prefs.THEME_LIGHT
                || (themeMode != Prefs.THEME_DARK && !systemNight);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightStatusBars(lightTheme);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightNavigationBars(lightTheme);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Re-assert the bar appearance: the platform can reset it on window
        // updates, and the onCreate call alone did not stick (measured
        // 2026-12-22: white icons on a light bar after a cold start).
        applyBarAppearance();
        SuiteEventBus.refreshIfDirty(this);
        if (Build.VERSION.SDK_INT >= 23 && MotionProfile.allowHighRefresh(this)) {
            WindowManager.LayoutParams attrs = getWindow().getAttributes();
            float rate = getWindow().getWindowManager().getDefaultDisplay().getRefreshRate();
            if (rate > 0f) {
                attrs.preferredRefreshRate = rate;
                getWindow().setAttributes(attrs);
            }
        }
        // Keep the chrome accent in sync after a theme change.
        applyAccent();
        // Safety net: if the platform never delivers the splash exit callback, arm
        // the already-attached intro a moment later instead of leaving it static.
        if (introPending && !introStarted && boltSplash != null) {
            boltSplash.postDelayed(this::startIntro, 250L);
        }
    }

    @Override
    protected void onPause() {
        // No sweep while the screen is not on top; the halo stays static.
        GlowDriver.pause();
        super.onPause();
    }


    /** Strip behind the clock, drawn in the decor so nothing can clip it. */
    private void installStatusScrim() {
        final android.view.ViewGroup decor =
                (android.view.ViewGroup) getWindow().getDecorView();
        if (decor == null) return;
        final View scrim = new View(this);
        scrim.setBackgroundColor(androidx.core.content.ContextCompat.getColor(this, R.color.suite_bar));
        final android.widget.FrameLayout.LayoutParams lp =
                new android.widget.FrameLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0,
                        android.view.Gravity.TOP);
        decor.addView(scrim, lp);
        final Runnable apply = () -> {
            int top = 0;
            android.view.WindowInsets wi = decor.getRootWindowInsets();
            if (wi != null) {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    top = wi.getInsets(android.view.WindowInsets.Type.statusBars()).top;
                } else {
                    top = wi.getSystemWindowInsetTop();
                }
            }
            if (top <= 0) {
                int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
                top = id > 0 ? getResources().getDimensionPixelSize(id) : (int) (24 * getResources().getDisplayMetrics().density);
            }
            lp.height = top;
            scrim.setLayoutParams(lp);
        };
        decor.post(apply);
        decor.postDelayed(apply, 400);
        decor.postDelayed(apply, 1200);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        com.unbolt.hub.core.RefreshRate.request(this);
        HubApp.applyTheme(this);
        // Must precede super.onCreate(): the compat library swaps in the real theme
        // via postSplashScreenTheme and hooks the system splash of API 31+.
        SplashScreen splashScreen = SplashScreen.installSplashScreen(this);
        splashScreen.setKeepOnScreenCondition(() -> !appReady);
        super.onCreate(savedInstanceState);
        // One launcher entry: the stored icon variant is re-applied on every start.
        AppIconSwitcher.reapply(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        // SDK 37 forces edge-to-edge and ignores setStatusBarColor, so the strip is
        // painted by a decor-level scrim sized from the decor's own insets.
        installStatusScrim();
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        applyBarAppearance();

        // The status-bar strip must read as the suite black (#05070D), not the aurora
        // gradient showing through it.
        if (Prefs.dynamicColor(this) && HubApp.dynamicColourAvailable()) {
            DynamicColors.applyToActivityIfAvailable(this);
        }
        HubApp.applyPreset(this);
        // The window paints the preset background before the splash view draws,
        // so there is no white (light presets) or black (dark presets) frame.
        getWindow().setBackgroundDrawable(new ColorDrawable(
                ThemePreset.current(this).colors(this).background));
        setContentView(R.layout.activity_main);
        // The decor exists only now: pin the panel's fastest rate on it.
        com.unbolt.hub.core.RefreshRate.applyToView(this);
        com.unbolt.hub.core.ThemePreset.applyCardRadii(
                findViewById(android.R.id.content));
        // Coloured halo behind every card, the treatment PolyQon's cards have.
        findViewById(android.R.id.content).post(() ->
                paintCardGlow(findViewById(android.R.id.content)));
        Ui.padFloatingBars(this, findViewById(R.id.app_bar), findViewById(R.id.bottom_nav_card));
        // Home hides the app bar so the site draws its own header, and the
        // fragment then started at y=0: its first lines sat under the status bar
        //.
        // Push the container down by the top inset only while the bar is hidden;
        // when the bar is visible it already carries the inset.
        View fragmentHost = findViewById(R.id.fragment_container);
        View appBarView = findViewById(R.id.app_bar);
        ViewCompat.setOnApplyWindowInsetsListener(fragmentHost, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            android.view.ViewGroup.MarginLayoutParams lp =
                    (android.view.ViewGroup.MarginLayoutParams) v.getLayoutParams();
            lp.topMargin = appBarView.getVisibility() == View.GONE ? bars.top : 0;
            v.setLayoutParams(lp);
            return insets;
        });
        ViewCompat.requestApplyInsets(fragmentHost);
        // The family intro: cold start only, once per process, including deep
        // links and notification launches. Reduced motion gets the static lockup.
        //
        // The view is attached here, before the system splash is released, so its
        // first frame is already the preset background and the handover shows the
        // same surface rather than a second veil. It is armed from the splash exit
        // callback, so the 2.1 s timeline is not spent behind the system splash.
        if (HubApp.claimColdStartSplash(savedInstanceState != null)) {
            introReduced = Motion.REDUCED.equals(Motion.profile(this));
            boltSplash = new BoltSplashView(this);
            addContentView(boltSplash, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            introPending = true;
            if (BuildConfig.DEBUG) {
                // Capture hook for emulator evidence; R8 drops this in release.
                introSeekMs = getIntent().getLongExtra("splashSeekMs", -1L);
            }
        }

        // Hand control back the moment the system splash is removed: the intro is
        // already on screen, so the exit animation ends on a real app frame.
        splashScreen.setOnExitAnimationListener(provider -> {
            provider.remove();
            startIntro();
        });
        // The first laid-out frame of the real content releases the system splash.
        // This is a handover, not a minimum display time: a fast start stays fast.
        //
        // The compat library's own pre-draw gate cancels the frame in which the
        // condition is still true, and a static screen would then never schedule
        // another one. Setting appReady and posting one more traversal guarantees
        // the gate is re-evaluated immediately instead of on the next unrelated
        // redraw (e.g. a rotation).
        final View content = findViewById(android.R.id.content);
        content.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        appReady = true;
                        content.getViewTreeObserver().removeOnPreDrawListener(this);
                        content.postOnAnimation(content::invalidate);
                        return true;
                    }
                });

        toolbar = findViewById(R.id.toolbar);
        bottomNav = findViewById(R.id.bottom_nav);
        if (bottomNav != null) {
            bottomNav.setOnTabSelectedListener(this::selectTab);
        }

        bindToolbar();
        guardTitleWidth();
        searchLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        selectTab(clamp(result.getData().getIntExtra(EXTRA_TAB, currentTab)));
                    }
                });

        subScreenBack = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                selectTab(TAB_MORE);
            }
        };
        getOnBackPressedDispatcher().addCallback(this, subScreenBack);

        // Back gesture / button: leave a sub-screen for its parent, and any tab
        // for Home. Only Home lets the system close the app.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (subScreenBack != null && subScreenBack.isEnabled()) {
                    subScreenBack.handleOnBackPressed();
                    return;
                }
                if (currentTab != TAB_HOME) {
                    selectTab(TAB_HOME);
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });

        Ui.glowCards(findViewById(R.id.fragment_container));

        int tab = savedInstanceState != null
                ? savedInstanceState.getInt(STATE_TAB, TAB_HOME)
                : getIntent().getIntExtra(EXTRA_TAB, TAB_HOME);
        selectTab(clamp(tab));
        applyAccent();

        if (!Prefs.tutorialSeen(this)) {
            toolbar.post(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    Tutorial.show(this);
                }
            });
        }
    }

    /**
     * Arms the attached intro exactly once, when the system splash hands over, and
     * removes the overlay when it finishes. A configuration change does not call
     * this again: the activity survives with configChanges, and the view keeps its
     * elapsed time because only its layout is rebuilt on the new bounds.
     */
    private void startIntro() {
        if (!introPending || introStarted || boltSplash == null) {
            return;
        }
        introStarted = true;
        BoltSplashView splash = boltSplash;
        if (introSeekMs >= 0L) {
            splash.freezeAt(introSeekMs);
        }
        splash.start(introReduced, () -> {
            View parent = (View) splash.getParent();
            if (parent instanceof FrameLayout) {
                ((FrameLayout) parent).removeView(splash);
            }
            if (boltSplash == splash) {
                boltSplash = null;
            }
        });
    }

    /** PolyQon's chip glyphs: moon = dark, sun = light, loop = follow the system. */
    private void paintThemeGlyph(ThemeIconButton view) {
        if (view == null) return;
        switch (Prefs.themeMode(this)) {
            case Prefs.THEME_DARK:  view.setGlyph("🌙"); break;
            case Prefs.THEME_LIGHT: view.setGlyph("☀️"); break;
            default:                view.setGlyph("🔁"); break;
        }
    }

    /**
     * Suite brand: the second word carries the two-colour gradient, exactly as
     * PolyQon ("Poly" + gradient "Qon") and Unbolt Manager ("Unbolt " + gradient
     * "Manager") do. Keeps the three apps reading as one family.
     */
    /**
     * The toolbar squeezes its title when the action chips grow (larger font scale,
     * wider "No root" pill): it clipped "Home" to "Ho…". Auto-size instead, so the
     * page name shrinks a point rather than disappearing behind an ellipsis.
     */
    private void guardTitleWidth() {
        if (toolbar == null) {
            return;
        }
        toolbar.post(() -> {
            CharSequence current = toolbar.getTitle();
            if (current == null) {
                return;
            }
            String want = current.toString().trim();
            for (int i = 0; i < toolbar.getChildCount(); i++) {
                android.view.View child = toolbar.getChildAt(i);
                if (child instanceof android.widget.TextView) {
                    android.widget.TextView tv = (android.widget.TextView) child;
                    if (tv.getText() != null && tv.getText().toString().trim().equals(want)) {
                        tv.setSingleLine(true);
                        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                                tv, 12, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                        break;
                    }
                }
            }
        });
    }

    /**
     * The family mark, the same one Unpaq and Manager carry top-left: a 34 dp square,
     * 10 dp corners, the accent at 14 % fill and 28 % hairline, a bold "U" in the
     * accent at 16 sp. Only the colour changes per app.
     */
    private void paintBrandMark() {
        android.widget.TextView mark = findViewById(R.id.brand_mark);
        if (mark == null) return;
        android.graphics.drawable.GradientDrawable shape =
                new android.graphics.drawable.GradientDrawable();
        shape.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        shape.setCornerRadius(dp(10));
        // 14 % and 28 % of the accent: 0x24 / 0x47.
        shape.setColor(ColorUtils.setAlphaComponent(navAccent, 0x24));
        shape.setStroke(Math.max(1, Math.round(dp(1))),
                ColorUtils.setAlphaComponent(navAccent, 0x47));
        mark.setBackground(shape);
        mark.setTextColor(navAccent);
    }

    private void paintBrandTitle() {
        if (toolbar == null) return;
        android.util.TypedValue a = new android.util.TypedValue();
        android.util.TypedValue b = new android.util.TypedValue();
        if (!getTheme().resolveAttribute(androidx.appcompat.R.attr.colorPrimary, a, true)
                || !getTheme().resolveAttribute(com.google.android.material.R.attr.colorSecondary, b, true)) {
            return;
        }
        if (currentTab > TAB_MORE) {
            // Sub-screens name themselves next to the back arrow. Every screen past
            // the dock used to be labelled "Activity", which put the wrong name on
            // Updates and Settings.
            toolbar.setTitle(TAB_TITLES[currentTab]);
            toolbar.setTitleTextColor(onSurfaceColor());
            setPillVisible(false);
            return;
        }
        // Bolt + the current tab: the mark keeps the family
        // identity, the word says where you are instead of repeating the app name.
        setPillVisible(true);
        String title = getString(TAB_TITLES[currentTab]);
        // The accent rule used to sit inline before the name, which pushed the title
        // 29 dp away from the family mark. Unpaq, Dev and Manager draw the rule under
        // the title and put the name 12 dp after the mark; Hub now matches that
        //.
        toolbar.setTitle(title);
        toolbar.setTitleTextColor(onSurfaceColor());
        android.util.Log.d("HubTheme", "title colour=" + Integer.toHexString(onSurfaceColor())
                + " night=" + com.unbolt.hub.core.ThemePreset.isNight(this));
        toolbar.post(() -> {
            for (int i = 0; i < toolbar.getChildCount(); i++) {
                android.view.View c = toolbar.getChildAt(i);
                if (c instanceof android.widget.TextView) {
                    android.widget.TextView tv = (android.widget.TextView) c;
                    android.util.Log.d("HubTheme", "child " + i + " " + c.getClass().getSimpleName()
                            + " color=" + Integer.toHexString(tv.getCurrentTextColor())
                            + " alpha=" + c.getAlpha() + " text=" + tv.getText());
                }
            }
        });
    }

    /**
     * The toolbar title colour for the current theme: a hardcoded near-white
     * vanished on the light theme. The bar's own colour decides - light
     * bar gets dark text, dark bar gets light text - so the title can never
     * vanish no matter what a theme overlay resolves to.
     */
    private int onSurfaceColor() {
        int bg = androidx.core.content.ContextCompat.getColor(this, R.color.suite_bar);
        return androidx.core.graphics.ColorUtils.calculateLuminance(bg) > 0.5
                ? 0xFF1C1C1E : 0xFFE9EEFF;
    }


    /**
     * The root pill is a dock-header status chip: on a sub-screen it steals the
     * width the title needs ("Up…" instead of "Updates"), so it goes away there
     * and comes back on the dock tabs.
     */
    private void setPillVisible(boolean visible) {
        if (toolbar == null) {
            return;
        }
        // Hide the action VIEW. Toggling the menu item made MaterialToolbar
        // re-inflate the action layout, which ate the title's width until
        // "Appearance" became "Appe…".
        android.view.View pill = toolbar.findViewById(R.id.action_root_pill);
        if (pill != null) {
            int want = visible ? android.view.View.VISIBLE : android.view.View.GONE;
            if (pill.getVisibility() != want) {
                pill.setVisibility(want);
            }
        }
    }

    /** A 3 x 18 dp blue rule before the page name, the mark the site uses. */
    private static final class RuleSpan extends android.text.style.ReplacementSpan {
        private final int color;
        private final float density;
        private final android.graphics.Paint fill = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);

        RuleSpan(int color, float density) {
            this.color = color;
            this.density = density;
            fill.setColor(color);
        }

        @Override
        public int getSize(android.graphics.Paint paint, CharSequence text, int start,
                           int end, android.graphics.Paint.FontMetricsInt fm) {
            return Math.round(11 * density);
        }

        @Override
        public void draw(android.graphics.Canvas canvas, CharSequence text, int start,
                         int end, float x, int top, int baseline, int bottom,
                         android.graphics.Paint paint) {
            float w = 3 * density;
            float h = 18 * density;
            float cy = (top + bottom) / 2f;
            canvas.drawRoundRect(x, cy - h / 2f, x + w, cy + h / 2f, 1.5f * density,
                    1.5f * density, fill);
        }
    }

    /** Fills the header pill with the truth: root shell answered, or it did not. */
    private void bindRootPill() {
        final android.widget.TextView label = findViewById(R.id.root_pill_text);
        final View pill = findViewById(R.id.action_root_pill);
        final View dot = findViewById(R.id.root_pill_dot);
        if (label == null || pill == null || dot == null) return;
        final boolean night = com.unbolt.hub.core.ThemePreset.isNight(this);
        label.setText(R.string.root_pill_checking);
        new Thread(() -> {
            // Late-load root appears tens of seconds after boot, so a single probe
            // at launch reported "No root" on a rooted phone (measured 2026-11-20).
            // Probe up to four times before calling it, and keep "checking…" until.
            boolean rooted = false;
            for (int attempt = 0; attempt < 4 && !rooted; attempt++) {
                if (attempt > 0) {
                    try { Thread.sleep(3000L); } catch (InterruptedException ignored) { }
                }
                for (String path : new String[]{"/data/adb/ksu", "/data/adb/ksud", "/data/adb/magisk",
                        "/data/adb/ap", "/data/adb/modules"}) {
                    if (new java.io.File(path).exists()) { rooted = true; break; }
                }
                if (rooted) break;
                try {
                    Process pr = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
                    java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(pr.getInputStream()));
                    String line = r.readLine();
                    rooted = line != null && line.contains("uid=0");
                } catch (Throwable ignored) {
                }
            }
            final boolean ok = rooted;
            runOnUiThread(() -> {
                pill.setBackgroundResource(ok ? R.drawable.bg_status_pill : R.drawable.bg_status_pill_off);
                label.setText(ok ? R.string.root_pill_label : R.string.root_pill_none);
                // The pill's fill is accent-tinted and light; fixed pale ink
                // vanished in light mode. Dark ink on light, pale ink on dark.
                label.setTextColor(ok ? (night ? 0xFFC9F7D6 : 0xFF0B5E2B)
                        : (night ? 0xFFFFD3CB : 0xFF8A1F12));
                paintRootDot(dot, pill, ok);
            });
        }, "root-pill").start();
    }

    /**
     * Root dot, suite rule: with root detected the dot
     * cross-fades green #30D158 <-> family blue #3787FF on a 1.8 s ease-in-out
     * cycle, forever. Without root it is a static lava #FF6A3D dot — a fault
     * must not look alive. Only colour changes: the 7 dp size and the pill
     * geometry are never touched. Reduced motion / animator scale 0 holds the
     * dot static green.
     *
     * <p>One animator, cancelled and replaced per probe, so a re-check never
     * stacks two animators on the same view.
     */
    private void paintRootDot(View dot, View pill, boolean rooted) {
        if (dot == null) return;
        Object previous = dot.getTag(R.id.action_root_pill);
        if (previous instanceof android.animation.Animator) {
            ((android.animation.Animator) previous).cancel();
        }
        final android.graphics.drawable.GradientDrawable circle =
                new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setAlpha(1f);
        if (!rooted) {
            circle.setColor(0xFFFF6A3D);
            dot.setBackground(circle);
            dot.setTag(R.id.action_root_pill, null);
            return;
        }
        circle.setColor(0xFF30D158);
        dot.setBackground(circle);
        boolean reduce = false;
        try {
            reduce = android.provider.Settings.Global.getFloat(getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        } catch (Throwable ignored) {
        }
        // Ring: the opposite end of the same cycle.
        final float density = getResources().getDisplayMetrics().density;
        final int strokePx = Math.max(1, Math.round(density));
        final android.graphics.drawable.GradientDrawable ring =
                new android.graphics.drawable.GradientDrawable();
        ring.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        ring.setCornerRadius(999f * density);
        ring.setColor(0x1F30D158);
        ring.setStroke(strokePx, 0xFF3787FF);
        if (pill != null) pill.setBackground(ring);
        if (reduce) {
            dot.setTag(R.id.action_root_pill, null);
            return;
        }
        android.animation.ValueAnimator animator =
                android.animation.ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1800L);
        animator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        animator.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        animator.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        animator.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            circle.setColor(blendArgb(0xFF30D158, 0xFF3787FF, f));
            // Ring runs blue -> green, so it is always the dot's opposite colour.
            ring.setStroke(strokePx, blendArgb(0xFF3787FF, 0xFF30D158, f));
            dot.setAlpha(1f);
        });
        dot.setTag(R.id.action_root_pill, animator);
        animator.start();
    }

    /** Straight sRGB blend between two opaque colours; f = 0 -> from, f = 1 -> to. */
    private static int blendArgb(int from, int to, float f) {
        int fr = (from >> 16) & 0xFF, fg = (from >> 8) & 0xFF, fb = from & 0xFF;
        int tr = (to >> 16) & 0xFF, tg = (to >> 8) & 0xFF, tb = to & 0xFF;
        return 0xFF000000
                | (Math.round(fr + (tr - fr) * f) << 16)
                | (Math.round(fg + (tg - fg) * f) << 8)
                | Math.round(fb + (tb - fb) * f);
    }

    /**
     * Cards carry a coloured glow behind them, the same treatment PolyQon gives
     * its cards (a tinted halo, not a flat panel). Walks whatever the current
     * screen has built, so every list and fragment gets it without touching
     * each layout.
     */
    private void paintCardGlow(View root) {
        if (root == null) return;
        int accent = 0xFF6F8CFF;
        try {
            android.util.TypedValue tv = new android.util.TypedValue();
            if (getTheme().resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
                accent = tv.data;
            }
        } catch (Throwable ignored) {
        }
        paintCardGlowInto(root, accent, 0);
    }

    private void paintCardGlowInto(View view, int accent, int depth) {
        if (view == null || depth > 24) return;
        if (view instanceof com.google.android.material.card.MaterialCardView) {
            com.google.android.material.card.MaterialCardView card =
                    (com.google.android.material.card.MaterialCardView) view;
            if (card.getId() != R.id.app_bar) {
                card.setCardElevation(dp(7));
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    card.setOutlineAmbientShadowColor(accent);
                    card.setOutlineSpotShadowColor(accent);
                }
            }
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                paintCardGlowInto(group.getChildAt(i), accent, depth + 1);
            }
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private void bindToolbar() {        tintMenuIcon();
        paintBrandTitle();
        paintBrandMark();
        // PolyQon's header pair: a circular "?" and the family light/dark chip.
        View themeBtn = toolbar.findViewById(R.id.action_theme_button);
        if (themeBtn instanceof ThemeIconButton) {
            final ThemeIconButton themeView = (ThemeIconButton) themeBtn;
            paintThemeGlyph(themeView);
            themeBtn.setOnClickListener(v -> {
                toolbar.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                // Same three stops as PolyQon: dark -> light -> system.
                int mode = Prefs.themeMode(this);
                int next = mode == Prefs.THEME_DARK ? Prefs.THEME_LIGHT
                        : mode == Prefs.THEME_LIGHT ? Prefs.THEME_SYSTEM
                        : Prefs.THEME_DARK;
                Prefs.setThemeMode(this, next);
                HubApp.applyTheme(this);
                paintThemeGlyph(themeView);
            });
        }
        // Root pill, PolyQon style: green "Root" when a root shell answers,
        // red "No root" when it does not. Probing runs off the UI thread.
        bindRootPill();
        View help = toolbar.findViewById(R.id.action_help_button);
        if (help != null) {
            help.setOnClickListener(v -> {
                toolbar.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                Tutorial.show(this);
            });
        }
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_search) {
                toolbar.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                openSearch();
                return true;
            }
            if (item.getItemId() == R.id.action_help) {
                toolbar.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                Tutorial.show(this);
                return true;
            }
            if (item.getItemId() == R.id.action_refresh_updates) {
                toolbar.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                Fragment updates = getSupportFragmentManager().findFragmentByTag(TAGS[TAB_UPDATES]);
                if (updates instanceof UpdatesFragment) {
                    ((UpdatesFragment) updates).check();
                } else {
                    selectTab(TAB_UPDATES);
                }
                return true;
            }
            return false;
        });
        MenuItem refresh = toolbar.getMenu().findItem(R.id.action_refresh_updates);
        if (refresh != null) {
            // The updates grid owns its own refresh action now that the summary
            // card is gone: visible only while the Updates tab is selected.
            refresh.setVisible(currentTab == TAB_UPDATES);
        }
        MenuItem search = toolbar.getMenu().findItem(R.id.action_search);
        if (search != null) {
            // Search is a power-user entry point; Simple keeps it inside More.
            search.setVisible(!Prefs.simpleMode(this));
        }
    }

    /** Opens global search. Also used by the Advanced section of More. */
    public void openSearch() {
        searchLauncher.launch(new Intent(this, SearchActivity.class));
    }

    /** Switches to a top-level destination or an Activity/Settings sub-screen. */
    public void showTab(int index) {
        selectTab(clamp(index));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        selectTab(clamp(intent.getIntExtra(EXTRA_TAB, currentTab)));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, currentTab);
    }

    /** Re-tints navigation chrome after a PolyQon palette change. */
    public void applyAccent() {
        // Chrome (top bar, cards, wordmark) follows the theme accent; the dock
        // follows the selected tab's family colour, so the whole bar recolours
        // on every tab change like the Manager and Home settings docks.
        int accent = ThemeSync.accent(this);
        navAccent = accent;
        // The dock takes the selected tab's family colour, so the whole bar
        // shifts with the tab exactly like the Manager and Home settings docks.
        int dockAccent = HubDockView.accentForTab(this, Math.min(currentTab, TAB_MORE));
        if (bottomNav != null) {
            bottomNav.setAccent(dockAccent);
        }
        MaterialCardView dock = findViewById(R.id.bottom_nav_card);
        if (dock != null) {
            // The dock carries the active tab's accent as its own colour.
            int surface = MaterialColors.getColor(dock,
                    com.google.android.material.R.attr.colorSurface, 0xFF10131C);
            dock.setCardBackgroundColor(ColorStateList.valueOf(blendColor(surface, dockAccent, 0.20f)));
            dock.setStrokeColor(ColorStateList.valueOf(
                    ColorUtils.setAlphaComponent(dockAccent, 0x99)));
            dock.setCardElevation(dock.getResources().getDisplayMetrics().density * 12f);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                dock.setOutlineSpotShadowColor(ColorUtils.setAlphaComponent(dockAccent, 0xB4));
                dock.setOutlineAmbientShadowColor(ColorUtils.setAlphaComponent(dockAccent, 0x80));
            }
        }
        // A design pack owns the whole shell: the page gets the tokens, and these views are the
        // half the page cannot reach. Zero means no pack, so stock chrome is left exactly alone.
        int packAccent = PackTheme.accent(this);
        if (packAccent != 0) {
            int packBg = PackTheme.background(this);
            int packSurface = PackTheme.surface(this);
            int packLine = PackTheme.line(this);
            accent = packAccent;
            navAccent = packAccent;
            if (bottomNav != null) bottomNav.setAccent(packAccent);
            if (dock != null) {
                if (packSurface != 0) dock.setCardBackgroundColor(ColorStateList.valueOf(packSurface));
                dock.setStrokeColor(ColorStateList.valueOf(
                        PackTheme.withAlpha(packAccent, 0x99)));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    dock.setOutlineSpotShadowColor(PackTheme.withAlpha(packAccent, 0xB4));
                    dock.setOutlineAmbientShadowColor(PackTheme.withAlpha(packAccent, 0x80));
                }
            }
            if (toolbar != null && packBg != 0) toolbar.setBackgroundColor(packBg);
            View content = findViewById(android.R.id.content);
            if (content != null && packBg != 0) content.setBackgroundColor(packBg);
            if (packLine != 0 && toolbar != null) { /* divider tint lives in the layout */ }
        }
        Ui.setAccent(accent);
        paintBrandMark();
        Ui.glowCards(findViewById(R.id.fragment_container));
        applyBrandTitle(accent);
    }

    /** Linear blend of two opaque colours. */
    private static int blendColor(int a, int b, float k) {
        k = Math.max(0f, Math.min(1f, k));
        int r = Math.round(android.graphics.Color.red(a) * (1 - k) + android.graphics.Color.red(b) * k);
        int g = Math.round(android.graphics.Color.green(a) * (1 - k) + android.graphics.Color.green(b) * k);
        int bl = Math.round(android.graphics.Color.blue(a) * (1 - k) + android.graphics.Color.blue(b) * k);
        return android.graphics.Color.rgb(r, g, bl);
    }

    /** White "Unbolt", gradient product name — the PolyQon wordmark pattern. */
    private void applyBrandTitle(int accent) {
        if (toolbar == null) return;
        // Ink follows the bar's own luminance: suite_bar is light in light mode
        // and near-black in dark mode, so a fixed light ink vanished on light
        //. onSurfaceColor() reads the real bar colour.
        final int onSurface = onSurfaceColor();
        if (currentTab > TAB_MORE) {
            // Sub-screens name themselves next to the back arrow.
            toolbar.setTitle(TAB_TITLES[currentTab]);
            toolbar.setTitleTextColor(onSurface);
            setPillVisible(false);
            return;
        }
        // Dock tabs show the tab, never a stale app name.
        // paintBrandTitle owns the span (bolt/rule/gradient), so call it here instead of
        // setting bare text that throws the span away.
        paintBrandTitle();
        toolbar.setTitleTextColor(onSurface);
    }

    private static final class GradientSpan extends CharacterStyle {
        private final int start;
        private final int end;

        GradientSpan(int start, int end) {
            this.start = start;
            this.end = end;
        }

        @Override
        public void updateDrawState(TextPaint paint) {
            paint.setShader(new LinearGradient(0f, 0f, 420f, 0f,
                    start, end, Shader.TileMode.CLAMP));
        }
    }

    /**
     * Hybrid shell: the four content destinations render
     * the bundled site inside the native chrome. Flip to false to fall back to the
     * native screens while a page is being signed off.
     */
    private static final boolean USE_SITE_SHELL = true;

    private Fragment createFragment(int index) {
        switch (index) {
            case TAB_APPEARANCE:
                return new AppearanceFragment();
            case TAB_PLAYGROUND:
                return new PlaygroundFragment();
            case TAB_TOOLS:
                return new ToolsFragment();
            case TAB_UPDATES:
                return new UpdatesFragment();
            case TAB_MORE:
                return new MoreFragment();
            case SCREEN_ACTIVITY:
                return new ActivityFragment();
            case SCREEN_SETTINGS:
                return new SettingsFragment();
            case SCREEN_BLCHECK:
                return new BlCheckerFragment();
            default:
                // Only the front page is the website; every other tab stays native
                //, and the dock is unchanged.
                return com.unbolt.hub.ui.SiteFragment.newInstance("index.html");
        }
    }

    private void selectTab(int index) {
        toolbar.post(this::guardTitleWidth);
        boolean changed = currentTab != index;
        currentTab = index;
        // Home is the website, chrome and all: the site draws
        // its own header, so the native app bar would stack a second bar on top
        // of it. It stays on every
        // other tab.
        View appBar = findViewById(R.id.app_bar);
        if (appBar != null) {
            appBar.setVisibility(index == TAB_HOME ? View.GONE : View.VISIBLE);
            View host = findViewById(R.id.fragment_container);
            if (host != null) {
                ViewCompat.requestApplyInsets(host);
            }
        }
        FragmentManager manager = getSupportFragmentManager();
        FragmentTransaction transaction = manager.beginTransaction();
        transaction.setReorderingAllowed(true);
        Fragment target = manager.findFragmentByTag(TAGS[index]);
        if (target == null) {
            target = createFragment(index);
            transaction.add(R.id.fragment_container, target, TAGS[index]);
        } else {
            transaction.show(target);
        }
        for (int i = 0; i < TAGS.length; i++) {
            if (i == index) {
                continue;
            }
            Fragment fragment = manager.findFragmentByTag(TAGS[i]);
            if (fragment != null) {
                transaction.hide(fragment);
            }
        }
        boolean stateSaved = manager.isStateSaved();
        if (stateSaved) {
            transaction.commitAllowingStateLoss();
        } else {
            transaction.commitNow();
        }
        if (!stateSaved) {
            Fragment shown = manager.findFragmentByTag(TAGS[index]);
            if (shown != null) {
                animateTabIn(shown.getView());
            }
        }

        // More has no appearance button: the Appearance tab is one tap away in
        // the dock, so the theme chip would be a second door to the same room.
        View themeBtn = toolbar == null ? null : toolbar.findViewById(R.id.action_theme_button);
        if (themeBtn != null) {
            themeBtn.setVisibility(index == TAB_MORE ? View.GONE : View.VISIBLE);
        }

        // The refresh action belongs to the Updates grid only.
        MenuItem refreshAction = toolbar == null ? null
                : toolbar.getMenu().findItem(R.id.action_refresh_updates);
        if (refreshAction != null) {
            refreshAction.setVisible(index == TAB_UPDATES);
        }

        // Activity and Settings sit under More, so the bar keeps More selected.
        int navIndex = Math.min(index, TAB_MORE);
        if (bottomNav != null) {
            bottomNav.setSelectedTab(navIndex, changed);
        }
        applyAccent();
        updateBackNavigation(index);
        Ui.glowCards(findViewById(R.id.fragment_container));

        if (!stateSaved) {
            Fragment shown = manager.findFragmentByTag(TAGS[index]);
            if (shown instanceof Refreshable && shown.isAdded()) {
                ((Refreshable) shown).onShown();
            }
        }
    }

    /** Shared tab transition: elegant, satisfying (suite tuning). */
    private void animateTabIn(@Nullable View view) {
        if (view == null) {
            return;
        }
        String mode = Motion.profile(this);
        view.animate().cancel();
        if (Motion.REDUCED.equals(mode)) {
            view.setAlpha(1f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setTranslationY(0f);
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        view.setAlpha(0f);
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.setTranslationY(8f * density);
        // The window animation in hub_enter.xml, exactly: 200ms, decelerate
        // quint, fade + 8dp rise. One motion for tabs and Activities alike.
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(200L)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2.5f))
                .start();
    }

    private void updateBackNavigation(int index) {
        if (index > TAB_MORE) {
            toolbar.setNavigationIcon(R.drawable.ic_arrow_back);
            if (toolbar.getNavigationIcon() != null) {
                toolbar.getNavigationIcon().mutate().setTint(onSurfaceColor());
            }
            toolbar.setNavigationContentDescription(R.string.action_back_more);
            toolbar.setNavigationOnClickListener(v -> selectTab(TAB_MORE));
            subScreenBack.setEnabled(true);
        } else {
            toolbar.setNavigationIcon((Drawable) null);
            toolbar.setNavigationContentDescription(null);
            toolbar.setNavigationOnClickListener(null);
            subScreenBack.setEnabled(false);
        }
    }

    private void tintMenuIcon() {
        // Glyph ink follows the bar's luminance (light bar -> dark ink), so the
        // menu can never vanish in either mode.
        int tint = onSurfaceColor();
        for (int i = 0; i < toolbar.getMenu().size(); i++) {
            MenuItem item = toolbar.getMenu().getItem(i);
            if (item == null || item.getIcon() == null) {
                continue;
            }
            Drawable icon = item.getIcon().mutate();
            icon.setTint(tint);
            item.setIcon(icon);
        }
    }

    private static int topLevelIndexOf(int itemId) {
        if (itemId == R.id.nav_playground) {
            return TAB_PLAYGROUND;
        }
        if (itemId == R.id.nav_tools) {
            return TAB_TOOLS;
        }
        if (itemId == R.id.nav_updates) {
            return TAB_UPDATES;
        }
        if (itemId == R.id.nav_more) {
            return TAB_MORE;
        }
        if (itemId == R.id.nav_home) {
            return TAB_HOME;
        }
        return -1;
    }

    private static int clamp(int tab) {
        if (tab < 0) {
            return TAB_HOME;
        }
        return Math.min(tab, TAGS.length - 1);
    }
}
