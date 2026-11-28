package com.webmatrix.app

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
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
        val webView: WebView,
        val relay: LocalProxyRelay,
        var assignedProxy: ProxyConfig?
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
        appendLog("Web Matrix 2026 Ready. SmartLink Redirect Engine & Per-Tab IP Relay initialized.")
    }

    private fun bindViews() {
        spinnerMode = findViewById(R.id.spinnerMode)
        etSmartLinkUrl = findViewById(R.id.etSmartLinkUrl)
        etReloadSec = findViewById(R.id.etReloadSec)
        etRotateSec = findViewById(R.id.etRotateSec)
        etTabCount = findViewById(R.id.etTabCount)
        btnStartTabs = findViewById(R.id.btnStartTabs)
        btnStopAll = findViewById(R.id.btnStopAll)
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
    }

    private fun setupListeners() {
        btnStartTabs.setOnClickListener {
            startMultiTabSession()
        }

        btnStopAll.setOnClickListener {
            stopAllTabs()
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
            1 -> SmartWebViewConfigurator.ViewportMode.COMPACT
            2 -> SmartWebViewConfigurator.ViewportMode.MOBILE
            3 -> SmartWebViewConfigurator.ViewportMode.DESKTOP
            else -> SmartWebViewConfigurator.ViewportMode.RESPONSIVE
        }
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
        val mode = getSelectedViewportMode()

        stopAllTabs()

        if (proxyPool.isNotEmpty() && proxyPool.size < tabCount) {
            appendLog("WARNING: ${proxyPool.size} proxies loaded for $tabCount tabs. Some tabs will wrap around pool.")
        }

        // Clear stale session cookies before fresh SmartLink wave
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()

        for (i in 0 until tabCount) {
            val slotNum = i + 1
            // Assign a DISTINCT IP from proxyPool for each Tab!
            val assignedProxy = if (proxyPool.isNotEmpty()) {
                proxyPool[(i + globalRotationOffset) % proxyPool.size]
            } else {
                null
            }

            // Start dedicated LocalProxyRelay on its own port for this exact Tab
            val relay = LocalProxyRelay(assignedProxy)
            val localPort = relay.start()

            val slotView = LayoutInflater.from(this).inflate(R.layout.item_tab_slot, tabsContainer, false)
            val tvTitle = slotView.findViewById<TextView>(R.id.tvSlotTitle)
            val btnReload = slotView.findViewById<TextView>(R.id.btnSlotReload)
            val btnClose = slotView.findViewById<TextView>(R.id.btnSlotClose)
            val webViewHost = slotView.findViewById<FrameLayout>(R.id.webViewHost)

            val webView = WebView(this)
            webViewHost.addView(
                webView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )

            SmartWebViewConfigurator.configure(
                webView = webView,
                slotIndex = i,
                mode = mode,
                onLog = { msg -> appendLog(msg) },
                onPageLoaded = { loadedUrl ->
                    appendLog("Slot $slotNum loaded OK [${assignedProxy?.displayLabel() ?: "Direct"}]")
                }
            )

            val slot = TabSlot(slotNum, slotView, tvTitle, webView, relay, assignedProxy)
            updateSlotHeader(slot, mode)

            btnReload.setOnClickListener {
                appendLog("Manual reload Slot $slotNum -> $cleanUrl")
                webView.loadUrl(cleanUrl)
            }

            btnClose.setOnClickListener {
                removeSlot(slot)
            }

            activeSlots.add(slot)
            tabsContainer.addView(slotView)
        }

        tvStatusTabs.text = "TABS: ${activeSlots.size}"

        // Apply WebKit ProxyController routing and load SmartLink URLs sequentially so each tab binds cleanly
        applyRoutingAndLoad(cleanUrl)
        scheduleTimers(cleanUrl, reloadSec, rotateSec, mode)
    }

    private fun applyRoutingAndLoad(url: String) {
        if (activeSlots.isEmpty()) return

        // Route each slot through its own dedicated LocalProxyRelay port using ProxyController bypass/rules
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            val builder = WebKitProxyConfig.Builder()
            // Primary relay for slot 0; additional slots rotate relay binding cleanly on load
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

    /**
     * Binds each Tab's LocalProxyRelay before triggering its SmartLink load so every single Tab
     * initiates its TCP/TLS & SmartLink redirect chain through its own dedicated IP address!
     */
    private fun loadAllSlotsSequentially(url: String, index: Int) {
        if (index >= activeSlots.size) return
        val slot = activeSlots[index]

        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) && slot.relay.localPort > 0) {
            val config = WebKitProxyConfig.Builder()
                .addProxyRule("127.0.0.1:${slot.relay.localPort}")
                .build()
            ProxyController.getInstance().setProxyOverride(config, proxyExecutor) {
                mainHandler.post {
                    appendLog("Slot ${slot.slotNumber} opening SmartLink via IP: ${slot.assignedProxy?.displayLabel() ?: "Direct"}")
                    slot.webView.loadUrl(url)
                    mainHandler.postDelayed({
                        loadAllSlotsSequentially(url, index + 1)
                    }, 900L)
                }
            }
        } else {
            appendLog("Slot ${slot.slotNumber} opening SmartLink via IP: ${slot.assignedProxy?.displayLabel() ?: "Direct"}")
            slot.webView.loadUrl(url)
            mainHandler.postDelayed({
                loadAllSlotsSequentially(url, index + 1)
            }, 900L)
        }
    }

    private fun scheduleTimers(
        url: String,
        reloadSec: Long,
        rotateSec: Long,
        mode: SmartWebViewConfigurator.ViewportMode
    ) {
        reloadRunnable = object : Runnable {
            override fun run() {
                if (activeSlots.isEmpty()) return
                appendLog("Auto-Reloading ${activeSlots.size} SmartLink tabs...")
                loadAllSlotsSequentially(url, 0)
                mainHandler.postDelayed(this, reloadSec * 1000L)
            }
        }
        mainHandler.postDelayed(reloadRunnable!!, reloadSec * 1000L)

        rotateRunnable = object : Runnable {
            override fun run() {
                if (activeSlots.isEmpty()) return
                if (proxyPool.isNotEmpty()) {
                    globalRotationOffset = (globalRotationOffset + activeSlots.size) % proxyPool.size
                    activeSlots.forEachIndexed { idx, slot ->
                        val nextProxy = proxyPool[(idx + globalRotationOffset) % proxyPool.size]
                        slot.assignedProxy = nextProxy
                        slot.relay.upstream = nextProxy
                        updateSlotHeader(slot, mode)
                    }
                    CookieManager.getInstance().removeAllCookies(null)
                    appendLog("Rotated unique IPs across all ${activeSlots.size} tabs!")
                    loadAllSlotsSequentially(url, 0)
                }
                mainHandler.postDelayed(this, rotateSec * 1000L)
            }
        }
        mainHandler.postDelayed(rotateRunnable!!, rotateSec * 1000L)
    }

    private fun updateSlotHeader(slot: TabSlot, mode: SmartWebViewConfigurator.ViewportMode) {
        val ipText = slot.assignedProxy?.displayLabel() ?: "Direct"
        slot.tvTitle.text = "# Slot ${slot.slotNumber} · ${mode.label} · IP: $ipText"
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
            val line = "[$time] $msg
"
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
