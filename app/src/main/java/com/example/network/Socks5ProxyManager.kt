package com.example.network

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.model.IpGeoInfo
import com.example.model.Socks5Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

object Socks5ProxyManager {

    const val MAX_PROXIES = 100

    private val authCredentials = ConcurrentHashMap<String, Pair<String, String>>()

    init {
        Authenticator.setDefault(object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication? {
                if (requestorType == RequestorType.PROXY) {
                    val key = "${requestingHost}:${requestingPort}"
                    val creds = authCredentials[key] ?: authCredentials["*:$requestingPort"]
                    if (creds != null) {
                        return PasswordAuthentication(creds.first, creds.second.toCharArray())
                    }
                }
                return null
            }
        })
    }

    fun parseProxyLines(rawText: String): List<Socks5Proxy> {
        val result = mutableListOf<Socks5Proxy>()
        val lines = rawText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }

        for (line in lines) {
            if (result.size >= MAX_PROXIES) break
            val parsed = parseSingleLine(id = result.size + 1, raw = line)
            if (parsed != null) {
                result.add(parsed)
            }
        }
        return result
    }

    private fun parseSingleLine(id: Int, raw: String): Socks5Proxy? {
        val cleaned = raw
            .removePrefix("socks5://")
            .removePrefix("socks5h://")
            .removePrefix("socks://")
            .trim()

        // Format: user:pass@host:port
        if (cleaned.contains("@")) {
            val parts = cleaned.split("@", limit = 2)
            val userPass = parts[0].split(":", limit = 2)
            val hostPort = parts[1].split(":", limit = 2)
            if (hostPort.size == 2) {
                val host = hostPort[0].trim()
                val port = hostPort[1].trim().toIntOrNull()
                if (host.isNotEmpty() && port != null && port in 1..65535) {
                    val user = userPass.getOrNull(0)?.trim().takeIf { !it.isNullOrEmpty() }
                    val pass = userPass.getOrNull(1)?.trim().orEmpty()
                    return Socks5Proxy(id, host, port, user, pass, raw)
                }
            }
            return null
        }

        val colonParts = cleaned.split(":")
        return when (colonParts.size) {
            // Format: host:port
            2 -> {
                val host = colonParts[0].trim()
                val port = colonParts[1].trim().toIntOrNull()
                if (host.isNotEmpty() && port != null && port in 1..65535) {
                    Socks5Proxy(id, host, port, null, null, raw)
                } else {
                    null
                }
            }
            // Format: host:port:user:pass
            4 -> {
                val host = colonParts[0].trim()
                val port = colonParts[1].trim().toIntOrNull()
                val user = colonParts[2].trim().takeIf { it.isNotEmpty() }
                val pass = colonParts[3].trim()
                if (host.isNotEmpty() && port != null && port in 1..65535) {
                    Socks5Proxy(id, host, port, user, pass, raw)
                } else {
                    null
                }
            }
            else -> null
        }
    }

    suspend fun applyWebViewProxy(proxy: Socks5Proxy?): Boolean {
        return withContext(Dispatchers.Main) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                return@withContext false
            }
            val controller = runCatching { ProxyController.getInstance() }.getOrNull()
                ?: return@withContext false

            val mainExecutor = Executor { runnable -> runnable.run() }

            if (proxy == null) {
                suspendCoroutine { cont ->
                    controller.clearProxyOverride(mainExecutor) {
                        cont.resume(true)
                    }
                }
            } else {
                val config = ProxyConfig.Builder()
                    .addProxyRule("socks5://${proxy.host}:${proxy.port}")
                    .build()
                suspendCoroutine { cont ->
                    controller.setProxyOverride(config, mainExecutor) {
                        cont.resume(true)
                    }
                }
            }
        }
    }

    suspend fun fetchIpGeoInfo(proxy: Socks5Proxy?): IpGeoInfo = withContext(Dispatchers.IO) {
        if (proxy != null && !proxy.username.isNullOrBlank()) {
            authCredentials["${proxy.host}:${proxy.port}"] =
                proxy.username to (proxy.password ?: "")
        }

        val clientBuilder = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)

        if (proxy != null) {
            clientBuilder.proxy(
                Proxy(Proxy.Type.SOCKS, InetSocketAddress(proxy.host, proxy.port))
            )
        } else {
            clientBuilder.proxy(Proxy.NO_PROXY)
        }

        val client = clientBuilder.build()

        val primary = queryIpWhoIs(client)
        if (primary != null) return@withContext primary

        val fallback = queryIpApiCo(client)
        if (fallback != null) return@withContext fallback

        IpGeoInfo(
            ip = if (proxy != null) "Proxy Error" else "Unavailable",
            country = "--",
            city = "--",
            isFetching = false,
            isError = true
        )
    }

    private fun queryIpWhoIs(client: OkHttpClient): IpGeoInfo? {
        return runCatching {
            val request = Request.Builder()
                .url("https://ipwho.is/")
                .header("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val json = JSONObject(body)
                if (!json.optBoolean("success", true)) return null
                val ip = json.optString("ip").takeIf { it.isNotBlank() } ?: return null
                val country = json.optString("country").ifBlank { "Unknown" }
                val city = json.optString("city").ifBlank { "Unknown" }
                IpGeoInfo(
                    ip = ip,
                    country = country,
                    city = city,
                    isFetching = false,
                    isError = false
                )
            }
        }.getOrNull()
    }

    private fun queryIpApiCo(client: OkHttpClient): IpGeoInfo? {
        return runCatching {
            val request = Request.Builder()
                .url("https://ipapi.co/json/")
                .header("Accept", "application/json")
                .header("User-Agent", "WebMatrix/1.0")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val json = JSONObject(body)
                val ip = json.optString("ip").takeIf { it.isNotBlank() } ?: return null
                val country = json.optString("country_name").ifBlank { "Unknown" }
                val city = json.optString("city").ifBlank { "Unknown" }
                IpGeoInfo(
                    ip = ip,
                    country = country,
                    city = city,
                    isFetching = false,
                    isError = false
                )
            }
        }.getOrNull()
    }
}
