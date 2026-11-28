# Web Matrix 2026 — Fixed Android Studio Source Code

## What Was Fixed:
1. **SmartLink Redirect & Scheme Engine (`SmartWebViewConfigurator.kt`)**:
   - Fixed `net::ERR_CONNECTION_RESET` and `net::ERR_UNKNOWN_URL_SCHEME` when loading Monetag, Adsterra, Gigapub, and HilltopAds SmartLinks.
   - Intercepts `window.open()` / `target="_blank"` popups inside the same WebView slot so multi-hop ad chains never stall on blank screens.
   - Properly configures viewport scaling and real Chrome User-Agents across **Responsive**, **Compact View**, **Mobile (360x800)**, and **Desktop (1280x800)** modes.
   - Enables Third-Party Cookies, DOM Storage, Mixed Content, and intermediate SSL redirect handling.

2. **1 Unique IP Per Tab (`LocalProxyRelay.kt` + `MainActivity.kt`)**:
   - Each tab/slot starts its own local HTTP/CONNECT tunnel relay (`127.0.0.1:port`) bound to a distinct upstream SOCKS5 or HTTP proxy (`host:port` or `host:port:user:pass`) from your proxy pool.
   - Prevents DNS leaks by resolving domain names remotely over SOCKS5 (`ATYP = 0x03`).
   - Automatically rotates unique IPs across all open tabs based on your `IP ROTATE (SEC)` timer.

## How to Build `.apk` in Android Studio:
1. Extract `WebMatrix2026_Fixed_Source.zip`.
2. Open **Android Studio** -> **Open** -> select the extracted `WebMatrix2026_Fixed` folder.
3. Wait for Gradle sync to finish.
4. Click **Build** -> **Build Bundle(s) / APK(s)** -> **Build APK(s)**.
