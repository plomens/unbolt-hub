// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.ui;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.unbolt.hub.BuildConfig;
import com.unbolt.hub.R;

/**
 * Renders a bundled page from {@code assets/site} inside the native shell.
 *
 * <p>Hub is a hybrid: the toolbar, chips, root pill and
 * dock stay native, while the site's content is the single source of truth. Only
 * {@code file:///android_asset/site/…} navigation stays inside; every other URL is
 * handed to the browser so the WebView never becomes a general browser.
 */
public class SiteFragment extends Fragment {

    /** True while the powerful pack bridges are attached (bundled content only). */
    private boolean packBridges = false;

    private static final String ARG_PATH = "sitePath";
    private static final String BASE = "file:///android_asset/site/";

    private WebView web;
    /** Path inside the site that this fragment shows, e.g. "index.html". */
    private String livePath = "index.html";

    public static SiteFragment newInstance(String path) {
        SiteFragment f = new SiteFragment();
        Bundle b = new Bundle();
        b.putString(ARG_PATH, path);
        f.setArguments(b);
        return f;
    }

    /**
     * Reads the applier out of assets and runs it after each page load. The script is a real
     * file (assets/hub-design.js) so it can be reviewed, rather than a string buried in Java.
     */
    private void injectDesignPack(WebView view) {
        injectAsset(view, "hub-design.js");
    }

    /**
     * The Design packs row in the site rail. The rail is built by the site's own site.js, which
     * is copied from the site repo on every build — an edit there would be overwritten and would
     * leak a Hub-only page into the public site, so Hub adds the row itself after each load.
     */
    private void injectShelfNav(WebView view) {
        injectAsset(view, "hub-shelf-nav.js");
    }

