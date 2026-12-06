package com.webmatrix.app

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var spinnerMode: Spinner
    private lateinit var etSmartLinkUrl: EditText
    private lateinit var etReloadSec: EditText
    private lateinit var etRotateSec: EditText
    private lateinit var etTabCount: EditText
    private lateinit var btnStartTabs: Button
    private lateinit var btnStopAll: Button
    private lateinit var btnClearCookies: Button
    private lateinit var btnPasteProxies: Button
    private lateinit var btnUploadProxies: Button
    private lateinit var tvProxyPoolInfo: TextView
    private lateinit var tvStatusTabs: TextView
    private lateinit var tvStatusPool: TextView
    private lateinit var tabsContainer: LinearLayout
    private lateinit var tvTerminalLog: TextView
    private lateinit var logScrollView: ScrollView
    private lateinit var btnClearLog: TextView

    private val proxyPool = mutableListOf<ProxyConfig>()
    private val activeSlots = mutableListOf<TabSlot>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val proxyExecutor = Executors.newSingleThreadExecutor()

    private var reloadRunnable: Runnable? = null
    private var rotateRunnable: Runnable? = null
    private var globalRotationOffset = 0

    data class TabSlot(
        val slotNumber: Int,
        val rootView: View,
        val tvTitle: TextView,
        val tvDeviceBadge: TextView,
        val btnFingerprintToggle: TextView,
        val webView: WebView,
        val relay: LocalProxyRelay,
        var assignedProxy: ProxyConfig?,
        var fingerprintProfile: DeviceFingerprintProfile,
        var manualDeviceLocked: Boolean = false
    )

    private val filePickerLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                importProxiesFromText(text)
            } catch (e: Exception) {
                appendLog("Proxy file read error: ${e.message}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupModeSpinner()
        setupListeners()
        appendLog("Web Matrix 2026 Ready. Dynamic Viewport + Auto Cookie Cleaner active.")
    }

    private fun bindViews() {
        spinnerMode = findViewById(R.id.spinnerMode)
        etSmartLinkUrl = findViewById(R.id.etSmartLinkUrl)
        etReloadSec = findViewById(R.id.etReloadSec)
        etRotateSec = findViewById(R.id.etRotateSec)
        etTabCount = findViewById(R.id.etTabCount)
        btnStartTabs = findViewById(R.id.btnStartTabs)
        btnStopAll = findViewById(R.id.btnStopAll)
        btnClearCookies = findViewById(R.id.btnClearCookies)
        btnPasteProxies = findViewById(R.id.btnPasteProxies)
        btnUploadProxies = findViewById(R.id.btnUploadProxies)
        tvProxyPoolInfo = findViewById(R.id.tvProxyPoolInfo)
        tvStatusTabs = findViewById(R.id.tvStatusTabs)
        tvStatusPool = findViewById(R.id.tvStatusPool)
        tabsContainer = findViewById(R.id.tabsContainer)
        tvTerminalLog = findViewById(R.id.tvTerminalLog)
        logScrollView = findViewById(R.id.logScrollView)
        btnClearLog = findViewById(R.id.btnClearLog)
    }

    private fun setupModeSpinner() {
        val modes = SmartWebViewConfigurator.ViewportMode.values().map { it.label }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, modes).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinnerMode.adapter = adapter

        spinnerMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selectedMode = getSelectedViewportMode()
                if (activeSlots.isNotEmpty()) {
                    activeSlots.forEach { slot ->
                        slot.manualDeviceLocked = false
                        rotateSlotDeviceForMode(slot, selectedMode)
                        SmartWebViewConfigurator.applyViewportAndProfile(slot.webView, selectedMode, slot.fingerprintProfile)
                        updateSlotHeader(slot, selectedMode)
                    }
                    appendLog("Viewport Mode switched -> ${selectedMode.label}")
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun setupListeners() {
        btnStartTabs.setOnClickListener {
            startMultiTabSession()
        }

        btnStopAll.setOnClickListener {
            stopAllTabs()
        }

        btnClearCookies.setOnClickListener {
            clearAllCookiesBeforeLoad(manualTrigger = true) {
                if (activeSlots.isNotEmpty()) {
                    val rawUrl = etSmartLinkUrl.text.toString()
                    if (rawUrl.isNotBlank()) {
                        val cleanUrl = SmartWebViewConfigurator.normalizeSmartLink(rawUrl)
                        loadAllSlotsSequentially(cleanUrl, 0)
                    } else {
                        activeSlots.forEach { it.webView.reload() }
                    }
                }
            }
        }

        btnPasteProxies.setOnClickListener {
            showPasteProxyDialog()
        }

        btnUploadProxies.setOnClickListener {
            filePickerLauncher.launch("text/*")
        }

        btnClearLog.setOnClickListener {
            tvTerminalLog.text = ""
        }
    }

    private fun getSelectedViewportMode(): SmartWebViewConfigurator.ViewportMode {
        return when (spinnerMode.selectedItemPosition) {
            0 -> SmartWebViewConfigurator.ViewportMode.RESPONSIVE
            1 -> SmartWebViewConfigurator.ViewportMode.IPHONE
            2 -> SmartWebViewConfigurator.ViewportMode.MOBILE
            3 -> SmartWebViewConfigurator.ViewportMode.COMPACT
            4 -> SmartWebViewConfigurator.ViewportMode.DESKTOP
            else -> SmartWebViewConfigurator.ViewportMode.RESPONSIVE
        }
    }

    /**
     * Picks a fresh device profile & User-Agent matching the active ViewportMode:
     * - i-Phone: rotates among real iPhone models (iPhone 16 Pro Max, 15 Pro Max, 15 Pro, 14 Pro Max, 14, 13 Pro)
     * - Mobile (Android): rotates among flagship Android models (Samsung S24 Ultra, S23 Ultra, Z Fold 5, A55, Pixel 9 Pro XL, OnePlus 12, Xiaomi 14 Ultra)
     * - Responsive: randomly rotates between Android, i-Phone, and Desktop viewports each load
     * - Desktop: rotates among Desktop Chrome/Safari profiles
     */
    private fun rotateSlotDeviceForMode(slot: TabSlot, mode: SmartWebViewConfigurator.ViewportMode) {
        if (slot.manualDeviceLocked) return
        val category = SmartWebViewConfigurator.resolveEffectiveCategory(mode)
        val wasEnabled = slot.fingerprintProfile.isRealFingerprintEnabled
        val prevName = slot.fingerprintProfile.deviceName
        slot.fingerprintProfile = DeviceFingerprintProfile.randomForCategory(
            category = category,
            excludeName = prevName,
            enabled = wasEnabled
        )
    }

    /**
     * Guaranteed Cookie, Cache & WebStorage wipe before every SmartLink load or manual Clear button click.
     * Uses both CookieManager callback + safety timeout fallback so it never hangs even if WebView process is idle.
     */
    private fun clearAllCookiesBeforeLoad(manualTrigger: Boolean = false, onComplete: () -> Unit) {
        var completed = false
        val finishOnce = {
            if (!completed) {
                completed = true
                if (manualTrigger) {
                    appendLog("Cleared all Cookies, Cache & Session Storage!")
                    Toast.makeText(this, "Cookies & Session Cleared!", Toast.LENGTH_SHORT).show()
                }
                onComplete()
            }
        }

        try {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.removeSessionCookies(null)
            cm.removeAllCookies {
                cm.flush()
                WebStorage.getInstance().deleteAllData()
                WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
                activeSlots.forEach { slot ->
                    slot.webView.clearCache(true)
                    slot.webView.clearHistory()
                    slot.webView.clearFormData()
                }
                mainHandler.post { finishOnce() }
            }
            cm.flush()
        } catch (e: Exception) {
            appendLog("Cookie clear note: ${e.message}")
            finishOnce()
        }

        // Safety fallback in case Chromium callback is delayed on certain Android versions
        mainHandler.postDelayed({ finishOnce() }, 350L)
    }

    private fun showPasteProxyDialog() {
        val input = EditText(this).apply {
            hint = "socks5://ip:port:user:pass\nhttp://ip:port\nip:port"
            minLines = 6
            setTextColor(0xFF00E676.toInt())
            setHintTextColor(0xFF668877.toInt())
            setBackgroundColor(0xFF111921.toInt())
            setPadding(24, 24, 24, 24)
        }

        AlertDialog.Builder(this)
            .setTitle("Paste SOCKS5 / HTTP Proxy List (1 IP per Tab)")
            .setView(input)
            .setPositiveButton("LOAD PROXIES") { _, _ ->
                importProxiesFromText(input.text.toString())
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun importProxiesFromText(raw: String) {
        val parsed = ProxyConfig.parseList(raw)
        proxyPool.clear()
        proxyPool.addAll(parsed)
        tvProxyPoolInfo.text = "SOCKS5/HTTP POOL\n${proxyPool.size} Loaded (1 IP/Tab)"
        tvStatusPool.text = if (proxyPool.isEmpty()) "PROXY: Direct" else "PROXY: ${proxyPool.size} IPs Active"
        appendLog("Loaded ${proxyPool.size} unique proxies into pool.")

        val currentMode = getSelectedViewportMode()
        activeSlots.forEach { slot ->
            SmartWebViewConfigurator.applyViewportAndProfile(slot.webView, currentMode, slot.fingerprintProfile)
            updateSlotHeader(slot, currentMode)
        }
    }

    private fun startMultiTabSession() {
        val rawUrl = etSmartLinkUrl.text.toString()
        if (rawUrl.isBlank()) {
            Toast.makeText(this, "Please enter a SmartLink URL first", Toast.LENGTH_SHORT).show()
            return
        }
        val cleanUrl = SmartWebViewConfigurator.normalizeSmartLink(rawUrl)
        val tabCount = (etTabCount.text.toString().toIntOrNull() ?: 1).coerceIn(1, 20)
        val reloadSec = (etReloadSec.text.toString().toLongOrNull() ?: 30L).coerceAtLeast(5L)
        val rotateSec = (etRotateSec.text.toString().toLongOrNull() ?: 30L).coerceAtLeast(10L)
        val initialMode = getSelectedViewportMode()

        stopAllTabs()

        if (proxyPool.isNotEmpty() && proxyPool.size < tabCount) {
            appendLog("WARNING: ${proxyPool.size} proxies loaded for $tabCount tabs. Some tabs will wrap around pool.")
        }

        for (i in 0 until tabCount) {
            val slotNum = i + 1
            val assignedProxy = if (proxyPool.isNotEmpty()) {
                proxyPool[(i + globalRotationOffset) % proxyPool.size]
            } else {
                null
            }

            val relay = LocalProxyRelay(assignedProxy)
            relay.start()

            val slotView = LayoutInflater.from(this).inflate(R.layout.item_tab_slot, tabsContainer, false)
            val tvTitle = slotView.findViewById<TextView>(R.id.tvSlotTitle)
            val tvDeviceBadge = slotView.findViewById<TextView>(R.id.tvSlotDeviceBadge)
            val btnFingerprintToggle = slotView.findViewById<TextView>(R.id.btnSlotFingerprint)
            val btnReload = slotView.findViewById<TextView>(R.id.btnSlotReload)
            val btnClose = slotView.findViewById<TextView>(R.id.btnSlotClose)
            val webViewHost = slotView.findViewById<FrameLayout>(R.id.webViewHost)

            val category = SmartWebViewConfigurator.resolveEffectiveCategory(initialMode)
            val profile = DeviceFingerprintProfile.randomForCategory(category = category, enabled = true)

            val webView = WebView(this)
            webViewHost.addView(
                webView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )

            val slot = TabSlot(
                slotNumber = slotNum,
                rootView = slotView,
                tvTitle = tvTitle,
                tvDeviceBadge = tvDeviceBadge,
                btnFingerprintToggle = btnFingerprintToggle,
                webView = webView,
                relay = relay,
                assignedProxy = assignedProxy,
                fingerprintProfile = profile
            )

            SmartWebViewConfigurator.configure(
                webView = webView,
                slotNumber = slotNum,
                getMode = { getSelectedViewportMode() },
                getProfile = { slot.fingerprintProfile },
                onLog = { msg -> appendLog(msg) },
                onPageLoaded = {
                    appendLog("Slot $slotNum [${slot.fingerprintProfile.deviceName}] loaded OK [${slot.assignedProxy?.displayLabel() ?: "Direct"}]")
                }
            )

            updateSlotHeader(slot, initialMode)

            tvDeviceBadge.setOnClickListener {
                showDevicePickerDialog(slot, cleanUrl)
            }

            btnFingerprintToggle.setOnClickListener {
                val nextState = !slot.fingerprintProfile.isRealFingerprintEnabled
                slot.fingerprintProfile = slot.fingerprintProfile.copy(isRealFingerprintEnabled = nextState)
                val curMode = getSelectedViewportMode()
                SmartWebViewConfigurator.applyViewportAndProfile(slot.webView, curMode, slot.fingerprintProfile)
                updateSlotHeader(slot, curMode)
                appendLog("Slot ${slot.slotNumber} Real Fingerprint -> ${if (nextState) "ON" else "OFF"} (${slot.fingerprintProfile.deviceName})")
                clearAllCookiesBeforeLoad(manualTrigger = false) {
                    slot.webView.loadUrl(cleanUrl)
                }
            }

            btnReload.setOnClickListener {
                val curMode = getSelectedViewportMode()
                rotateSlotDeviceForMode(slot, curMode)
                SmartWebViewConfigurator.applyViewportAndProfile(slot.webView, curMode, slot.fingerprintProfile)
                updateSlotHeader(slot, curMode)
                appendLog("Slot $slotNum Auto-Clearing Cookies -> Opening fresh SmartLink (${slot.fingerprintProfile.deviceName})")
                clearAllCookiesBeforeLoad(manualTrigger = false) {
                    slot.webView.loadUrl(cleanUrl)
                }
            }

            btnClose.setOnClickListener {
                removeSlot(slot)
            }

            activeSlots.add(slot)
            tabsContainer.addView(slotView)
        }

        tvStatusTabs.text = "TABS: ${activeSlots.size}"

        // Clear cookies first, then open fresh SmartLink across all slots
        clearAllCookiesBeforeLoad(manualTrigger = false) {
            appendLog("Cookies auto-cleared -> Opening fresh SmartLink wave...")
            applyRoutingAndLoad(cleanUrl)
        }
        scheduleTimers(cleanUrl, reloadSec, rotateSec)
    }

    private fun showDevicePickerDialog(slot: TabSlot, cleanUrl: String) {
        val names = DeviceFingerprintProfile.allDeviceNames().toTypedArray()
        val currentIdx = names.indexOfFirst { it.equals(slot.fingerprintProfile.deviceName, ignoreCase = true) }.coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("Slot ${slot.slotNumber} · Select Device & User-Agent")
            .setSingleChoiceItems(names, currentIdx) { dialog, which ->
                val chosenName = names[which]
                val wasEnabled = slot.fingerprintProfile.isRealFingerprintEnabled
                slot.fingerprintProfile = DeviceFingerprintProfile.createByName(chosenName, wasEnabled)
                slot.manualDeviceLocked = true
                val curMode = getSelectedViewportMode()
                SmartWebViewConfigurator.applyViewportAndProfile(slot.webView, curMode, slot.fingerprintProfile)
                updateSlotHeader(slot, curMode)
                appendLog("Slot ${slot.slotNumber} locked device -> $chosenName")
                dialog.dismiss()
                clearAllCookiesBeforeLoad(manualTrigger = false) {
                    slot.webView.loadUrl(cleanUrl)
                }
            }
            .setNeutralButton("AUTO ROTATE") { dialog, _ ->
                slot.manualDeviceLocked = false
                val curMode = getSelectedViewportMode()
                rotateSlotDeviceForMode(slot, curMode)
                SmartWebViewConfigurator.applyViewportAndProfile(slot.webView, curMode, slot.fingerprintProfile)
                updateSlotHeader(slot, curMode)
                dialog.dismiss()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun applyRoutingAndLoad(url: String) {
        if (activeSlots.isEmpty()) return

        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            val builder = WebKitProxyConfig.Builder()
            val primaryPort = activeSlots.first().relay.localPort
            if (primaryPort > 0) {
                builder.addProxyRule("127.0.0.1:$primaryPort")
            }
            ProxyController.getInstance().setProxyOverride(
                builder.build(),
                proxyExecutor
            ) {
                mainHandler.post {
                    loadAllSlotsSequentially(url, 0)
                }
            }
        } else {
            loadAllSlotsSequentially(url, 0)
        }
    }

    private fun loadAllSlotsSequentially(url: String, index: Int) {
        if (index >= activeSlots.size) return
        val slot = activeSlots[index]
        val staggerDelayMs = 1800L
        val curMode = getSelectedViewportMode()

        // Rotate User-Agent / Device & Viewport according to active Viewport Mode on every fresh load
        rotateSlotDeviceForMode(slot, curMode)
        SmartWebViewConfigurator.applyViewportAndProfile(slot.webView, curMode, slot.fingerprintProfile)
        updateSlotHeader(slot, curMode)

        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) && slot.relay.localPort > 0) {
            val config = WebKitProxyConfig.Builder()
                .addProxyRule("127.0.0.1:${slot.relay.localPort}")
                .build()
            ProxyController.getInstance().setProxyOverride(config, proxyExecutor) {
                mainHandler.post {
                    appendLog("Slot ${slot.slotNumber} [${slot.fingerprintProfile.deviceName}] opening fresh SmartLink via IP: ${slot.assignedProxy?.displayLabel() ?: "Direct"}")
                    slot.webView.loadUrl(url)
                    mainHandler.postDelayed({
                        loadAllSlotsSequentially(url, index + 1)
                    }, staggerDelayMs)
                }
            }
        } else {
            appendLog("Slot ${slot.slotNumber} [${slot.fingerprintProfile.deviceName}] opening fresh SmartLink via IP: ${slot.assignedProxy?.displayLabel() ?: "Direct"}")
            slot.webView.loadUrl(url)
            mainHandler.postDelayed({
                loadAllSlotsSequentially(url, index + 1)
            }, staggerDelayMs)
        }
    }

    private fun scheduleTimers(url: String, reloadSec: Long, rotateSec: Long) {
        reloadRunnable = object : Runnable {
            override fun run() {
                if (activeSlots.isEmpty()) return
                clearAllCookiesBeforeLoad(manualTrigger = false) {
                    appendLog("Auto-Cleared Cookies -> Reloading ${activeSlots.size} tabs with fresh UA/Viewport...")
                    loadAllSlotsSequentially(url, 0)
                }
                mainHandler.postDelayed(this, reloadSec * 1000L)
            }
        }
        mainHandler.postDelayed(reloadRunnable!!, reloadSec * 1000L)

        rotateRunnable = object : Runnable {
            override fun run() {
                if (activeSlots.isEmpty()) return
                if (proxyPool.isNotEmpty()) {
                    val curMode = getSelectedViewportMode()
                    globalRotationOffset = (globalRotationOffset + activeSlots.size) % proxyPool.size
                    activeSlots.forEachIndexed { idx, slot ->
                        val nextProxy = proxyPool[(idx + globalRotationOffset) % proxyPool.size]
                        slot.assignedProxy = nextProxy
                        slot.relay.upstream = nextProxy
                        updateSlotHeader(slot, curMode)
                    }
                    clearAllCookiesBeforeLoad(manualTrigger = false) {
                        appendLog("Rotated unique IPs & Cleared Cookies -> Loading fresh SmartLink!")
                        loadAllSlotsSequentially(url, 0)
                    }
                }
                mainHandler.postDelayed(this, rotateSec * 1000L)
            }
        }
        mainHandler.postDelayed(rotateRunnable!!, rotateSec * 1000L)
    }

    private fun updateSlotHeader(slot: TabSlot, mode: SmartWebViewConfigurator.ViewportMode) {
        val ipText = slot.assignedProxy?.displayLabel() ?: "Direct"
        val effectiveLabel = if (mode == SmartWebViewConfigurator.ViewportMode.RESPONSIVE) {
            "Auto:${slot.fingerprintProfile.category.name}"
        } else {
            mode.label
        }
        slot.tvTitle.text = "# Slot ${slot.slotNumber} · $effectiveLabel · IP: $ipText"
        slot.tvDeviceBadge.text = "📱 ${slot.fingerprintProfile.deviceName}"
        val fpOn = slot.fingerprintProfile.isRealFingerprintEnabled
        slot.btnFingerprintToggle.text = if (fpOn) "FP: ON" else "FP: OFF"
        slot.btnFingerprintToggle.setTextColor(if (fpOn) 0xFF00E676.toInt() else 0xFFFF5252.toInt())
    }

    private fun removeSlot(slot: TabSlot) {
        slot.relay.stop()
        slot.webView.stopLoading()
        slot.webView.destroy()
        tabsContainer.removeView(slot.rootView)
        activeSlots.remove(slot)
        tvStatusTabs.text = "TABS: ${activeSlots.size}"
        appendLog("Closed Slot ${slot.slotNumber}")
    }

    private fun stopAllTabs() {
        reloadRunnable?.let { mainHandler.removeCallbacks(it) }
        rotateRunnable?.let { mainHandler.removeCallbacks(it) }
        activeSlots.forEach { slot ->
            slot.relay.stop()
            slot.webView.stopLoading()
            slot.webView.destroy()
        }
        activeSlots.clear()
        tabsContainer.removeAllViews()
        tvStatusTabs.text = "TABS: 0"
        appendLog("Stopped all active tabs & proxy relays.")
    }

    private fun appendLog(msg: String) {
        mainHandler.post {
            val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val line = "[$time] $msg\n"
            tvTerminalLog.append(line)
            logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    override fun onDestroy() {
        stopAllTabs()
        proxyExecutor.shutdownNow()
        super.onDestroy()
    }
}
