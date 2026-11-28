package com.example

import com.example.network.Socks5ProxyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun parseProxyLines_supportsCommonSocks5FormatsAndCapsAt100() {
        val sample = buildString {
            appendLine("192.0.2.10:1080")
            appendLine("socks5://198.51.100.20:9050")
            appendLine("203.0.113.30:1081:myuser:mypass")
            appendLine("socks5://alice:secret@203.0.113.31:1082")
            appendLine("invalid_line")
            for (i in 1..120) {
                appendLine("192.0.2.$i:${1000 + i}")
            }
        }

        val parsed = Socks5ProxyManager.parseProxyLines(sample)
        assertEquals(Socks5ProxyManager.MAX_PROXIES, parsed.size)
        assertEquals("192.0.2.10", parsed[0].host)
        assertEquals(1080, parsed[0].port)
        assertNull(parsed[0].username)

        assertEquals("198.51.100.20", parsed[1].host)
        assertEquals(9050, parsed[1].port)

        assertEquals("203.0.113.30", parsed[2].host)
        assertEquals("myuser", parsed[2].username)
        assertEquals("mypass", parsed[2].password)

        assertEquals("203.0.113.31", parsed[3].host)
        assertEquals("alice", parsed[3].username)
        assertEquals("secret", parsed[3].password)
    }
}
