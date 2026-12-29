#!/usr/bin/env python3
"""Unbolt Hub desktop — the Hub APK's bundled site, served locally.

The Hub APK is a hybrid: native chrome around a WebView that loads its own
``assets/site``. This desktop shell serves that exact asset tree, so the
content is byte-for-byte the APK's, not a re-implementation.
"""
from __future__ import annotations

import json
import os
import sys
import threading
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SITE = Path(os.environ.get("UNBOLT_HUB_SITE",
                           str(Path(__file__).resolve().parents[1] / "app/src/main/assets/site")))


class Handler(SimpleHTTPRequestHandler):
    def __init__(self, *a, **kw):
        super().__init__(*a, directory=str(SITE), **kw)

    def log_message(self, fmt, *args):
        pass

    def end_headers(self):
        # Defense-in-depth for the bundled site served over localhost.
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header(
            "Content-Security-Policy",
            "default-src 'self' data: blob: https:; "
            "script-src 'self' 'unsafe-inline' https:; "
            "style-src 'self' 'unsafe-inline' https:; "
            "img-src 'self' data: blob: https:; "
            "connect-src 'self' https:; "
            "font-src 'self' data: https:; "
            "object-src 'none'; base-uri 'self'; frame-ancestors 'none'",
        )
        super().end_headers()

    def _json(self, obj):
        body = json.dumps(obj).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        p = self.path.split("?")[0]
        if p == "/__counter__":
            return self._json({"total": 0, "today": 0})
        if p == "/__downloads__":
            return self._json({"files": {}})
        return super().do_GET()

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        self.rfile.read(n)
        return self._json({"ok": True})


def main() -> int:
    from PySide6.QtCore import QEvent, QObject, QTimer, QUrl
    from PySide6.QtGui import QIcon
    from PySide6.QtWebEngineCore import QWebEnginePage, QWebEngineSettings
    from PySide6.QtWebEngineWidgets import QWebEngineView
    from PySide6.QtWidgets import QApplication, QMainWindow

    index = SITE / "index.html"
    if not index.is_file():
        print(f"missing bundled site: {index}", file=sys.stderr)
        return 2

    srv = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    port = srv.server_address[1]
    threading.Thread(target=srv.serve_forever, daemon=True).start()

    app = QApplication(sys.argv)
    app.setApplicationName("Unbolt Hub")
    win = QMainWindow()
    win.setWindowTitle("Unbolt Hub")
    class _HubPage(QWebEnginePage):
        def acceptNavigationRequest(self, url, nav_type, is_main_frame):
            if not is_main_frame:
                return True
            s = (url.scheme() or "").lower()
            if s in ("data", "blob", "about"):
                return True
            if s in ("http", "https") and url.host() == "127.0.0.1":
                return True
            if s in ("https", "http", "mailto"):
                try:
                    from PySide6.QtGui import QDesktopServices
                    QDesktopServices.openUrl(url)
                except Exception:
                    pass
            return False

    view = QWebEngineView(win)
    page = _HubPage(view)
    view.setPage(page)
    settings = page.settings()
    settings.setAttribute(QWebEngineSettings.LocalContentCanAccessRemoteUrls, False)
    settings.setAttribute(QWebEngineSettings.LocalContentCanAccessFileUrls, False)
    settings.setAttribute(QWebEngineSettings.AllowRunningInsecureContent, False)
    settings.setAttribute(QWebEngineSettings.JavascriptCanOpenWindows, False)
    settings.setAttribute(QWebEngineSettings.AllowWindowActivationFromJavaScript, False)

    def fit():
        try:
            # The site is built for a 1100 px desktop column. Dividing by a
            # phone width (640) scaled a 1720 px window to 2.4x, which is why
            # the desktop app read as "way too zoomed in".
            view.setZoomFactor(max(0.9, min(1.25, view.width() / 1100.0)))
        except Exception:
            pass

    class Fit(QObject):
        def eventFilter(self, obj, ev):
            if ev.type() == QEvent.Type.Resize:
                QTimer.singleShot(0, fit)
            return False

    f = Fit(view)
    view.installEventFilter(f)
    QTimer.singleShot(0, fit)
    view.setUrl(QUrl(f"http://127.0.0.1:{port}/index.html"))
    win.setCentralWidget(view)
    win.resize(1180, 900)
    ico = Path(__file__).resolve().parent / "unbolt.png"
    if ico.is_file():
        win.setWindowIcon(QIcon(str(ico)))
    win.showMaximized()
    rc = app.exec()
    srv.shutdown()
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