    private void injectAsset(WebView view, String name) {
        try {
            java.io.InputStream in = requireContext().getAssets().open(name);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            view.evaluateJavascript(out.toString("UTF-8"), null);
            // One line of evidence: does the page see the bridge, is dev mode on, and did the
            // pack reach the reader? Never log pack contents.
        } catch (Exception ignored) {
            // No applier asset: the page keeps the site's own theme.
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View root;
        try {
            root = inflater.inflate(R.layout.fragment_site, container, false);
        } catch (RuntimeException e) {
            // Devices without a WebView provider (Rabbit R1 ships the package
            // but selects none) throw from the WebView constructor during
            // inflation. Nothing can render into it there, so show a quiet
            // placeholder instead of taking the whole app down.
            android.util.Log.w("SiteFragment", "WebView unavailable: " + e);
            android.widget.TextView tv = new android.widget.TextView(inflater.getContext());
            tv.setText(R.string.site_web_unavailable);
            tv.setGravity(android.view.Gravity.CENTER);
            int pad = Math.round(24 * tv.getResources().getDisplayMetrics().density);
            tv.setPadding(pad, pad, pad, pad);
            return tv;
        }
        web = root.findViewById(R.id.site_web);
        // Inspected over CDP in debug builds only; a release APK must not expose its WebView.
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // A download link inside the embedded site (APK, deb, loader, boot pack)
        // has no WebView download path of its own: hand the URL to the system
        // handler (browser / DownloadManager) instead of doing nothing.
        web.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {
            }
        });
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setAllowFileAccess(true); // required for file:///android_asset bundled pages
        s.setAllowContentAccess(false);
        // Bundled pages are local files; no page may read other file:// origins.
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        // Bundled pages change with every build; never serve a cached copy.
        // Live pages use normal caching (fast return visits); only the bundled
        // offline copy needs the no-cache mode.
        // The bundled tree is re-synced every build, so a cached stylesheet can lag a
        // release behind (the burger sat un-centred after its CSS shipped). Read the
        // local copy fresh instead of trusting the WebView cache.
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.clearCache(true);
        @SuppressWarnings("deprecation")
        android.webkit.WebSettings.RenderPriority high =
                android.webkit.WebSettings.RenderPriority.HIGH;
        s.setRenderPriority(high);
        // Follow the active preset's light/dark palette: a dark-only fill left the WebView
        // navy during overscroll and on transparent pages when the shell was in light mode.
        web.setBackgroundColor(com.unbolt.hub.core.ThemePreset.current(requireContext())
                .colors(requireContext()).background);
        // Design packs: the page reads the installed .ubpack through this bridge and
        // hub-design.js writes the tokens onto the CSS variables the site already uses.
        // These bridges are ONLY attached for bundled (offline) content. Remote site
        // content must never be able to invoke local pack filesystem/bridge methods.
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                // The site's skip-link sits off-screen and slides in on :focus, which
                // the WebView triggers on load. Pin it back off-screen instead of
                // removing it, so keyboard users on the web are unaffected.
                view.evaluateJavascript(
                        "(function(){var d=document.documentElement;" +
                        // Home is the website, chrome and all: the burger
                        // must open the site's own rail, so do not hide the site header.
                        "d.classList.remove('unbolt-hub');" +
                        "var s=document.createElement('style');" +
                        "s.textContent='.skip-link,.skip-link:focus,.skip-link:active" +
                        "{position:fixed!important;left:-9999px!important;top:0!important}" +
                        // Glass and continuous CSS sweeps are expensive in a
                        // WebView on a phone: the apps use solid surfaces.
                        "*,*::before,*::after{backdrop-filter:none!important;" +
                        "-webkit-backdrop-filter:none!important;animation-duration:0.001ms!important;" +
                        "animation-iteration-count:1!important;transition-duration:.01ms!important}';" +
                        "(document.head||document.documentElement).appendChild(s);})()", null);
                injectDesignPack(view);
                injectShelfNav(view);
                // Light/dark parity: the embedded site follows the app mode.
                boolean light = !com.unbolt.hub.core.ThemePreset.isNight(requireContext());
                view.evaluateJavascript("window.__hubSkin='" + (light ? "light" : "dark") + "';", null);
                injectAsset(view, "hub-skin.js");
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req,
                                        android.webkit.WebResourceError error) {
                // The live page failed to load: fall back to the copy in the APK.
                // The pack bridges are attached here and only here, so remote
                // content can never reach local pack storage.
                if (req != null && req.isForMainFrame()) {
                    // Play build: no bundled site ships there (the offline
                    // copy is a rooting/unlock guide), so there is nothing to fall
                    // back to. The WebView keeps its error page; never attach the
                    // pack bridges to remote content just to load a missing file.
                    if (BuildConfig.PLAY_BUILD) {
                        return;
                    }
                    if (!packBridges) {
                        packBridges = true;
                        try {
                            view.addJavascriptInterface(new com.unbolt.hub.DesignPackBridge(
                                    requireContext().getApplicationContext()), "HubDesign");
                            view.addJavascriptInterface(new com.unbolt.hub.DesignPackStore(
                                    requireContext().getApplicationContext()), "HubPacks");
                        } catch (Throwable ignored) {
                        }
                    }
                    String path = livePath == null || livePath.isEmpty() ? "index.html" : livePath;
                    view.loadUrl(BASE + path + "?v=" + BuildConfig.VERSION_CODE);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u == null) return true;
                String url = u.toString();
                // Live site: stay inside the WebView so the whole suite site is
                // explorable here and is always the current published version.
                if ("http".equals(u.getScheme()) || "https".equals(u.getScheme())) {
                    String host = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.US);
                    boolean trusted = host.equals("getyahrootback.com") || host.endsWith(".getyahrootback.com")
                            || host.equals("unbolt.dev") || host.endsWith(".unbolt.dev");
                    // Bundled pages have the pack bridges attached; never let them
                    // navigate into remote content with those bridges live.
                    if (trusted && !packBridges) {
                        return false;
                    }
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable ignored) {
                    }
                    return true;
                }
                // Bundled pages use absolute links (/devices/, /downloads/ ...).
                // Under file:// those resolve to file:///devices/ and used to be
                // pushed out to the browser. Map them back into the bundle.
                if ("file".equals(u.getScheme())) {
                    if (url.startsWith(BASE)) {
                        // Directory links need an explicit index.html in a file://
                        // WebView; otherwise the rail throws ERR_FILE_NOT_FOUND.
                        // Keep the fragment out of the path test: "downloads/#pc" is a
                        // directory link to a section, and stripping only the query turned it
                        // into "downloads/#pc/index.html" (ERR_FILE_NOT_FOUND).
                        String path = url.substring(BASE.length());
                        String hash = "";
                        int hashAt = path.indexOf('#');
                        if (hashAt >= 0) {
                            hash = path.substring(hashAt);
                            path = path.substring(0, hashAt);
                        }
                        path = path.split("\\?")[0];
                        String last = path.isEmpty() ? "" : path.substring(path.lastIndexOf('/') + 1);
                        if (!last.contains(".") && !last.isEmpty()) {
                            web.loadUrl(BASE + path + "/index.html" + hash);
                            return true;
                        }
                        return false;
                    }
                    String p = u.getPath();
                    if (p != null && p.startsWith("/") && !p.startsWith("/android_asset/")) {
                        // The bundle must resolve links like the live site does:
                        // /devices/ is a directory (serve its index.html) and
                        // /research/kernel-root is a clean URL for kernel-root.html.
                        // Without this the WebView shows ERR_FILE_NOT_FOUND.
                        String rel = p.substring(1);
                        String hash = u.getFragment() == null ? "" : "#" + u.getFragment();
                        String last = rel.isEmpty() || rel.endsWith("/") ? ""
                                : rel.substring(rel.lastIndexOf('/') + 1);
                        android.content.res.AssetManager am = requireContext().getAssets();
                        boolean isDir;
                        try {
                            String[] kids = am.list("site/" + rel);
                            isDir = kids != null && kids.length > 0;
                        } catch (Throwable e) {
                            isDir = false;
                        }
                        boolean isFile;
                        try (java.io.InputStream in = am.open("site/" + rel)) {
                            isFile = true;
                        } catch (Throwable e) {
                            isFile = false;
                        }
                        // Payloads (APKs, debs, loaders, boot packs) are not bundled:
                        // the offline mirror ships pages only. Open the real file on
                        // the live site instead of ERR_FILE_NOT_FOUND.
                        String lower = last.toLowerCase(java.util.Locale.US);
                        boolean payload = rel.startsWith("downloads/")
                                || lower.endsWith(".apk") || lower.endsWith(".deb")
                                || lower.endsWith(".exe") || lower.endsWith(".zip")
                                || lower.endsWith(".bin") || lower.endsWith(".img")
                                || lower.endsWith(".tar") || lower.endsWith(".gz")
                                || lower.endsWith(".qmg") || lower.endsWith(".elf")
                                || lower.endsWith(".iso") || lower.endsWith(".7z")
                                || lower.endsWith(".jar") || lower.endsWith(".so")
                                || lower.endsWith(".dll") || lower.endsWith(".dmg")
                                || lower.endsWith(".odx");
                        if (payload && !isFile && !isDir) {
                            web.loadUrl("https://www.getyahrootback.com/" + rel);
                            return true;
                        }
                        if (last.isEmpty() || isDir) {
                            rel = rel.endsWith("/") || rel.isEmpty() ? rel + "index.html" : rel + "/index.html";
                        } else if (!last.contains(".") && !isFile) {
                            try (java.io.InputStream in = am.open("site/" + rel + ".html")) {
                                rel = rel + ".html";
                            } catch (Throwable ignored) {
                            }
                        }
                        web.loadUrl(BASE + rel + hash);
                        return true;
                    }
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Throwable ignored) {
                }
                return true;
            }
        });
        String path = getArguments() == null ? "index.html"
                : getArguments().getString(ARG_PATH, "index.html");
        // Always ask the site first. The old code decided from
        // ConnectivityManager.getActiveNetworkInfo(), which is deprecated and can
        // report "no network" on a phone that is plainly online — the app then
        // served the bundled snapshot for every visit, which is exactly how users
        // ended up on stale pages. The bundled copy is now the
        // fallback after a real failure, never the default.
        livePath = path;
        String url = "https://www.getyahrootback.com/" + path;
        android.util.Log.i("SiteFragment", "loading " + url);
        web.loadUrl(url);
        return root;
    }

    @Override
    public void onDestroyView() {
        if (web != null) {
            web.stopLoading();
            web.setWebViewClient(null);
            web.destroy();
            web = null;
        }
        super.onDestroyView();
    }
}
