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

enum class DeviceCategory {
    IPHONE, ANDROID, DESKTOP
}

data class DeviceFingerprintProfile(
    val deviceName: String,
    val category: DeviceCategory,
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
        private val rng = Random()

        private data class DevicePreset(
            val name: String,
            val category: DeviceCategory,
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

        private val IPHONE_PRESETS = listOf(
            DevicePreset(
                "iPhone 16 Pro Max", DeviceCategory.IPHONE,
                "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 440, 956, 3.0f, 6, 8,
                "Apple Inc.", "Apple GPU"
            ),
            DevicePreset(
                "iPhone 15 Pro Max", DeviceCategory.IPHONE,
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 430, 932, 3.0f, 6, 8,
                "Apple Inc.", "Apple GPU"
            ),
            DevicePreset(
                "iPhone 15 Pro", DeviceCategory.IPHONE,
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 393, 852, 3.0f, 6, 8,
                "Apple Inc.", "Apple GPU"
            ),
            DevicePreset(
                "iPhone 14 Pro Max", DeviceCategory.IPHONE,
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 430, 932, 3.0f, 6, 6,
                "Apple Inc.", "Apple GPU"
            ),
            DevicePreset(
                "iPhone 14", DeviceCategory.IPHONE,
                "Mozilla/5.0 (iPhone; CPU iPhone OS 16_7_8 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 390, 844, 3.0f, 6, 6,
                "Apple Inc.", "Apple GPU"
            ),
            DevicePreset(
                "iPhone 13 Pro", DeviceCategory.IPHONE,
                "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1",
                "iPhone", "Apple Computer, Inc.", 390, 844, 3.0f, 6, 6,
                "Apple Inc.", "Apple GPU"
            )
        )

        private val ANDROID_PRESETS = listOf(
            DevicePreset(
                "Samsung Galaxy S24 Ultra", DeviceCategory.ANDROID,
                "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 384, 854, 3.0f, 8, 12,
                "Qualcomm", "Adreno (TM) 750"
            ),
            DevicePreset(
                "Samsung Galaxy S23 Ultra", DeviceCategory.ANDROID,
                "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.104 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 384, 854, 3.0f, 8, 12,
                "Qualcomm", "Adreno (TM) 740"
            ),
            DevicePreset(
                "Samsung Galaxy Z Fold 5", DeviceCategory.ANDROID,
                "Mozilla/5.0 (Linux; Android 14; SM-F946B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.6723.107 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 373, 838, 3.0f, 8, 12,
                "Qualcomm", "Adreno (TM) 740"
            ),
            DevicePreset(
                "Samsung Galaxy A55 5G", DeviceCategory.ANDROID,
                "Mozilla/5.0 (Linux; Android 14; SM-A556E) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.81 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 360, 800, 3.0f, 8, 8,
                "Samsung", "Samsung Xclipse 530"
            ),
            DevicePreset(
                "Google Pixel 9 Pro XL", DeviceCategory.ANDROID,
                "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro XL) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 412, 915, 2.625f, 8, 16,
                "ARM", "Mali-G715"
            ),
            DevicePreset(
                "Google Pixel 8 Pro", DeviceCategory.ANDROID,
                "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.104 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 412, 915, 2.625f, 8, 12,
                "ARM", "Mali-G715"
            ),
            DevicePreset(
                "OnePlus 12", DeviceCategory.ANDROID,
                "Mozilla/5.0 (Linux; Android 14; CPH2581) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.81 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 412, 919, 3.5f, 8, 16,
                "Qualcomm", "Adreno (TM) 750"
            ),
            DevicePreset(
                "Xiaomi 14 Ultra", DeviceCategory.ANDROID,
                "Mozilla/5.0 (Linux; Android 14; 24030PN60G) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
                "Linux armv81", "Google Inc.", 412, 915, 3.0f, 8, 16,
                "Qualcomm", "Adreno (TM) 750"
            )
        )

        private val DESKTOP_PRESETS = listOf(
            DevicePreset(
                "Windows 11 PC (Chrome)", DeviceCategory.DESKTOP,
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                "Win32", "Google Inc.", 1366, 768, 1.0f, 8, 16,
                "Google Inc. (NVIDIA)", "ANGLE (NVIDIA, NVIDIA GeForce RTX 4060 Direct3D11 vs_5_0 ps_5_0)"
            ),
            DevicePreset(
                "MacBook Pro M3 (Safari)", DeviceCategory.DESKTOP,
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_6_1) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Safari/605.1.15",
                "MacIntel", "Apple Computer, Inc.", 1440, 900, 2.0f, 12, 16,
                "Apple Inc.", "Apple M3 Pro"
            ),
            DevicePreset(
                "Windows 10 Workstation", DeviceCategory.DESKTOP,
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36",
                "Win32", "Google Inc.", 1280, 800, 1.0f, 12, 32,
                "Google Inc. (Intel)", "ANGLE (Intel, Intel(R) Iris(R) Xe Graphics Direct3D11 vs_5_0 ps_5_0)"
            )
        )

        private val ALL_PRESETS = IPHONE_PRESETS + ANDROID_PRESETS + DESKTOP_PRESETS

        fun allDeviceNames(): List<String> = ALL_PRESETS.map { it.name }

        fun randomForCategory(category: DeviceCategory, excludeName: String? = null, enabled: Boolean = true): DeviceFingerprintProfile {
            val pool = when (category) {
                DeviceCategory.IPHONE -> IPHONE_PRESETS
                DeviceCategory.ANDROID -> ANDROID_PRESETS
                DeviceCategory.DESKTOP -> DESKTOP_PRESETS
            }
            val filtered = if (pool.size > 1 && excludeName != null) {
                pool.filter { !it.name.equals(excludeName, ignoreCase = true) }
            } else {
                pool
            }
            val preset = filtered[rng.nextInt(filtered.size)]
            return toProfile(preset, enabled)
        }

        fun createByName(deviceName: String, enabled: Boolean = true): DeviceFingerprintProfile {
            val preset = ALL_PRESETS.find { it.name.equals(deviceName, ignoreCase = true) } ?: ANDROID_PRESETS[0]
            return toProfile(preset, enabled)
        }

        private fun toProfile(preset: DevicePreset, enabled: Boolean): DeviceFingerprintProfile {
            val seed = (rng.nextDouble() * 0.0009) + 0.0001
            return DeviceFingerprintProfile(
                deviceName = preset.name,
                category = preset.category,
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
