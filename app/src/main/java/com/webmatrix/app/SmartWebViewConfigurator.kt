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
import java.util.Random

object SmartWebViewConfigurator {

    enum class ViewportMode(val label: String) {
        RESPONSIVE("Responsive"),
        IPHONE("i-Phone"),
        MOBILE("Mobile (Android)"),
        COMPACT("Compact View"),
        DESKTOP("Desktop (1280x800)")
    }

    private val rng = Random()

    fun resolveEffectiveCategory(selectedMode: ViewportMode): DeviceCategory {
        return when (selectedMode) {
            ViewportMode.IPHONE -> DeviceCategory.IPHONE
            ViewportMode.MOBILE, ViewportMode.COMPACT -> DeviceCategory.ANDROID
            ViewportMode.DESKTOP -> DeviceCategory.DESKTOP
            ViewportMode.RESPONSIVE -> {
                val choices = arrayOf(DeviceCategory.ANDROID, DeviceCategory.IPHONE, DeviceCategory.DESKTOP)
                choices[rng.nextInt(choices.size)]
            }
        }
    }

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
        getMode: () -> ViewportMode,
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

        applyViewportAndProfile(webView, getMode(), getProfile())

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
                val currentMode = getMode()
                applyViewportAndProfile(view, currentMode, currentProfile)
                if (currentProfile.isRealFingerprintEnabled) {
                    view.evaluateJavascript(buildFingerprintJs(currentMode, currentProfile), null)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                val currentProfile = getProfile()
                val currentMode = getMode()
                applyViewportScaleOnly(view, currentMode, currentProfile)
                if (currentProfile.isRealFingerprintEnabled) {
                    view.evaluateJavascript(buildFingerprintJs(currentMode, currentProfile), null)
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
        mode: ViewportMode,
        profile: DeviceFingerprintProfile
    ) {
        val settings = webView.settings
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.userAgentString = profile.userAgent

        if (profile.category == DeviceCategory.DESKTOP || mode == ViewportMode.DESKTOP) {
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
        }
        applyViewportScaleOnly(webView, mode, profile)
    }

    private fun applyViewportScaleOnly(
        webView: WebView,
        mode: ViewportMode,
        profile: DeviceFingerprintProfile
    ) {
        val settings = webView.settings
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        when {
            profile.category == DeviceCategory.DESKTOP || mode == ViewportMode.DESKTOP -> {
                webView.setInitialScale(55)
            }
            mode == ViewportMode.COMPACT -> {
                webView.setInitialScale(85)
            }
            profile.category == DeviceCategory.IPHONE || mode == ViewportMode.IPHONE -> {
                webView.setInitialScale(95)
            }
            else -> {
                webView.setInitialScale(100)
            }
        }
    }

    private fun buildFingerprintJs(mode: ViewportMode, profile: DeviceFingerprintProfile): String {
        val targetW = profile.screenWidth
        val targetH = profile.screenHeight
        val safeUa = profile.userAgent.replace("'", "\\'")
        val safePlatform = profile.platform.replace("'", "\\'")
        val safeVendor = profile.vendor.replace("'", "\\'")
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
                    define(navigator, 'platform', '$safePlatform');
                    define(navigator, 'vendor', '$safeVendor');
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
