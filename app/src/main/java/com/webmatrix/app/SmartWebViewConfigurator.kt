package com.webmatrix.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.*

object SmartWebViewConfigurator {

    enum class ViewportMode(val label: String) {
        RESPONSIVE("Responsive"),
        IPHONE("iPhone (393x852)"),
        MOBILE("Mobile (360x800)"),
        COMPACT("Compact View"),
        DESKTOP("Desktop (1280x800)")
    }

    private val DESKTOP_UAS = listOf(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    )

    fun normalizeSmartLink(rawUrl: String): String {
        var url = rawUrl.trim()
        if (url.isEmpty()) return "about:blank"
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            url = "https://$url"
        }
        return url
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(
        webView: WebView,
        slotNumber: Int,
        mode: ViewportMode,
        getProfile: () -> DeviceFingerprintProfile,
        onLog: (String) -> Unit,
        onPageLoaded: (String) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        var emptyResponseRetries = 0
        val maxEmptyResponseRetries = 2

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(true)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.loadsImagesAutomatically = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true

        applyViewportAndProfile(webView, slotNumber, mode, getProfile())

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return false
                val urlStr = uri.toString()
                val scheme = uri.scheme?.lowercase() ?: ""

                if (scheme == "http" || scheme == "https") {
                    return false
                }

                if (scheme == "intent") {
                    val fallbackUrl = extractIntentFallbackUrl(urlStr)
                    if (fallbackUrl != null && (fallbackUrl.startsWith("http://") || fallbackUrl.startsWith("https://"))) {
                        onLog("Slot $slotNumber intent fallback -> $fallbackUrl")
                        view.loadUrl(fallbackUrl)
                    } else {
                        onLog("Slot $slotNumber blocked external intent scheme safely")
                    }
                    return true
                }

                onLog("Slot $slotNumber ignored non-http scheme: $scheme")
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                val currentProfile = getProfile()
                applyViewportAndProfile(view, slotNumber, mode, currentProfile)
                if (currentProfile.isRealFingerprintEnabled) {
                    view.evaluateJavascript(buildFingerprintJs(mode, currentProfile), null)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                val currentProfile = getProfile()
                applyViewportScaleOnly(view, mode)
                if (currentProfile.isRealFingerprintEnabled) {
                    view.evaluateJavascript(buildFingerprintJs(mode, currentProfile), null)
                }
                val current = url ?: ""
                if (current.isNotEmpty() && current != "about:blank") {
                    emptyResponseRetries = 0
                    onPageLoaded(current)
                }
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.proceed()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (!request.isForMainFrame) return
                val desc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    error.description?.toString() ?: "LOAD_ERROR"
                } else {
                    "LOAD_ERROR"
                }

                if (desc.contains("ERR_EMPTY_RESPONSE", ignoreCase = true) && emptyResponseRetries < maxEmptyResponseRetries) {
                    emptyResponseRetries++
                    val failedUrl = request.url?.toString()
                    val delayMs = 750L * emptyResponseRetries
                    onLog("Slot $slotNumber ERR_EMPTY_RESPONSE -> Retry #$emptyResponseRetries in ${delayMs}ms...")
                    mainHandler.postDelayed({
                        if (!failedUrl.isNullOrEmpty() && failedUrl != "about:blank") {
                            view.loadUrl(failedUrl)
                        } else {
                            view.reload()
                        }
                    }, delayMs)
                } else {
                    onLog("Slot $slotNumber error: $desc")
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val context = view?.context ?: return false
                val tempWebView = WebView(context)
                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                        val target = req.url?.toString() ?: return true
                        if (target.startsWith("http://") || target.startsWith("https://")) {
                            onLog("Slot $slotNumber popup redirect -> ${target.take(48)}...")
                            view.loadUrl(target)
                        }
                        tempWebView.destroy()
                        return true
                    }
                }
                val transport = resultMsg?.obj as? WebView.WebViewTransport
                transport?.webView = tempWebView
                resultMsg?.sendToTarget()
                return true
            }
        }
    }

    fun applyViewportAndProfile(
        webView: WebView,
        slotNumber: Int,
        mode: ViewportMode,
        profile: DeviceFingerprintProfile
    ) {
        val settings = webView.settings
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true

        when (mode) {
            ViewportMode.DESKTOP -> {
                settings.userAgentString = DESKTOP_UAS[(slotNumber - 1).coerceAtLeast(0) % DESKTOP_UAS.size]
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
            }
            ViewportMode.IPHONE -> {
                settings.userAgentString = if (profile.platform == "iPhone") {
                    profile.userAgent
                } else {
                    "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1"
                }
            }
            ViewportMode.COMPACT,
            ViewportMode.MOBILE,
            ViewportMode.RESPONSIVE -> {
                settings.userAgentString = profile.userAgent
            }
        }
        applyViewportScaleOnly(webView, mode)
    }

    private fun applyViewportScaleOnly(webView: WebView, mode: ViewportMode) {
        val settings = webView.settings
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        when (mode) {
            ViewportMode.DESKTOP -> webView.setInitialScale(55)
            ViewportMode.COMPACT -> webView.setInitialScale(85)
            ViewportMode.IPHONE -> webView.setInitialScale(95)
            ViewportMode.MOBILE -> webView.setInitialScale(100)
            ViewportMode.RESPONSIVE -> webView.setInitialScale(0)
        }
    }

    private fun buildFingerprintJs(mode: ViewportMode, profile: DeviceFingerprintProfile): String {
        val targetW = when (mode) {
            ViewportMode.DESKTOP -> 1280
            ViewportMode.IPHONE -> 393
            ViewportMode.MOBILE -> 360
            else -> profile.screenWidth
        }
        val targetH = when (mode) {
            ViewportMode.DESKTOP -> 800
            ViewportMode.IPHONE -> 852
            ViewportMode.MOBILE -> 800
            else -> profile.screenHeight
        }
        val platform = if (mode == ViewportMode.DESKTOP) "Win32" else if (mode == ViewportMode.IPHONE) "iPhone" else profile.platform
        val vendor = if (mode == ViewportMode.IPHONE) "Apple Computer, Inc." else profile.vendor
        val safeUa = profile.userAgent.replace("'", "\\'")
        val safeGpuVendor = profile.webglVendor.replace("'", "\\'")
        val safeGpuRenderer = profile.webglRenderer.replace("'", "\\'")

        return """
            (function() {
                try {
                    const define = (obj, prop, val) => {
                        try {
                            Object.defineProperty(obj, prop, { get: () => val, configurable: true });
                        } catch (e) {}
                    };
                    define(navigator, 'userAgent', '$safeUa');
                    define(navigator, 'platform', '$platform');
                    define(navigator, 'vendor', '$vendor');
                    define(navigator, 'hardwareConcurrency', ${profile.hardwareConcurrency});
                    define(navigator, 'deviceMemory', ${profile.deviceMemory});
                    define(navigator, 'webdriver', false);
                    define(window, 'devicePixelRatio', ${profile.devicePixelRatio});
                    define(screen, 'width', $targetW);
                    define(screen, 'height', $targetH);
                    define(screen, 'availWidth', $targetW);
                    define(screen, 'availHeight', $targetH);

                    if (window.WebGLRenderingContext) {
                        const origGetParam = WebGLRenderingContext.prototype.getParameter;
                        WebGLRenderingContext.prototype.getParameter = function(param) {
                            if (param === 37445) return '$safeGpuVendor';
                            if (param === 37446) return '$safeGpuRenderer';
                            return origGetParam.apply(this, arguments);
                        };
                    }

                    let meta = document.querySelector('meta[name="viewport"]');
                    if (!meta && document.head) {
                        meta = document.createElement('meta');
                        meta.name = 'viewport';
                        document.head.appendChild(meta);
                    }
                    if (meta) {
                        meta.content = 'width=$targetW, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes';
                    }
                } catch (err) {}
            })();
        """.trimIndent()
    }

    private fun extractIntentFallbackUrl(intentUri: String): String? {
        return try {
            val marker = "S.browser_fallback_url="
            val idx = intentUri.indexOf(marker)
            if (idx != -1) {
                val sub = intentUri.substring(idx + marker.length)
                val encoded = sub.substringBefore(";")
                Uri.decode(encoded)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
