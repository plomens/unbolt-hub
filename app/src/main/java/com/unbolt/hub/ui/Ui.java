// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

import com.unbolt.hub.R;

import java.util.Locale;

/** Small shared UI helpers so chips, badges and accents stay consistent. */
public final class Ui {

    /** Called after a disclosure row changes state, so callers can persist it. */
    public interface ToggleListener {
        void onToggle(boolean expanded);
    }

    private static int accentColor = 0xFF6F8CFF;

    private Ui() {
    }

    public static void setAccent(int colour) {
        accentColor = colour;
    }

    public static void chip(TextView view, int foreground, int background) {
        view.setTextColor(foreground);
        view.setTypeface(Typeface.MONOSPACE);
        view.setBackgroundTintList(ColorStateList.valueOf(background));
    }

    /** Quiet monospace status line: no pill, so it never squeezes the title. */
    public static void caption(TextView view) {
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextColor(surfaceVariant(view));
    }

    public static void badge(TextView view, int colour, String letter) {
        view.setText(letter);
        view.setTextColor(Color.WHITE);
        // The initial is decorative; the adjacent title is the accessible name.
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Drawable background = view.getBackground();
        if (background != null) {
            background.setTint(colour);
        }
    }

    public static int withAlpha(int colour, int alpha) {
        return ColorUtils.setAlphaComponent(colour, alpha);
    }

    public static int surfaceVariant(View view) {
        return MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
    }

    public static int onSurface(View view) {
        return MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurface, Color.BLACK);
    }

    public static int secondary(View view) {
        return MaterialColors.getColor(view, com.google.android.material.R.attr.colorSecondary, Color.GREEN);
    }

    public static int tertiary(View view) {
        return MaterialColors.getColor(view, com.google.android.material.R.attr.colorTertiary, Color.MAGENTA);
    }

    public static int primary(Context context) {
        return MaterialColors.getColor(context,
                androidx.appcompat.R.attr.colorPrimary, 0xFF3787FF);
    }

    /** Elevation and shadow strengths of the lit-card treatment (Manager: 10 dp). */
    private static final float CARD_ELEVATION_DP = 12f;
    /** How far the card fill leans toward its accent (0..1). */
    private static final float CARD_TINT = 0.06f;
    private static final float SURFACE_ELEVATION_DP = 6f;
    /** Manager's lit-card values, exactly: border 0.38 + 0.46 at full strength,
     *  spot shadow 0.30, ambient 0.12, elevation 10 dp. The Tools tab used to
     *  carry a much heavier 0.67 border with 0.90 / 0.71 shadows, which is why
     *  its cards read as a different design. */
    private static final int STROKE_ALPHA = 0xD6;
    private static final int SPOT_ALPHA = 0x73;
    private static final int AMBIENT_ALPHA = 0x33;

    /** Apply the shared Unbolt riser to one card, in the preset's accent. */
    public static void glowCard(View view) {
        if (view == null) {
            return;
        }
        GlowCardDrawable existing = glowOf(view);
        if ((existing != null && existing.isPinned()) || isPinned(view)) {
            // A section accent set on purpose survives tree-wide glow passes.
            return;
        }
        glowCard(view, accentOf(view), false);
    }

    /** True when the card carries a per-item accent set via {@link #glowCard(View, int)}. */
    private static boolean isPinned(View view) {
        Object tag = view.getTag(R.id.hub_card_pinned);
        return Boolean.TRUE.equals(tag);
    }

    /**
     * Apply the accent halo, tinted elevation shadow and travelling beam to one
     * surface. Material cards also get the shared radius and the accent border;
     * a plain surface (the hero panels) only gets the shadow and the halo layer.
     */
    public static void glowCard(View view, int accent) {
        glowCard(view, accent, true);
    }

    /** The real card inside a CardHalo wrapper, or the view itself. */
    private static View findGlowCard(android.view.ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c instanceof GlowCard) return c;
            if (c instanceof android.view.ViewGroup) {
                View n = findGlowCard((android.view.ViewGroup) c);
                if (n != null) return n;
            }
        }
        return null;
    }

    public static View cardOf(View item) {
        if (item instanceof GlowCard) return item;
        if (item instanceof android.view.ViewGroup) {
            View g = findGlowCard((android.view.ViewGroup) item);
            if (g != null) return g;
        }
        if (item instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) item;
            if (group.getChildCount() > 0 && item.getBackground() instanceof CardHalo) {
                return group.getChildAt(0);
            }
        }
        return item;
    }

