package com.webmatrix.app

data class ProxyConfig(
    val type: String = "SOCKS5", // SOCKS5 or HTTP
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

            // Support user:pass@host:port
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

            // Support host:port or host:port:user:pass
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
