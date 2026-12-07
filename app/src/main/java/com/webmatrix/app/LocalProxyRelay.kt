package com.webmatrix.app

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * High-Stability Local HTTP/HTTPS CONNECT Tunnel Relay for Android WebView.
 * Fixes net::ERR_EMPTY_RESPONSE when using SOCKS5/HTTP proxies by:
 * 1) Keeping ONE persistent local proxy listener (`127.0.0.1:localPort`) so Chromium's global
 *    ProxyController is NEVER torn down mid-request when loading multiple tabs.
 * 2) Using half-close (`shutdownOutput()`) during bidirectional piping so HTTPS TLS responses
 *    are never truncated when the client finishes sending its request.
 * 3) Retrying upstream proxy handshake (up to 2 attempts across healthy pool entries) if a proxy
 *    times out or drops, preventing empty 0-byte responses.
 */
class LocalProxyRelay(
    @Volatile var upstream: ProxyConfig? = null
) {
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val proxyList = CopyOnWriteArrayList<ProxyConfig>()
    private val rrIndex = AtomicInteger(0)

    val localPort: Int
        get() = serverSocket?.localPort ?: -1

    fun setProxyPool(proxies: List<ProxyConfig>) {
        proxyList.clear()
        proxyList.addAll(proxies)
        upstream = proxies.firstOrNull()
    }

    fun advanceRotation(step: Int = 1) {
        if (proxyList.isNotEmpty()) {
            rrIndex.addAndGet(step)
        }
    }

    private fun pickUpstream(attempt: Int): ProxyConfig? {
        if (proxyList.isEmpty()) return upstream
        val idx = Math.floorMod(rrIndex.getAndIncrement() + attempt, proxyList.size)
        return proxyList[idx]
    }

    fun start(): Int {
        if (running.get() && serverSocket != null && !serverSocket!!.isClosed) {
            return localPort
        }
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress("127.0.0.1", 0))
        serverSocket = ss
        running.set(true)
        executor.execute {
            while (running.get() && !ss.isClosed) {
                try {
                    val client = ss.accept()
                    client.soTimeout = 45000
                    client.tcpNoDelay = true
                    client.keepAlive = true
                    executor.execute { handleClient(client) }
                } catch (_: Exception) {
                }
            }
        }
        return ss.localPort
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        try { executor.shutdownNow() } catch (_: Exception) {}
    }

    private fun handleClient(client: Socket) {
        var remote: Socket? = null
        var clientOut: OutputStream? = null
        var headersSentToClient = false
        try {
            val clientIn = client.getInputStream()
            clientOut = client.getOutputStream()

            val headerBytes = readHttpHeaders(clientIn)
            if (headerBytes.isEmpty()) {
                client.close()
                return
            }
            val headerStr = String(headerBytes, StandardCharsets.ISO_8859_1)
            val lines = headerStr.split("\r\n")
            val requestLine = lines.firstOrNull() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return

            val method = parts[0].uppercase()
            val target = parts[1]

            var targetHost = ""
            var targetPort = 80

            if (method == "CONNECT") {
                val hp = target.split(":")
                targetHost = hp[0]
                targetPort = hp.getOrNull(1)?.toIntOrNull() ?: 443
            } else {
                val withoutProto = target.removePrefix("http://").removePrefix("https://")
                val hostPart = withoutProto.substringBefore("/")
                val hp = hostPart.split(":")
                targetHost = hp[0]
                targetPort = hp.getOrNull(1)?.toIntOrNull() ?: 80
            }

            // Connect upstream (with automatic retry on proxy failure so WebView never sees ERR_EMPTY_RESPONSE)
            var connectedRemote: Socket? = null
            var lastError: Exception? = null
            val maxAttempts = if (proxyList.size > 1) 3 else 2

            for (attempt in 0 until maxAttempts) {
                val proxy = pickUpstream(attempt)
                try {
                    connectedRemote = if (proxy == null) {
                        val s = Socket()
                        s.tcpNoDelay = true
                        s.keepAlive = true
                        s.connect(InetSocketAddress(targetHost, targetPort), 15000)
                        s.soTimeout = 45000
                        if (method != "CONNECT") {
                            val rewritten = rewriteRequestHeaders(headerStr)
                            s.getOutputStream().write(rewritten.toByteArray(StandardCharsets.ISO_8859_1))
                            s.getOutputStream().flush()
                        }
                        s
                    } else if (proxy.type == "SOCKS5") {
                        val s = connectViaSocks5(proxy, targetHost, targetPort)
                        if (method != "CONNECT") {
                            val rewritten = rewriteRequestHeaders(headerStr)
                            s.getOutputStream().write(rewritten.toByteArray(StandardCharsets.ISO_8859_1))
                            s.getOutputStream().flush()
                        }
                        s
                    } else {
                        connectViaHttpProxy(proxy, method, targetHost, targetPort, headerStr)
                    }
                    break
                } catch (e: Exception) {
                    lastError = e
                    try { connectedRemote?.close() } catch (_: Exception) {}
                    connectedRemote = null
                }
            }

            if (connectedRemote == null) {
                throw lastError ?: IllegalStateException("Unable to establish upstream tunnel")
            }
            remote = connectedRemote

            if (method == "CONNECT") {
                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                clientOut.flush()
            }
            headersSentToClient = true

            val rIn = remote.getInputStream()
            val rOut = remote.getOutputStream()

            val t1 = Thread {
                pipe(clientIn, rOut)
                try { remote.shutdownOutput() } catch (_: Exception) {}
            }
            val t2 = Thread {
                pipe(rIn, clientOut)
                try { client.shutdownOutput() } catch (_: Exception) {}
            }
            t1.start()
            t2.start()
            t1.join()
            t2.join()
        } catch (_: Exception) {
            if (!headersSentToClient && clientOut != null) {
                try {
                    val errResp = "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    clientOut.write(errResp.toByteArray(StandardCharsets.ISO_8859_1))
                    clientOut.flush()
                } catch (_: Exception) {
                }
            }
        } finally {
            try { client.close() } catch (_: Exception) {}
            try { remote?.close() } catch (_: Exception) {}
        }
    }

    private fun connectViaHttpProxy(
        proxy: ProxyConfig,
        method: String,
        targetHost: String,
        targetPort: Int,
        rawHeaderStr: String
    ): Socket {
        val sock = Socket()
        sock.tcpNoDelay = true
        sock.keepAlive = true
        sock.connect(InetSocketAddress(proxy.host, proxy.port), 15000)
        sock.soTimeout = 45000
        val out = sock.getOutputStream()
        val inp = sock.getInputStream()

        val authHeader = if (!proxy.username.isNullOrEmpty()) {
            val token = Base64.getEncoder().encodeToString(
                "${proxy.username}:${proxy.password ?: ""}".toByteArray(StandardCharsets.UTF_8)
            )
            "Proxy-Authorization: Basic $token\r\n"
        } else ""

        if (method == "CONNECT") {
            val connectReq = "CONNECT $targetHost:$targetPort HTTP/1.1\r\n" +
                "Host: $targetHost:$targetPort\r\n" +
                authHeader +
                "Proxy-Connection: keep-alive\r\n\r\n"
            out.write(connectReq.toByteArray(StandardCharsets.ISO_8859_1))
            out.flush()

            val respBytes = readHttpHeaders(inp)
            val respStr = String(respBytes, StandardCharsets.ISO_8859_1)
            val statusLine = respStr.lines().firstOrNull() ?: ""
            if (!statusLine.contains(" 200 ")) {
                sock.close()
                throw IllegalStateException("HTTP proxy CONNECT failed: $statusLine")
            }
        } else {
            val injectedHeaders = injectProxyAuth(rawHeaderStr, authHeader)
            out.write(injectedHeaders.toByteArray(StandardCharsets.ISO_8859_1))
            out.flush()
        }
        return sock
    }

    private fun connectViaSocks5(proxy: ProxyConfig, targetHost: String, targetPort: Int): Socket {
        val sock = Socket()
        sock.tcpNoDelay = true
        sock.keepAlive = true
        sock.connect(InetSocketAddress(proxy.host, proxy.port), 15000)
        sock.soTimeout = 45000
        val out = sock.getOutputStream()
        val inp = sock.getInputStream()

        val hasAuth = !proxy.username.isNullOrEmpty()
        if (hasAuth) {
            out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
        } else {
            out.write(byteArrayOf(0x05, 0x01, 0x00))
        }
        out.flush()

        val ver = inp.read()
        val method = inp.read()
        if (ver != 5 || method == 0xFF) {
            sock.close()
            throw IllegalStateException("SOCKS5 handshake rejected")
        }

        if (method == 0x02) {
            val uBytes = (proxy.username ?: "").toByteArray(StandardCharsets.UTF_8)
            val pBytes = (proxy.password ?: "").toByteArray(StandardCharsets.UTF_8)
            val authBuf = ByteArray(3 + uBytes.size + pBytes.size)
            authBuf[0] = 0x01
            authBuf[1] = uBytes.size.toByte()
            System.arraycopy(uBytes, 0, authBuf, 2, uBytes.size)
            authBuf[2 + uBytes.size] = pBytes.size.toByte()
            System.arraycopy(pBytes, 0, authBuf, 3 + uBytes.size, pBytes.size)
            out.write(authBuf)
            out.flush()

            val authVer = inp.read()
            val authStatus = inp.read()
            if (authVer != 1 || authStatus != 0) {
                sock.close()
                throw IllegalStateException("SOCKS5 auth failed")
            }
        }

        val hostBytes = targetHost.toByteArray(StandardCharsets.UTF_8)
        val req = ByteArray(7 + hostBytes.size)
        req[0] = 0x05
        req[1] = 0x01
        req[2] = 0x00
        req[3] = 0x03
        req[4] = hostBytes.size.toByte()
        System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
        req[5 + hostBytes.size] = ((targetPort shr 8) and 0xFF).toByte()
        req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
        out.write(req)
        out.flush()

        val repVer = inp.read()
        val repCode = inp.read()
        inp.read()
        val atyp = inp.read()
        if (repVer != 5 || repCode != 0x00) {
            sock.close()
            throw IllegalStateException("SOCKS5 CONNECT failed code=$repCode")
        }
        when (atyp) {
            0x01 -> inp.readNBytesCompat(4)
            0x03 -> {
                val len = inp.read()
                if (len > 0) inp.readNBytesCompat(len)
            }
            0x04 -> inp.readNBytesCompat(16)
        }
        inp.readNBytesCompat(2)
        return sock
    }

    private fun InputStream.readNBytesCompat(n: Int) {
        var remaining = n
        val buf = ByteArray(n)
        while (remaining > 0) {
            val r = this.read(buf, 0, remaining)
            if (r <= 0) break
            remaining -= r
        }
    }

    private fun readHttpHeaders(inp: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = inp.read()
            if (b == -1) break
            out.write(b)
            state = when (state) {
                0 -> if (b == 13) 1 else 0
                1 -> if (b == 10) 2 else 0
                2 -> if (b == 13) 3 else 0
                3 -> if (b == 10) 4 else 0
                else -> 0
            }
            if (state == 4) break
            if (out.size() > 32768) break
        }
        return out.toByteArray()
    }

    private fun rewriteRequestHeaders(raw: String): String {
        val lines = raw.split("\r\n").toMutableList()
        if (lines.isNotEmpty()) {
            val parts = lines[0].split(" ")
            if (parts.size >= 3 && parts[1].startsWith("http")) {
                val withoutProto = parts[1].removePrefix("http://").removePrefix("https://")
                val path = "/" + withoutProto.substringAfter("/", "")
                lines[0] = "${parts[0]} $path ${parts[2]}"
            }
        }
        return lines.filterNot { it.startsWith("Proxy-Connection:", ignoreCase = true) }
            .joinToString("\r\n")
    }

    private fun injectProxyAuth(raw: String, authHeader: String): String {
        if (authHeader.isEmpty()) return raw
        val idx = raw.indexOf("\r\n")
        if (idx == -1) return raw
        return raw.substring(0, idx + 2) + authHeader + raw.substring(idx + 2)
    }

    private fun pipe(inp: InputStream, out: OutputStream) {
        val buf = ByteArray(16384)
        try {
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                out.flush()
            }
        } catch (_: Exception) {
        }
    }
}