private static void glowCard(View view, int accent, boolean pinned) {
        if (view == null) {
            return;
        }
        // No foreground halo layer. It painted a second outline inside the card
        // border; cards now use only their own stroke, tinted fill and shadow.
        if (view instanceof GlowCard) {
            // GlowCard paints its own fill, outline and bloom — it only needs the accent.
            ((GlowCard) view).setAccent(accent,
                    MaterialColors.getColor(view, com.google.android.material.R.attr.colorSurface));
            return;
        }
        if (view instanceof MaterialCardView) {
            MaterialCardView card = (MaterialCardView) view;
            float radius = com.unbolt.hub.core.ThemePreset.cardRadiusPx(view.getContext());
            card.setRadius(Math.round(radius));
            card.setCardElevation(dp(view, CARD_ELEVATION_DP));
            card.setStrokeWidth(Math.max(1, Math.round(dp(view, 1.5f))));
            card.setStrokeColor(ColorStateList.valueOf(withAlpha(accent, 0xE0)));
            // Opaque fill, not a 9% tint: a translucent card let the page show through
            // and the content block read as a dark rectangle inside the border.
            // The base is the themed surface, so light mode gets a light card.
            card.setCardBackgroundColor(ColorStateList.valueOf(blend(
                    MaterialColors.getColor(view, com.google.android.material.R.attr.colorSurface),
                    accent, 0.10f)));
        } else {
            view.setElevation(dp(view, SURFACE_ELEVATION_DP));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.setOutlineSpotShadowColor(withAlpha(accent, SPOT_ALPHA));
            view.setOutlineAmbientShadowColor(withAlpha(accent, AMBIENT_ALPHA));
        }
        if (pinned) {
            // Mark the card so the tree-wide pass in glowCard(View) leaves this
            // per-item accent alone instead of re-tinting it to the theme accent.
            view.setTag(R.id.hub_card_pinned, Boolean.TRUE);
        }
    }

    /**
     * The accent every lit card uses: the theme's primary, which the preset
     * overlay in {@code ThemePreset.apply} re-points on every theme switch, with
     * the preset palette as a fallback when the attribute is missing.
     */
    /** Linear blend of two opaque colours; k = 0 gives a, k = 1 gives b. */
    private static int blend(int a, int b, float k) {
        k = Math.max(0f, Math.min(1f, k));
        int r = Math.round(android.graphics.Color.red(a) * (1 - k) + android.graphics.Color.red(b) * k);
        int g = Math.round(android.graphics.Color.green(a) * (1 - k) + android.graphics.Color.green(b) * k);
        int bl = Math.round(android.graphics.Color.blue(a) * (1 - k) + android.graphics.Color.blue(b) * k);
        return android.graphics.Color.rgb(r, g, bl);
    }

    /**
     * The dock's five section colours, in dock order: Home blue, Playground
     * purple, Tools cyan, Updates green, More gold. Cards and icons inside a
     * section use its own colour so a tab reads as one family instead of grey
     * rows on a navy surface.
     */
    public static int sectionAccent(android.content.Context context, int index) {
        int[] ids = {
                R.color.uf_accent, R.color.uf_purple, R.color.uf_cyan,
                R.color.uf_green, R.color.uf_gold
        };
        int i = Math.max(0, Math.min(ids.length - 1, index));
        return androidx.core.content.ContextCompat.getColor(context, ids[i]);
    }

    /**
     * Brand colour for a product name or package, so every card carries the
     * colour of the thing it represents instead of one flat section hue.
     */
    /** Bright row palette for the More list — the hues the toy cards use. */
    public static int moreRowAccent(int index) {
        int[] palette = {0xFF6F8CFF, 0xFFB07CFF, 0xFF4FD8E8, 0xFF4ADE80, 0xFFFFC24D};
        return palette[Math.floorMod(index, palette.length)];
    }

    public static int accentForName(android.content.Context context, String name) {
        String k = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        if (k.contains("manager")) return 0xFFC49BFF;
        if (k.contains("xposed")) return 0xFF30D158;
        if (k.contains("polyqon")) return 0xFF3787FF;
        if (k.contains("home")) return 0xFFFFB84D;
        if (k.contains("rootforge")) return 0xFFFF6A3D;
        if (k.contains("orbit")) return 0xFF8B5CF6;
        if (k.contains("hub")) return 0xFF4F6BDB;
        return 0;
    }

    /**
     * Family accent at {@code index} of {@code total}: the same five-colour
     * spectrum Playground's grid walks, so every list in the app shares one
     * accent source.
     */
    private static final int[] FAMILY_ACCENTS = {
            R.color.uf_accent, R.color.uf_purple, R.color.uf_cyan,
            R.color.uf_green, R.color.uf_gold
    };

    public static int familyAccent(android.content.Context context, int index, int total) {
        int n = FAMILY_ACCENTS.length - 1;
        float t = total <= 0 ? 0f : Math.max(0f, Math.min(1f, index / (float) total));
        float scaled = t * n;
        int i = Math.min(n - 1, (int) Math.floor(scaled));
        float f = scaled - i;
        int a = androidx.core.content.ContextCompat.getColor(context, FAMILY_ACCENTS[i]);
        int b = androidx.core.content.ContextCompat.getColor(context, FAMILY_ACCENTS[i + 1]);
        return androidx.core.graphics.ColorUtils.blendARGB(a, b, f);
    }

    public static int accentOf(View view) {
        // Manual accent scheme wins, else the selected preset's primary.
        return com.unbolt.hub.core.ThemeAccent.accent(view.getContext());
    }

    /** The glow layer already installed on a view, if any. */
    @Nullable
    private static GlowCardDrawable glowOf(View view) {
        Drawable foreground = view.getForeground();
        if (foreground instanceof GlowCardDrawable) {
            return (GlowCardDrawable) foreground;
        }
        if (foreground instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) foreground;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) {
                Drawable layer = layers.getDrawable(i);
                if (layer instanceof GlowCardDrawable) {
                    return (GlowCardDrawable) layer;
                }
            }
        }
        return null;
    }

    /**
     * Wire a summary row to a body that can be expanded or collapsed. The row
     * stays focusable and announces its state for screen readers.
     */
    public static void disclosure(View header, View content, View chevron, boolean expanded) {
        disclosure(header, content, chevron, expanded, null);
    }

    public static void disclosure(View header, View content, View chevron, boolean expanded,
                                  @Nullable ToggleListener listener) {
        if (header == null || content == null) {
            return;
        }
        header.setClickable(true);
        header.setFocusable(true);
        setDisclosureState(header, content, chevron, expanded);
        header.setOnClickListener(v -> {
            boolean next = content.getVisibility() != View.VISIBLE;
            setDisclosureState(header, content, chevron, next);
            if (listener != null) {
                listener.onToggle(next);
            }
            header.announceForAccessibility(header.getContext().getString(
                    next ? R.string.disclosure_expanded : R.string.disclosure_collapsed));
        });
    }

    /** True when the user has not asked the system to remove animations. */
    public static boolean animatorsEnabled() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled();
    }

    /** Change an existing disclosure in place, keeping the chevron and a11y state in sync. */
    public static void setDisclosureState(View header, View content, View chevron, boolean expanded) {
        if (content != null) {
            content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        }
        if (chevron != null) {
            float rotation = expanded ? 90f : 0f;
            // The Hub's own motion profile wins too: Reduced never tweens.
            boolean animatorsEnabled = animatorsEnabled()
                    && !Motion.REDUCED.equals(Motion.profile(chevron.getContext()));
            if (animatorsEnabled) {
                chevron.animate().rotation(rotation).setDuration(160)
                        .setInterpolator(new DecelerateInterpolator()).start();
            } else {
                chevron.animate().cancel();
                chevron.setRotation(rotation);
            }
        }
        if (header != null) {
            ViewCompat.setStateDescription(header,
                    header.getContext().getString(expanded
                            ? R.string.disclosure_expanded : R.string.disclosure_collapsed));
        }
    }

    /** Recursively light up every MaterialCardView under a root. */
    /** Reset per screen so exactly one card gets the travelling beam. */
    private static int sweepSlot;

    public static void glowCards(View root) {
        sweepSlot = 0;
        if (root == null) {
            return;
        }
        lightCards(root);
        GlowDriver.start(root.getContext());
    }

    private static void lightCards(View root) {
        if (root instanceof MaterialCardView) {
            glowCard(root);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                lightCards(group.getChildAt(i));
            }
        }
    }

    private static float dp(View view, float value) {
        return value * view.getResources().getDisplayMetrics().density;
    }

    public static String firstLetter(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "?";
        }
        return value.trim().substring(0, 1).toUpperCase(Locale.US);
    }


    /** Float the top and bottom cards inside the real system-bar/cutout insets. */
    public static void padFloatingBars(Activity activity, View top, View bottom) {
        View root = activity.findViewById(android.R.id.content);
        if (root == null || top == null || bottom == null) return;
        ViewGroup.MarginLayoutParams topLp = (ViewGroup.MarginLayoutParams) top.getLayoutParams();
        ViewGroup.MarginLayoutParams bottomLp = (ViewGroup.MarginLayoutParams) bottom.getLayoutParams();
        int topBase = topLp.topMargin;
        int bottomBase = bottomLp.bottomMargin;
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            topLp.topMargin = topBase + bars.top;
            top.setLayoutParams(topLp);
            bottomLp.bottomMargin = bottomBase + bars.bottom;
            bottom.setLayoutParams(bottomLp);
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    /** Pad the app bar and bottom nav with real system-bar/cutout insets. */
    public static void padSystemBars(Activity activity, View top, View bottom) {
        View root = activity.findViewById(android.R.id.content);
        if (root == null) return;
        int topInsetStart = top == null ? 0 : top.getPaddingTop();
        int bottomInsetStart = bottom == null ? 0 : bottom.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            if (top != null) {
                top.setPadding(top.getPaddingLeft(), topInsetStart + bars.top,
                        top.getPaddingRight(), top.getPaddingBottom());
            }
            if (bottom != null) {
                bottom.setPadding(bottom.getPaddingLeft(), bottom.getPaddingTop(),
                        bottom.getPaddingRight(), bottomInsetStart + bars.bottom);
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }
}
