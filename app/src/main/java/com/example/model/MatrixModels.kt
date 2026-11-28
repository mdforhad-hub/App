package com.example.model

enum class ViewportPreset(
    val displayName: String,
    val shortCode: String,
    val description: String
) {
    RESPONSIVE("Responsive", "AUTO", "Auto-rotates Mobile, Tablet & Desktop formats"),
    MOBILE("Mobile", "MOB", "Handheld responsive viewport"),
    TABLET("Tablet", "TAB", "Medium tablet viewport"),
    DESKTOP("Desktop", "DSK", "Wide desktop viewport with overview scaling"),
    CUSTOM("Custom", "CST", "Custom viewport scaling")
}

enum class DeviceFormat(
    val displayName: String,
    val shortCode: String,
    val viewportPreset: ViewportPreset,
    val userAgent: String?
) {
    ANDROID_MOBILE(
        displayName = "Android Mobile",
        shortCode = "MOB",
        viewportPreset = ViewportPreset.MOBILE,
        userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    ),
    ANDROID_TABLET(
        displayName = "Android Tablet",
        shortCode = "TAB",
        viewportPreset = ViewportPreset.TABLET,
        userAgent = "Mozilla/5.0 (Linux; Android 14; SM-X810) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    ),
    DESKTOP_LINUX(
        displayName = "Desktop Chrome",
        shortCode = "DSK",
        viewportPreset = ViewportPreset.DESKTOP,
        userAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    ),
    COMPACT_DEVICE(
        displayName = "Compact View",
        shortCode = "CMP",
        viewportPreset = ViewportPreset.CUSTOM,
        userAgent = "Mozilla/5.0 (Linux; Android 13; SM-A536B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    )
}

enum class NetworkTransport(val label: String) {
    WIFI("Wi-Fi"),
    CELLULAR("Cellular"),
    ETHERNET("Ethernet"),
    OTHER("Online"),
    OFFLINE("Offline")
}

enum class LogLevel {
    INFO,
    SUCCESS,
    WARN
}

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val message: String,
    val level: LogLevel = LogLevel.INFO
)

data class Socks5Proxy(
    val id: Int,
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null,
    val rawLine: String
) {
    val displayEndpoint: String
        get() = "$host:$port"

    val hasAuth: Boolean
        get() = !username.isNullOrBlank()
}

data class IpGeoInfo(
    val ip: String = "Checking...",
    val country: String = "--",
    val city: String = "--",
    val isFetching: Boolean = false,
    val isError: Boolean = false
)

data class SlotItem(
    val id: Int,
    val isActive: Boolean = false,
    val url: String = "",
    val viewportMode: ViewportPreset = ViewportPreset.MOBILE,
    val deviceFormat: DeviceFormat = DeviceFormat.ANDROID_MOBILE,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val reloadVersion: Int = 0,
    val pageTitle: String? = null,
    val errorMessage: String? = null
)

data class MatrixUiState(
    val networkTransport: NetworkTransport = NetworkTransport.OFFLINE,
    val deviceModel: String = "",
    val osVersion: String = "",
    val localeTag: String = "",
    val ipGeoInfo: IpGeoInfo = IpGeoInfo(),
    val activePreset: ViewportPreset = ViewportPreset.RESPONSIVE,
    val activeDeviceFormat: DeviceFormat = DeviceFormat.ANDROID_MOBILE,
    val urlInput: String = "https://example.com",
    val reloadSecondsInput: String = "15",
    val rotateSecondsInput: String = "15",
    val tabCountInput: String = "6",
    val proxies: List<Socks5Proxy> = emptyList(),
    val activeProxyIndex: Int = -1,
    val proxyDraftText: String = "",
    val showProxyDialog: Boolean = false,
    val isRunning: Boolean = false,
    val isConsoleExpanded: Boolean = false,
    val fullscreenSlotId: Int? = null,
    val reloadCounter: Int = 0,
    val slots: List<SlotItem> = (1..6).map { SlotItem(id = it) },
    val logs: List<LogEntry> = emptyList()
)
