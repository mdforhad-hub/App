package com.webmatrix.app

import java.util.Random

data class ProxyConfig(
    val type: String = "SOCKS5",
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null
) {
    fun displayLabel(): String = "$host:$port"

    companion object {
        fun parseList(raw: String): List<ProxyConfig> {
            return raw.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapNotNull { parseLine(it) }
        }

        fun parseLine(line: String): ProxyConfig? {
            var clean = line.trim()
            var type = "SOCKS5"
            if (clean.startsWith("socks5://", ignoreCase = true)) {
                type = "SOCKS5"
                clean = clean.substring(9)
            } else if (clean.startsWith("http://", ignoreCase = true)) {
                type = "HTTP"
                clean = clean.substring(7)
            } else if (clean.startsWith("https://", ignoreCase = true)) {
                type = "HTTP"
                clean = clean.substring(8)
            }

            if (clean.contains("@")) {
                val atParts = clean.split("@", limit = 2)
                val authParts = atParts[0].split(":", limit = 2)
                val hostParts = atParts[1].split(":", limit = 2)
                if (hostParts.size == 2) {
                    val port = hostParts[1].toIntOrNull() ?: return null
                    return ProxyConfig(
                        type = type,
                        host = hostParts[0],
                        port = port,
                        username = authParts.getOrNull(0),
                        password = authParts.getOrNull(1)
                    )
                }
            }

            val parts = clean.split(":")
            if (parts.size >= 2) {
                val host = parts[0]
                val port = parts[1].toIntOrNull() ?: return null
                val user = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }
                val pass = parts.getOrNull(3)?.takeIf { it.isNotEmpty() }
                return ProxyConfig(type, host, port, user, pass)
            }
            return null
        }
    }
}

data class DeviceFingerprintProfile(
    val deviceName: String,
    val userAgent: String,
    val platform: String,
    val vendor: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val devicePixelRatio: Float,
    val hardwareConcurrency: Int,
    val deviceMemory: Int,
    val webglVendor: String,
    val webglRenderer: String,
    val canvasNoiseSeed: Double,
    val isRealFingerprintEnabled: Boolean = true
) {
    companion object {
        private data class DevicePreset(
            val name: String,
            val ua: String,
            val platform: String,
            val vendor: String,
            val w: Int,
            val h: Int,
            val dpr: Float,
            val cores: Int,
            val ram: Int,
            val gpuVendor: String,
            val gpuRenderer: String
        )

        private val PRESETS = listOf(
            DevicePreset(
                "iPhone 15 Pro Max",
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 430, 932, 3.0f, 6, 8,
                "Apple Inc.", "Apple GPU"
            ),
            DevicePreset(
                "iPhone 14 Pro",
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 393, 852, 3.0f, 6, 6,
                "Apple Inc.", "Apple GPU"
            ),
            DevicePreset(
                "iPhone 13",
                "Mozilla/5.0 (iPhone; CPU iPhone OS 16_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 390, 844, 3.0f, 6, 4,
                "Apple Inc.", "Apple GPU"
            ),
            DevicePreset(
                "Samsung Galaxy S24 Ultra",
                "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 384, 854, 3.0f, 8, 12,
                "Qualcomm", "Adreno (TM) 750"
            ),
            DevicePreset(
                "Google Pixel 8 Pro",
                "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.104 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 412, 915, 2.625f, 8, 12,
                "ARM", "Mali-G715"
            ),
            DevicePreset(
                "OnePlus 12",
                "Mozilla/5.0 (Linux; Android 14; CPH2581) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.81 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 412, 919, 3.5f, 8, 16,
                "Qualcomm", "Adreno (TM) 750"
            ),
            DevicePreset(
                "Xiaomi 14 Pro",
                "Mozilla/5.0 (Linux; Android 14; 23116PN5BC) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.6723.107 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 412, 915, 3.0f, 8, 12,
                "Qualcomm", "Adreno (TM) 750"
            ),
            DevicePreset(
                "Redmi Note 13 Pro",
                "Mozilla/5.0 (Linux; Android 14; 23129RAA4G Build/UKQ1.231003.002) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 393, 873, 2.75f, 8, 8,
                "Qualcomm", "Adreno (TM) 710"
            )
        )

        fun allDeviceNames(): List<String> = PRESETS.map { it.name }

        fun createForSlot(slotIndex: Int, forceIphone: Boolean = false, enabled: Boolean = true): DeviceFingerprintProfile {
            val pool = if (forceIphone) PRESETS.filter { it.platform == "iPhone" } else PRESETS
            val preset = pool[slotIndex % pool.size]
            val seed = (Random().nextDouble() * 0.0009) + 0.0001
            return DeviceFingerprintProfile(
                deviceName = preset.name,
                userAgent = preset.ua,
                platform = preset.platform,
                vendor = preset.vendor,
                screenWidth = preset.w,
                screenHeight = preset.h,
                devicePixelRatio = preset.dpr,
                hardwareConcurrency = preset.cores,
                deviceMemory = preset.ram,
                webglVendor = preset.gpuVendor,
                webglRenderer = preset.gpuRenderer,
                canvasNoiseSeed = seed,
                isRealFingerprintEnabled = enabled
            )
        }

        fun createByName(deviceName: String, enabled: Boolean = true): DeviceFingerprintProfile {
            val preset = PRESETS.find { it.name.equals(deviceName, ignoreCase = true) } ?: PRESETS[0]
            val seed = (Random().nextDouble() * 0.0009) + 0.0001
            return DeviceFingerprintProfile(
                deviceName = preset.name,
                userAgent = preset.ua,
                platform = preset.platform,
                vendor = preset.vendor,
                screenWidth = preset.w,
                screenHeight = preset.h,
                devicePixelRatio = preset.dpr,
                hardwareConcurrency = preset.cores,
                deviceMemory = preset.ram,
                webglVendor = preset.gpuVendor,
                webglRenderer = preset.gpuRenderer,
                canvasNoiseSeed = seed,
                isRealFingerprintEnabled = enabled
            )
        }
    }
}
