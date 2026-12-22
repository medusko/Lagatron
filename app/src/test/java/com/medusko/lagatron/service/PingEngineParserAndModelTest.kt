package com.medusko.lagatron.service

import com.medusko.lagatron.data.PingHistoryRepository
import com.medusko.lagatron.data.PingPoint
import com.medusko.lagatron.model.LatencyStatus
import com.medusko.lagatron.model.PingResult
import com.medusko.lagatron.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class PingEngineParserAndModelTest {

    @Before
    fun resetRepository() {
        PingHistoryRepository.clear()
    }

    @Test
    fun `parsePingLine parses sub-ms and standard ping responses`() {
        val standard = PingEngine.parsePingLine(
            "64 bytes from 8.8.8.8: icmp_seq=1 ttl=118 time=14.3 ms",
            "8.8.8.8"
        )
        assertNotNull(standard)
        assertTrue(standard!!.isSuccess)
        assertEquals(14.3f, standard.latencyMs!!, 0.001f)
        assertEquals("8.8.8.8", standard.host)

        val subMs = PingEngine.parsePingLine(
            "64 bytes from 127.0.0.1: icmp_seq=2 ttl=64 time=0.42 ms",
            "127.0.0.1"
        )
        assertNotNull(subMs)
        assertTrue(subMs!!.isSuccess)
        assertEquals(0.42f, subMs.latencyMs!!, 0.001f)
    }

    @Test
    fun `parsePingLine ignores duplicates and headers`() {
        assertNull(
            PingEngine.parsePingLine(
                "PING 8.8.8.8 (8.8.8.8) 56(84) bytes of data.",
                "8.8.8.8"
            )
        )
        assertNull(
            PingEngine.parsePingLine(
                "64 bytes from 8.8.8.8: icmp_seq=1 ttl=118 time=12.1 ms (DUP!)",
                "8.8.8.8"
            )
        )
        assertNull(
            PingEngine.parsePingLine(
                "Warning: time of day goes back (-120us), taking countermeasures",
                "8.8.8.8"
            )
        )
    }

    @Test
    fun `parsePingLine detects -O timeouts and unreachable errors`() {
        val noAnswer = PingEngine.parsePingLine("no answer yet for icmp_seq=4", "1.1.1.1")
        assertNotNull(noAnswer)
        assertFalse(noAnswer!!.isSuccess)
        assertNull(noAnswer.latencyMs)
        assertEquals(LatencyStatus.RED, noAnswer.status)

        val unreachable = PingEngine.parsePingLine(
            "From 192.168.1.1 icmp_seq=2 Destination Host Unreachable",
            "1.1.1.1"
        )
        assertNotNull(unreachable)
        assertFalse(unreachable!!.isSuccess)
        assertNull(unreachable.latencyMs)
    }

    @Test
    fun `formattedLatency uses dot decimal separator even in comma locales`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val low = PingResult(latencyMs = 4.26f, isSuccess = true, host = "8.8.8.8")
            assertEquals("4.3 ms", low.formattedLatency(showMs = true))
            assertEquals("4.3", low.formattedLatency(showMs = false))

            val high = PingResult(latencyMs = 28.4f, isSuccess = true, host = "8.8.8.8")
            assertEquals("28 ms", high.formattedLatency(showMs = true))

            val err = PingResult(latencyMs = null, isSuccess = false, host = "8.8.8.8")
            assertEquals("ERR", err.formattedLatency(showMs = true))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `statusForThresholds classifies green orange and red cutoffs`() {
        val p15 = PingResult(latencyMs = 15f, isSuccess = true, host = "1.1.1.1")
        assertEquals(LatencyStatus.ORANGE, p15.statusForThresholds(greenThresholdMs = 10, orangeThresholdMs = 100))
        assertEquals(LatencyStatus.GREEN, p15.statusForThresholds(greenThresholdMs = 30, orangeThresholdMs = 80))

        val p120 = PingResult(latencyMs = 120f, isSuccess = true, host = "1.1.1.1")
        assertEquals(LatencyStatus.RED, p120.statusForThresholds(greenThresholdMs = 30, orangeThresholdMs = 80))
    }

    @Test
    fun `parsePingLine rejects synthetic 0ms on remote hosts but allows loopback`() {
        val remoteZero = PingEngine.parsePingLine(
            "64 bytes from 8.8.8.8: icmp_seq=0 ttl=255 time=0.000 ms",
            "8.8.8.8"
        )
        assertNotNull(remoteZero)
        assertFalse(remoteZero!!.isSuccess)
        assertNull(remoteZero.latencyMs)

        val loopbackZero = PingEngine.parsePingLine(
            "64 bytes from 127.0.0.1: icmp_seq=0 ttl=64 time=0.000 ms",
            "127.0.0.1"
        )
        assertNotNull(loopbackZero)
        assertTrue(loopbackZero!!.isSuccess)
        assertEquals(0f, loopbackZero.latencyMs!!, 0.001f)

        assertNull(
            PingEngine.parsePingLine(
                "wrong data byte #16 should be 0x10 but was 0x0",
                "8.8.8.8"
            )
        )
    }

    @Test
    fun `evaluateIcmpFallbackTrigger triggers TCP probe after 3 consecutive failures`() {
        val fail = PingResult(latencyMs = null, isSuccess = false, host = "8.8.8.8")
        val ok = PingResult(latencyMs = 18.5f, isSuccess = true, host = "8.8.8.8")

        val (c1, p1) = PingEngine.evaluateIcmpFallbackTrigger(fail, 0)
        assertEquals(1, c1)
        assertFalse(p1)

        val (c2, p2) = PingEngine.evaluateIcmpFallbackTrigger(fail, c1)
        assertEquals(2, c2)
        assertFalse(p2)

        // Recovery resets consecutive failure counter
        val (cReset, pReset) = PingEngine.evaluateIcmpFallbackTrigger(ok, c2)
        assertEquals(0, cReset)
        assertFalse(pReset)

        // Reaching threshold triggers TCP fallback probe
        val (c3, p3) = PingEngine.evaluateIcmpFallbackTrigger(fail, 2)
        assertEquals(3, c3)
        assertTrue(p3)
    }

    @Test
    fun `PingHistoryRepository computes rolling stats and enforces 50-point ring cap`() {
        PingHistoryRepository.recordPing(PingResult(latencyMs = 10f, isSuccess = true, host = "8.8.8.8"))
        PingHistoryRepository.recordPing(PingResult(latencyMs = 20f, isSuccess = true, host = "8.8.8.8"))
        PingHistoryRepository.recordPing(PingResult(latencyMs = 30f, isSuccess = true, host = "8.8.8.8"))
        PingHistoryRepository.recordInterruption("No Network")
        // Consecutive interruptions are deduplicated
        PingHistoryRepository.recordInterruption("Screen Off")

        val stats = PingHistoryRepository.stats.value
        assertEquals(3, stats.sampleCount)
        assertEquals(10f, stats.minMs, 0.001f)
        assertEquals(30f, stats.maxMs, 0.001f)
        assertEquals(20f, stats.avgMs, 0.001f)
        assertEquals(4, PingHistoryRepository.history.value.size)

        repeat(60) { idx ->
            PingHistoryRepository.recordPing(
                PingResult(latencyMs = (idx + 1).toFloat(), isSuccess = true, host = "8.8.8.8")
            )
        }
        assertEquals(50, PingHistoryRepository.history.value.size)
        assertEquals(50, PingHistoryRepository.stats.value.sampleCount)
        assertEquals(11f, PingHistoryRepository.stats.value.minMs, 0.001f)
        assertEquals(60f, PingHistoryRepository.stats.value.maxMs, 0.001f)
    }

    @Test
    fun `PingHistoryRepository replaceSnapshot syncs cross-process history and stats`() {
        val latest = PingResult(latencyMs = 22.5f, isSuccess = true, host = "1.1.1.1")
        val points = listOf(
            PingPoint(latencyMs = 15f),
            PingPoint(latencyMs = -2f, isInterruption = true, label = "Started"),
            PingPoint(latencyMs = 25f)
        )
        PingHistoryRepository.replaceSnapshot(running = true, latest = latest, points = points)

        assertTrue(PingHistoryRepository.isRunning.value)
        assertEquals(latest, PingHistoryRepository.latestPing.value)
        assertEquals(3, PingHistoryRepository.history.value.size)
        assertEquals(2, PingHistoryRepository.stats.value.sampleCount)
        assertEquals(20f, PingHistoryRepository.stats.value.avgMs, 0.001f)
    }

    @Test
    fun `ThemeMode includes Dark OLED and cycles quick toggle cleanly`() {
        assertEquals(
            listOf(ThemeMode.SYSTEM, ThemeMode.DARK, ThemeMode.OLED, ThemeMode.LIGHT),
            ThemeMode.entries
        )
        assertEquals("Dark OLED", ThemeMode.OLED.title)
        assertEquals(ThemeMode.OLED, ThemeMode.valueOf("OLED"))

        assertEquals(ThemeMode.OLED, ThemeMode.DARK.nextQuickToggle(systemInDark = true))
        assertEquals(ThemeMode.LIGHT, ThemeMode.OLED.nextQuickToggle(systemInDark = true))
        assertEquals(ThemeMode.DARK, ThemeMode.LIGHT.nextQuickToggle(systemInDark = false))
        assertEquals(ThemeMode.OLED, ThemeMode.SYSTEM.nextQuickToggle(systemInDark = true))
        assertEquals(ThemeMode.DARK, ThemeMode.SYSTEM.nextQuickToggle(systemInDark = false))
    }
}
