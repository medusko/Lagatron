package com.medusko.lagatron.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AppPreferencesHostSanitizerTest {

    @Test
    fun `accepts standard IPv4 and domain names`() {
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("8.8.8.8"))
        assertEquals("1.1.1.1", AppPreferences.sanitizeHost("  1.1.1.1  "))
        assertEquals("cloudflare.com", AppPreferences.sanitizeHost("cloudflare.com"))
        assertEquals("sub-domain.example.co.uk", AppPreferences.sanitizeHost("sub-domain.example.co.uk"))
    }

    @Test
    fun `strips http https schemes ports and paths`() {
        assertEquals("github.com", AppPreferences.sanitizeHost("https://github.com/medusko/Lagatron"))
        assertEquals("192.168.1.1", AppPreferences.sanitizeHost("http://192.168.1.1:8080/status"))
        assertEquals("example.org", AppPreferences.sanitizeHost("HTTPS://example.org:443/path/to/page"))
    }

    @Test
    fun `accepts IPv6 and strips bracketed IPv6 ports`() {
        assertEquals("2606:4700:4700::1111", AppPreferences.sanitizeHost("2606:4700:4700::1111"))
        assertEquals("2606:4700:4700::1111", AppPreferences.sanitizeHost("[2606:4700:4700::1111]:443"))
        assertEquals("2001:4860:4860::8888", AppPreferences.sanitizeHost("https://[2001:4860:4860::8888]:8443/dns"))
    }

    @Test
    fun `rejects option flags shell metacharacters and malformed hosts`() {
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost(""))
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("   "))
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("-c 1"))
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("--help"))
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("-i0.01"))
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("1.1.1.1; rm -rf /"))
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("1.1.1.1 && id"))
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("bad..domain.com"))
        assertEquals("8.8.8.8", AppPreferences.sanitizeHost("host with spaces"))
    }
}
