// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.unbolt.hub.BuildConfig;
import com.unbolt.hub.HubApp;
import com.unbolt.hub.R;
import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.core.ThemeAccent;
import com.unbolt.hub.core.ThemePreset;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Appearance — PolyQon's own Appearance page, loaded as-is.
 *
 * <p>The markup, the stylesheet and the preset engine in {@code assets/appearance/}
 * are copied from PolyQon's Appearance tab rather than re-implemented in native
 * views: parity by construction beats parity by eye. Only the
 * App icon card differs, because it must show Hub's four launcher icons.
 *
 * <p>{@link Bridge} is the only path from the page to the app: it reads and writes
 * {@link Prefs}, so the shell and the page can never disagree.
 */
public class AppearanceFragment extends Fragment implements Refreshable {

    private WebView web;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        Context context = requireContext();
        try {
            web = new WebView(context);
        } catch (RuntimeException e) {
            // No WebView provider on this device (Rabbit R1): the picker page
            // cannot render, so say so instead of crashing.
            android.util.Log.w("Appearance", "WebView unavailable: " + e);
            android.widget.TextView tv = new android.widget.TextView(context);
            tv.setText(com.unbolt.hub.R.string.site_web_unavailable);
            tv.setGravity(android.view.Gravity.CENTER);
            int pad = Math.round(24 * tv.getResources().getDisplayMetrics().density);
            tv.setPadding(pad, pad, pad, pad);
            return tv;
        }
        web.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.setBackgroundColor(0x00000000);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        // The bridge below is powerful (it changes the launcher icon and theme), so the
        // WebView may only ever render the bundled page: file-origin pages get no network
        // or cross-origin access, and navigation away from the asset is refused. Without
        // the client, any link or redirect would hand the bridge to a remote page.
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest req) {
                android.net.Uri u = req.getUrl();
                String path = u.getPath() == null ? "" : u.getPath();
                return !("file".equals(u.getScheme())
                        && path.startsWith("/android_asset/appearance/"));
            }
        });
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.addJavascriptInterface(new Bridge(), "HubAppearance");
        web.loadUrl("file:///android_asset/appearance/index.html?v=" + BuildConfig.VERSION_CODE);
        return web;
    }

    @Override
    public void onDestroyView() {
        if (web != null) {
            web.loadUrl("about:blank");
            web.destroy();
            web = null;
        }
        super.onDestroyView();
    }

    /** The page's only door into the app. Every value is a Prefs read or write. */
    public class Bridge {

        /** Everything the page needs to paint itself. */
        @JavascriptInterface
        public String state() {
            Context c = requireContext();
            try {
                JSONObject out = new JSONObject();
                out.put("preset", Prefs.preset(c));
                out.put("icon", Prefs.launcherIcon(c));
                out.put("motion", Prefs.motionProfile(c));
                out.put("night", ThemePreset.isNight(c));
                out.put("accent", Prefs.accentScheme(c));
                boolean night = ThemePreset.isNight(c);
                JSONArray accents = new JSONArray();
                JSONObject neutral = new JSONObject();
                neutral.put("id", ThemeAccent.DEFAULT);
                neutral.put("hex", hex(ThemePreset.current(c).colors(c).primary));
                accents.put(neutral);
                for (String id : ThemeAccent.ids()) {
                    JSONObject dot = new JSONObject();
                    dot.put("id", id);
                    dot.put("hex", hex(ThemeAccent.primary(id, night)));
                    accents.put(dot);
                }
                out.put("accents", accents);
                JSONObject corner = new JSONObject();
                for (ThemePreset preset : ThemePreset.all()) {
                    corner.put(preset.id, Math.round(preset.cornerDp * Prefs.cornerScale(c, preset.id)));
                }
                out.put("corner", corner);
                return out.toString();
            } catch (Exception ignored) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void setIcon(String id) {
            Prefs.setLauncherIcon(requireContext(), id);
        }

        @JavascriptInterface
        public void setPreset(String id) {
            Prefs.setPreset(requireContext(), id);
            recreateShell();
        }

        /** px comes from PolyQon's slider; the shell stores a multiplier per preset. */
        @JavascriptInterface
        public void setCorner(String presetId, String px) {
            ThemePreset preset = ThemePreset.byId(presetId);
            int value = 0;
            try {
                value = Integer.parseInt(px);
            } catch (Exception ignored) {
            }
            float base = preset == null ? 24f : preset.cornerDp;
            Prefs.setCornerScale(requireContext(), presetId, value / base);
        }

        @JavascriptInterface
        public void setAccent(String id) {
            Prefs.setAccentScheme(requireContext(), id == null || id.isEmpty() ? ThemeAccent.DEFAULT : id);
            recreateShell();
        }

        @JavascriptInterface
        public void setMotion(String id) {
            Prefs.setMotionProfile(requireContext(), id);
        }

        @JavascriptInterface
        public void apply() {
            recreateShell();
        }

        @JavascriptInterface
        public void reset() {
            Context c = requireContext();
            Prefs.setCornerScale(c, Prefs.preset(c), 1f);
            Prefs.setAccentScheme(c, ThemeAccent.DEFAULT);
            Prefs.setMotionProfile(c, "auto");
            Prefs.setLauncherIcon(c, "original");
            recreateShell();
        }

        private void recreateShell() {
            if (!isAdded()) {
                return;
            }
            HubApp.applyTheme(requireContext());
            requireActivity().runOnUiThread(() -> requireActivity().recreate());
        }

        private String hex(int color) {
            return String.format("#%06x", color & 0xFFFFFF);
        }
    }

    @Override
    public void onShown() {
        if (web != null) {
            web.reload();
        }
    }
}
