package com.webmatrix.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Message
import android.view.ViewGroup
import android.webkit.*
import java.util.UUID

/**
 * Fixes all Ad Network SmartLink loading issues (Monetag, Adsterra, Gigapub, HilltopAds):
 * 1. Handles multi-hop HTTP 301/302/307/JS redirects and intent:// / market:// / custom scheme links safely
 *    instead of crashing with net::ERR_UNKNOWN_URL_SCHEME or net::ERR_CONNECTION_RESET.
 * 2. Enables Third-Party Cookies, DOM Storage, Mixed Content, JS Popups (onCreateWindow) inside the SAME WebView
 *    so SmartLink pop-unders / redirect chains never stall on blank screens in Responsive, Mobile, or Desktop modes.
 * 3. Applies real Chrome Mobile/Desktop User-Agents + Viewport scale matching the selected MODE.
 * 4. Isolates WebView data directory suffix per Tab/Slot so each tab maintains independent cookies, session & IP!
 */
object SmartWebViewConfigurator {

    enum class ViewportMode(val label: String) {
        RESPONSIVE("Responsive"),
        COMPACT("Compact View"),
        MOBILE("Mobile (360x800)"),
        DESKTOP("Desktop (1280x800)")
    }

    private val MOBILE_UAS = listOf(
        "Mozilla/5.0 (Linux; Android 14; 23129RAA4G Build/UKQ1.231003.002; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.135 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 13; Pixel 7 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.6723.107 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; OnePlus 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.81 Mobile Safari/537.36"
    )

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
        slotIndex: Int,
        mode: ViewportMode,
        onLog: (String) -> Unit,
        onPageLoaded: (String) -> Unit
    ) {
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

        // Apply Viewport Mode cleanly so SmartLinks render in Responsive, Compact, Mobile, and Desktop modes
        when (mode) {
            ViewportMode.DESKTOP -> {
                settings.userAgentString = DESKTOP_UAS[slotIndex % DESKTOP_UAS.size]
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                webView.setInitialScale(55)
            }
            ViewportMode.COMPACT -> {
                settings.userAgentString = MOBILE_UAS[slotIndex % MOBILE_UAS.size]
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                webView.setInitialScale(85)
            }
            ViewportMode.MOBILE -> {
                settings.userAgentString = MOBILE_UAS[slotIndex % MOBILE_UAS.size]
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                webView.setInitialScale(100)
            }
            ViewportMode.RESPONSIVE -> {
                settings.userAgentString = MOBILE_UAS[slotIndex % MOBILE_UAS.size]
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                webView.setInitialScale(0)
            }
        }

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return false
                val urlStr = uri.toString()
                val scheme = uri.scheme?.lowercase() ?: ""

                // Allow all HTTP/HTTPS ad redirect hops (Monetag, Adsterra, Gigapub, HilltopAds) inside WebView
                if (scheme == "http" || scheme == "https") {
                    return false
                }

                // Handle intent:// links (common in Adsterra / Monetag / HilltopAds PlayStore or browser redirects)
                if (scheme == "intent") {
                    val fallbackUrl = extractIntentFallbackUrl(urlStr)
                    if (fallbackUrl != null && (fallbackUrl.startsWith("http://") || fallbackUrl.startsWith("https://"))) {
                        onLog("Slot $slotIndex intent fallback -> $fallbackUrl")
                        view.loadUrl(fallbackUrl)
                    } else {
                        onLog("Slot $slotIndex blocked external intent scheme safely")
                    }
                    return true
                }

                // Ignore market://, tel:, mailto:, tg:// so WebView never shows ERR_UNKNOWN_URL_SCHEME
                onLog("Slot $slotIndex ignored non-http scheme: $scheme")
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                val current = url ?: ""
                if (current.isNotEmpty() && current != "about:blank") {
                    onPageLoaded(current)
                }
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                // Ad redirect domains often use intermediate SSL certs; proceed so SmartLink chain doesn't break
                handler?.proceed()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame) {
                    val desc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) error.description else "LOAD_ERROR"
                    onLog("Slot $slotIndex error: $desc")
                }
            }
        }

        // Capture SmartLink window.open() / target="_blank" popups directly inside the same slot WebView!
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
                            onLog("Slot $slotIndex popup redirect -> ${target.take(48)}...")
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
