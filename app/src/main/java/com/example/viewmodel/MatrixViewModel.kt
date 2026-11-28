package com.example.viewmodel

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.model.DeviceFormat
import com.example.model.IpGeoInfo
import com.example.model.LogEntry
import com.example.model.LogLevel
import com.example.model.MatrixUiState
import com.example.model.NetworkTransport
import com.example.model.SlotItem
import com.example.model.Socks5Proxy
import com.example.model.ViewportPreset
import com.example.network.NetworkMonitor
import com.example.network.Socks5ProxyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MatrixViewModel(application: Application) : AndroidViewModel(application) {

    private val networkMonitor = NetworkMonitor(application.applicationContext)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private var logSequence = 0L
    private var reloadJob: Job? = null
    private var rotateJob: Job? = null
    private var ipLookupJob: Job? = null

    private val formatCycle = listOf(
        DeviceFormat.ANDROID_MOBILE,
        DeviceFormat.ANDROID_TABLET,
        DeviceFormat.DESKTOP_LINUX,
        DeviceFormat.COMPACT_DEVICE
    )
    private var formatIndex = 0

    private val _uiState = MutableStateFlow(
        MatrixUiState(
            deviceModel = Build.MODEL.ifBlank { "Android" },
            osVersion = "API ${Build.VERSION.SDK_INT}",
            localeTag = Locale.getDefault().toLanguageTag().ifBlank { "en-US" },
            logs = listOf(
                createLog("Ready.", LogLevel.INFO),
                createLog("System initialized", LogLevel.SUCCESS)
            )
        )
    )
    val uiState: StateFlow<MatrixUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            networkMonitor.transportFlow.collect { transport ->
                val previous = _uiState.value.networkTransport
                _uiState.update { state ->
                    val changed = state.networkTransport != transport
                    state.copy(
                        networkTransport = transport,
                        logs = if (changed) {
                            appendLog(
                                state.logs,
                                "Network: ${transport.label}",
                                if (transport == NetworkTransport.OFFLINE) LogLevel.WARN else LogLevel.INFO
                            )
                        } else {
                            state.logs
                        }
                    )
                }
                if (transport != NetworkTransport.OFFLINE && previous != transport) {
                    refreshIpInfo(currentActiveProxy())
                } else if (transport == NetworkTransport.OFFLINE) {
                    _uiState.update { state ->
                        state.copy(
                            ipGeoInfo = IpGeoInfo(
                                ip = "Offline",
                                country = "--",
                                city = "--",
                                isFetching = false,
                                isError = true
                            )
                        )
                    }
                }
            }
        }
        refreshIpInfo(null)
    }

    private fun lockedFormatForPreset(preset: ViewportPreset): DeviceFormat {
        return when (preset) {
            ViewportPreset.RESPONSIVE -> formatCycle[formatIndex]
            ViewportPreset.MOBILE -> DeviceFormat.ANDROID_MOBILE
            ViewportPreset.TABLET -> DeviceFormat.ANDROID_TABLET
            ViewportPreset.DESKTOP -> DeviceFormat.DESKTOP_LINUX
            ViewportPreset.CUSTOM -> DeviceFormat.COMPACT_DEVICE
        }
    }

    fun onPresetSelected(preset: ViewportPreset) {
        val targetFormat = lockedFormatForPreset(preset)
        _uiState.update { state ->
            state.copy(
                activePreset = preset,
                activeDeviceFormat = targetFormat,
                slots = state.slots.map { slot ->
                    if (slot.isActive) {
                        slot.copy(
                            viewportMode = preset,
                            deviceFormat = targetFormat,
                            reloadVersion = slot.reloadVersion + 1
                        )
                    } else {
                        slot.copy(viewportMode = preset, deviceFormat = targetFormat)
                    }
                },
                logs = appendLog(
                    state.logs,
                    "Viewport locked: ${preset.displayName} (${targetFormat.displayName})",
                    LogLevel.INFO
                )
            )
        }
    }

    fun onUrlChanged(newUrl: String) {
        _uiState.update { it.copy(urlInput = newUrl) }
    }

    fun clearUrl() {
        _uiState.update { it.copy(urlInput = "") }
    }

    fun onReloadSecondsChanged(value: String) {
        val filtered = value.filter { it.isDigit() }.take(4)
        _uiState.update { it.copy(reloadSecondsInput = filtered) }
    }

    fun onRotateSecondsChanged(value: String) {
        val filtered = value.filter { it.isDigit() }.take(4)
        _uiState.update { it.copy(rotateSecondsInput = filtered) }
    }

    fun onTabCountChanged(value: String) {
        val filtered = value.filter { it.isDigit() }.take(2)
        _uiState.update { it.copy(tabCountInput = filtered) }
    }

    fun openProxyDialog() {
        _uiState.update { state ->
            val draft = if (state.proxyDraftText.isBlank() && state.proxies.isNotEmpty()) {
                state.proxies.joinToString("\n") { it.rawLine }
            } else {
                state.proxyDraftText
            }
            state.copy(showProxyDialog = true, proxyDraftText = draft)
        }
    }

    fun closeProxyDialog() {
        _uiState.update { it.copy(showProxyDialog = false) }
    }

    fun onProxyDraftChanged(text: String) {
        _uiState.update { it.copy(proxyDraftText = text) }
    }

    fun saveProxyDraft() {
        applyProxyListFromText(_uiState.value.proxyDraftText, sourceLabel = "manual input")
        _uiState.update { it.copy(showProxyDialog = false) }
    }

    fun clearProxyPool() {
        viewModelScope.launch {
            Socks5ProxyManager.applyWebViewProxy(null)
            _uiState.update { state ->
                state.copy(
                    proxies = emptyList(),
                    activeProxyIndex = -1,
                    proxyDraftText = "",
                    showProxyDialog = false,
                    logs = appendLog(state.logs, "SOCKS5 pool cleared (Direct mode)", LogLevel.WARN)
                )
            }
            refreshIpInfo(null)
        }
    }

    fun importProxiesFromUri(uri: Uri) {
        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver
                        .openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                }.getOrNull()
            }
            if (content.isNullOrBlank()) {
                _uiState.update { state ->
                    state.copy(
                        logs = appendLog(state.logs, "Could not read proxy file.", LogLevel.WARN)
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(proxyDraftText = content) }
            applyProxyListFromText(content, sourceLabel = "file upload")
        }
    }

    private fun applyProxyListFromText(rawText: String, sourceLabel: String) {
        val parsed = Socks5ProxyManager.parseProxyLines(rawText)
        if (parsed.isEmpty()) {
            viewModelScope.launch {
                Socks5ProxyManager.applyWebViewProxy(null)
                _uiState.update { state ->
                    state.copy(
                        proxies = emptyList(),
                        activeProxyIndex = -1,
                        logs = appendLog(
                            state.logs,
                            "No valid SOCKS5 proxies found in $sourceLabel.",
                            LogLevel.WARN
                        )
                    )
                }
                refreshIpInfo(null)
            }
            return
        }

        val firstProxy = parsed.first()
        viewModelScope.launch {
            val applied = Socks5ProxyManager.applyWebViewProxy(firstProxy)
            _uiState.update { state ->
                state.copy(
                    proxies = parsed,
                    activeProxyIndex = 0,
                    logs = appendLog(
                        state.logs,
                        "Loaded ${parsed.size} SOCKS5 proxy(s) via $sourceLabel. Active #1: ${firstProxy.displayEndpoint}" +
                            if (!applied) " (WebView proxy override unsupported)" else "",
                        LogLevel.SUCCESS
                    )
                )
            }
            refreshIpInfo(firstProxy)
        }
    }

    fun applyTabCount() {
        val requested = _uiState.value.tabCountInput.toIntOrNull()?.coerceIn(1, MAX_SLOTS) ?: 6
        _uiState.update { state ->
            val currentUrl = normalizeUrl(state.urlInput)
            val resolvedFormat = lockedFormatForPreset(state.activePreset)
            val newSlots = (1..requested).map { index ->
                val existing = state.slots.find { it.id == index }
                existing?.copy(
                    viewportMode = state.activePreset,
                    deviceFormat = resolvedFormat
                ) ?: SlotItem(
                    id = index,
                    isActive = state.isRunning && currentUrl != null,
                    url = currentUrl.orEmpty(),
                    viewportMode = state.activePreset,
                    deviceFormat = resolvedFormat,
                    reloadVersion = if (state.isRunning) 1 else 0
                )
            }
            state.copy(
                tabCountInput = requested.toString(),
                activeDeviceFormat = resolvedFormat,
                slots = newSlots,
                logs = appendLog(state.logs, "Applied $requested tab(s)", LogLevel.INFO)
            )
        }
    }

    fun toggleRun() {
        if (_uiState.value.isRunning) {
            stopMatrix()
        } else {
            startMatrix()
        }
    }

    fun startMatrix() {
        val normalizedUrl = normalizeUrl(_uiState.value.urlInput)
        if (normalizedUrl == null) {
            _uiState.update { state ->
                state.copy(
                    logs = appendLog(
                        state.logs,
                        "Invalid URL. Enter an http:// or https:// address.",
                        LogLevel.WARN
                    )
                )
            }
            return
        }

        val reloadSec = _uiState.value.reloadSecondsInput.toIntOrNull()?.coerceAtLeast(0) ?: 15
        val rotateSec = _uiState.value.rotateSecondsInput.toIntOrNull()?.coerceAtLeast(0) ?: 15
        val tabCount = _uiState.value.tabCountInput.toIntOrNull()?.coerceIn(1, MAX_SLOTS)
            ?: _uiState.value.slots.size.coerceIn(1, MAX_SLOTS)

        viewModelScope.launch {
            val selectedProxy = advanceOrCurrentProxy(advance = false)
            Socks5ProxyManager.applyWebViewProxy(selectedProxy)

            _uiState.update { state ->
                val preset = state.activePreset
                val format = lockedFormatForPreset(preset)
                val updatedSlots = (1..tabCount).map { index ->
                    val prev = state.slots.find { it.id == index }
                    SlotItem(
                        id = index,
                        isActive = true,
                        url = normalizedUrl,
                        viewportMode = preset,
                        deviceFormat = format,
                        isLoading = true,
                        progress = 5,
                        reloadVersion = (prev?.reloadVersion ?: 0) + 1
                    )
                }
                val proxyNote = selectedProxy?.let { " | Proxy #${state.activeProxyIndex + 1}: ${it.displayEndpoint}" } ?: ""
                state.copy(
                    urlInput = normalizedUrl,
                    tabCountInput = tabCount.toString(),
                    isRunning = true,
                    activeDeviceFormat = format,
                    reloadCounter = 0,
                    slots = updatedSlots,
                    logs = appendLog(
                        state.logs,
                        "Started: $tabCount tabs, mode=${preset.displayName}, reload=${reloadSec}s, rotate=${rotateSec}s$proxyNote",
                        LogLevel.SUCCESS
                    )
                )
            }

            refreshIpInfo(selectedProxy)
            scheduleTimers(reloadSec = reloadSec, rotateSec = rotateSec)
        }
    }

    fun stopMatrix() {
        reloadJob?.cancel()
        rotateJob?.cancel()
        reloadJob = null
        rotateJob = null
        _uiState.update { state ->
            state.copy(
                isRunning = false,
                slots = state.slots.map { it.copy(isLoading = false) },
                logs = appendLog(state.logs, "Stopped all slots.", LogLevel.WARN)
            )
        }
    }

    fun reloadSingleSlot(slotId: Int) {
        val fallbackUrl = normalizeUrl(_uiState.value.urlInput)
        viewModelScope.launch {
            val nextProxy = advanceOrCurrentProxy(advance = _uiState.value.proxies.isNotEmpty())
            if (nextProxy != null) {
                Socks5ProxyManager.applyWebViewProxy(nextProxy)
                refreshIpInfo(nextProxy)
            }
            _uiState.update { state ->
                val preset = state.activePreset
                val resolvedFormat = lockedFormatForPreset(preset)
                val updated = state.slots.map { slot ->
                    if (slot.id == slotId) {
                        val target = slot.url.ifBlank { fallbackUrl.orEmpty() }
                        if (target.isBlank()) {
                            slot
                        } else {
                            slot.copy(
                                isActive = true,
                                url = target,
                                viewportMode = preset,
                                deviceFormat = resolvedFormat,
                                isLoading = true,
                                progress = 5,
                                errorMessage = null,
                                reloadVersion = slot.reloadVersion + 1
                            )
                        }
                    } else {
                        slot
                    }
                }
                val proxyLog = nextProxy?.let { " via #${state.activeProxyIndex + 1} (${it.displayEndpoint})" } ?: ""
                state.copy(
                    activeDeviceFormat = resolvedFormat,
                    slots = updated,
                    logs = appendLog(state.logs, "Reloaded Slot $slotId$proxyLog", LogLevel.INFO)
                )
            }
        }
    }

    fun closeSlot(slotId: Int) {
        _uiState.update { state ->
            val updated = state.slots.map { slot ->
                if (slot.id == slotId) {
                    slot.copy(
                        isActive = false,
                        isLoading = false,
                        progress = 0,
                        errorMessage = null
                    )
                } else {
                    slot
                }
            }
            val anyActive = updated.any { it.isActive }
            if (!anyActive) {
                reloadJob?.cancel()
                rotateJob?.cancel()
                reloadJob = null
                rotateJob = null
            }
            state.copy(
                isRunning = if (anyActive) state.isRunning else false,
                slots = updated,
                logs = appendLog(state.logs, "Closed Slot $slotId", LogLevel.INFO)
            )
        }
    }

    fun openFullscreenSlot(slotId: Int) {
        _uiState.update { it.copy(fullscreenSlotId = slotId) }
    }

    fun closeFullscreenSlot() {
        _uiState.update { it.copy(fullscreenSlotId = null) }
    }

    fun onSlotPageStarted(slotId: Int) {
        _uiState.update { state ->
            state.copy(
                slots = state.slots.map { slot ->
                    if (slot.id == slotId && slot.errorMessage != null) {
                        slot.copy(errorMessage = null)
                    } else {
                        slot
                    }
                }
            )
        }
    }

    fun onSlotProgress(slotId: Int, progress: Int, title: String?) {
        _uiState.update { state ->
            state.copy(
                slots = state.slots.map { slot ->
                    if (slot.id == slotId) {
                        slot.copy(
                            progress = progress,
                            isLoading = progress in 1..99,
                            pageTitle = title ?: slot.pageTitle
                        )
                    } else {
                        slot
                    }
                }
            )
        }
    }

    fun onSlotError(slotId: Int, description: String) {
        _uiState.update { state ->
            state.copy(
                slots = state.slots.map { slot ->
                    if (slot.id == slotId) {
                        slot.copy(isLoading = false, errorMessage = description)
                    } else {
                        slot
                    }
                },
                logs = appendLog(state.logs, "Slot $slotId error: $description", LogLevel.WARN)
            )
        }
    }

    fun toggleConsoleExpanded() {
        _uiState.update { it.copy(isConsoleExpanded = !it.isConsoleExpanded) }
    }

    fun clearLogs() {
        _uiState.update { state ->
            state.copy(logs = listOf(createLog("Console cleared.", LogLevel.INFO)))
        }
    }

    private fun scheduleTimers(reloadSec: Int, rotateSec: Int) {
        reloadJob?.cancel()
        rotateJob?.cancel()

        if (reloadSec > 0) {
            reloadJob = viewModelScope.launch {
                while (isActive) {
                    delay(reloadSec * 1000L)
                    if (!_uiState.value.isRunning) break

                    val nextProxy = if (rotateSec == 0 && _uiState.value.proxies.isNotEmpty()) {
                        advanceOrCurrentProxy(advance = true).also {
                            Socks5ProxyManager.applyWebViewProxy(it)
                            refreshIpInfo(it)
                        }
                    } else {
                        currentActiveProxy()
                    }

                    _uiState.update { state ->
                        if (!state.isRunning) return@update state
                        val nextCount = state.reloadCounter + 1
                        val preset = state.activePreset
                        val format = lockedFormatForPreset(preset)
                        val proxyInfo = nextProxy?.let {
                            " | Proxy #${state.activeProxyIndex + 1}/${state.proxies.size}: ${it.displayEndpoint}"
                        } ?: ""
                        state.copy(
                            reloadCounter = nextCount,
                            activeDeviceFormat = format,
                            slots = state.slots.map { slot ->
                                if (slot.isActive) {
                                    slot.copy(
                                        viewportMode = preset,
                                        deviceFormat = format,
                                        isLoading = true,
                                        progress = 5,
                                        errorMessage = null,
                                        reloadVersion = slot.reloadVersion + 1
                                    )
                                } else {
                                    slot
                                }
                            },
                            logs = appendLog(
                                state.logs,
                                "Reloaded all slots (#$nextCount)$proxyInfo",
                                LogLevel.SUCCESS
                            )
                        )
                    }
                }
            }
        }

        if (rotateSec > 0) {
            rotateJob = viewModelScope.launch {
                while (isActive) {
                    delay(rotateSec * 1000L)
                    if (!_uiState.value.isRunning) break

                    val isResponsiveAuto = _uiState.value.activePreset == ViewportPreset.RESPONSIVE
                    if (isResponsiveAuto) {
                        formatIndex = (formatIndex + 1) % formatCycle.size
                    }

                    val nextProxy = if (_uiState.value.proxies.isNotEmpty()) {
                        advanceOrCurrentProxy(advance = true).also {
                            Socks5ProxyManager.applyWebViewProxy(it)
                            refreshIpInfo(it)
                        }
                    } else {
                        null
                    }

                    _uiState.update { state ->
                        if (!state.isRunning) return@update state
                        val preset = state.activePreset
                        val resolvedFormat = lockedFormatForPreset(preset)
                        val proxyTag = nextProxy?.let {
                            " | IP/PROXY #${state.activeProxyIndex + 1}/${state.proxies.size}: ${it.displayEndpoint}"
                        } ?: " | Direct IP"
                        val shouldReloadSlot = isResponsiveAuto || nextProxy != null
                        state.copy(
                            activeDeviceFormat = resolvedFormat,
                            slots = state.slots.map { slot ->
                                if (slot.isActive) {
                                    slot.copy(
                                        viewportMode = preset,
                                        deviceFormat = resolvedFormat,
                                        isLoading = if (shouldReloadSlot) true else slot.isLoading,
                                        progress = if (shouldReloadSlot) 5 else slot.progress,
                                        errorMessage = if (shouldReloadSlot) null else slot.errorMessage,
                                        reloadVersion = if (shouldReloadSlot) slot.reloadVersion + 1 else slot.reloadVersion
                                    )
                                } else {
                                    slot
                                }
                            },
                            logs = appendLog(
                                state.logs,
                                "Rotated (${rotateSec}s): MODE=${preset.displayName}, FMT=${resolvedFormat.displayName}$proxyTag",
                                LogLevel.INFO
                            )
                        )
                    }
                }
            }
        }
    }

    private fun currentActiveProxy(): Socks5Proxy? {
        val state = _uiState.value
        if (state.proxies.isEmpty()) return null
        val idx = state.activeProxyIndex.coerceIn(0, state.proxies.lastIndex)
        return state.proxies[idx]
    }

    private fun advanceOrCurrentProxy(advance: Boolean): Socks5Proxy? {
        val list = _uiState.value.proxies
        if (list.isEmpty()) {
            _uiState.update { it.copy(activeProxyIndex = -1) }
            return null
        }
        val currentIdx = _uiState.value.activeProxyIndex
        val nextIdx = if (!advance && currentIdx in list.indices) {
            currentIdx
        } else {
            (currentIdx + 1) % list.size
        }
        _uiState.update { it.copy(activeProxyIndex = nextIdx) }
        return list[nextIdx]
    }

    private fun refreshIpInfo(proxy: Socks5Proxy?) {
        ipLookupJob?.cancel()
        ipLookupJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    ipGeoInfo = state.ipGeoInfo.copy(isFetching = true, ip = "Checking...")
                )
            }
            val info = Socks5ProxyManager.fetchIpGeoInfo(proxy)
            _uiState.update { state ->
                val logMsg = if (info.isError) {
                    "IP lookup failed (${proxy?.displayEndpoint ?: "Direct"})"
                } else {
                    "Resolved IP=${info.ip}, Country=${info.country}, City=${info.city}"
                }
                state.copy(
                    ipGeoInfo = info,
                    logs = appendLog(
                        state.logs,
                        logMsg,
                        if (info.isError) LogLevel.WARN else LogLevel.INFO
                    )
                )
            }
        }
    }

    private fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.US)
        if (lower.startsWith("javascript:") || lower.startsWith("file:") || lower.startsWith("data:")) {
            return null
        }
        return if (lower.startsWith("http://") || lower.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun createLog(message: String, level: LogLevel): LogEntry {
        logSequence += 1
        return LogEntry(
            id = logSequence,
            timestamp = timeFormat.format(Date()),
            message = message,
            level = level
        )
    }

    private fun appendLog(
        existing: List<LogEntry>,
        message: String,
        level: LogLevel
    ): List<LogEntry> {
        return (existing + createLog(message, level)).takeLast(MAX_LOG_LINES)
    }

    override fun onCleared() {
        super.onCleared()
        reloadJob?.cancel()
        rotateJob?.cancel()
        ipLookupJob?.cancel()
    }

    companion object {
        const val MAX_SLOTS = 12
        private const val MAX_LOG_LINES = 80
    }
}
