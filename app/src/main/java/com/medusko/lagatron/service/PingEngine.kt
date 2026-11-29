package com.medusko.lagatron.service

import android.os.Build
import com.medusko.lagatron.data.AppPreferences
import com.medusko.lagatron.model.PingResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object PingEngine {

    private const val TCP_FALLBACK_COOLDOWN_MS = 60_000L
    private const val TCP_CONNECT_TIMEOUT_MS = 800
    internal const val MAX_CONSECUTIVE_ICMP_FAILURES = 3

    // Port affinity cache to remember which port answered for a given host
    private val preferredPorts = ConcurrentHashMap<String, Int>()

    // DNS resolution cache to avoid resolving hostname on every single ping
    private val dnsCache = ConcurrentHashMap<String, Pair<InetAddress, Long>>()

    private fun sanitizeHost(host: String): String = AppPreferences.sanitizeHost(host)

    internal fun isLoopbackHost(host: String): Boolean {
        val h = host.trim().lowercase(Locale.US)
        return h == "localhost" || h == "::1" || h.startsWith("127.")
    }

    /**
     * Detects QEMU/Android Virtual Device environments where SLiRP user-mode NAT
     * corrupts/drops external ICMP echo packets while supporting real TCP sockets.
     */
    private fun isEmulator(): Boolean {
        val fingerprint = Build.FINGERPRINT ?: return false
        val hardware = Build.HARDWARE ?: ""
        val model = Build.MODEL ?: ""
        return hardware.contains("ranchu", ignoreCase = true) ||
            hardware.contains("goldfish", ignoreCase = true) ||
            fingerprint.startsWith("generic") ||
            model.contains("sdk_gphone", ignoreCase = true) ||
            model.contains("Emulator", ignoreCase = true)
    }

    /**
     * Tracks consecutive ICMP failures and decides when to probe TCP to distinguish
     * ICMP-filtered networks from genuine full-network outages.
     *
     * @return Pair(updatedConsecutiveFailures, shouldProbeTcpNow)
     */
    internal fun evaluateIcmpFallbackTrigger(
        result: PingResult,
        consecutiveFailures: Int,
        threshold: Int = MAX_CONSECUTIVE_ICMP_FAILURES
    ): Pair<Int, Boolean> {
        return if (result.isSuccess && result.latencyMs != null) {
            0 to false
        } else {
            val nextFailures = consecutiveFailures + 1
            if (nextFailures >= threshold) {
                nextFailures to true
            } else {
                nextFailures to false
            }
        }
    }

    fun stream(host: String, intervalMs: Long): Flow<PingResult> = flow {
        val safeHost = sanitizeHost(host)
        val intervalSec = maxOf(0.25f, intervalMs / 1000f)
        val formattedInterval = String.format(Locale.US, "%.2f", intervalSec)
        val bypassBrokenEmulatorIcmp = isEmulator() && !isLoopbackHost(safeHost)

        while (currentCoroutineContext().isActive) {
            if (bypassBrokenEmulatorIcmp) {
                val startMs = System.currentTimeMillis()
                emit(executeTcpPing(safeHost))
                val elapsedMs = System.currentTimeMillis() - startMs
                delay((intervalMs - elapsedMs).coerceAtLeast(100L))
                continue
            }

            var process: Process? = null
            var completionHandle: DisposableHandle? = null
            var receivedAnyValid = false
            var switchToTcpFallback = false
            var consecutiveFailures = 0

            try {
                val builder = ProcessBuilder(
                    "/system/bin/ping",
                    "-O",
                    "-i",
                    formattedInterval,
                    "--",
                    safeHost
                )
                builder.redirectErrorStream(true)
                val startedProcess = builder.start()
                process = startedProcess

                completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                    try {
                        startedProcess.destroy()
                    } catch (_: Exception) {}
                }

                BufferedReader(InputStreamReader(startedProcess.inputStream)).use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        val result = parsePingLine(line, safeHost) ?: continue

                        val (updatedFailures, shouldProbeTcp) = evaluateIcmpFallbackTrigger(
                            result = result,
                            consecutiveFailures = consecutiveFailures
                        )
                        consecutiveFailures = updatedFailures

                        if (result.isSuccess) {
                            receivedAnyValid = true
                            emit(result)
                        } else if (shouldProbeTcp) {
                            val tcpProbe = executeTcpPing(safeHost)
                            if (tcpProbe.isSuccess) {
                                emit(tcpProbe)
                                switchToTcpFallback = true
                                break
                            } else {
                                consecutiveFailures = 0
                                emit(result)
                            }
                        } else {
                            emit(result)
                        }
                    }
                }
            } catch (_: Exception) {
                // Native process unavailable or restricted, fallback to TCP
            } finally {
                completionHandle?.dispose()
                try {
                    process?.destroy()
                } catch (_: Exception) {}
            }

            if (currentCoroutineContext().isActive) {
                if (!receivedAnyValid || switchToTcpFallback) {
                    val fallbackUntilMs = System.currentTimeMillis() + TCP_FALLBACK_COOLDOWN_MS
                    if (switchToTcpFallback) {
                        delay(intervalMs)
                    }
                    while (currentCoroutineContext().isActive && System.currentTimeMillis() < fallbackUntilMs) {
                        val startMs = System.currentTimeMillis()
                        emit(executeTcpPing(safeHost))
                        val elapsedMs = System.currentTimeMillis() - startMs
                        val remainingDelayMs = (intervalMs - elapsedMs).coerceAtLeast(100L)
                        delay(remainingDelayMs)
                    }
                } else {
                    emit(executeTcpPing(safeHost))
                    delay(intervalMs)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun ping(host: String): PingResult = withContext(Dispatchers.IO) {
        val safeHost = sanitizeHost(host)
        if (!isEmulator() || isLoopbackHost(safeHost)) {
            val icmpResult = executeNativePingOnce(safeHost)
            if (icmpResult != null) {
                return@withContext icmpResult
            }
        }
        executeTcpPing(safeHost)
    }

    private fun executeNativePingOnce(host: String): PingResult? {
        val safeHost = sanitizeHost(host)
        var process: Process? = null
        return try {
            val startedProcess = ProcessBuilder(
                "/system/bin/ping",
                "-c", "1",
                "-W", "1",
                "--",
                safeHost
            ).redirectErrorStream(true).start()
            process = startedProcess

            var result: PingResult? = null
            BufferedReader(InputStreamReader(startedProcess.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    line?.let {
                        val parsed = parsePingLine(it, safeHost)
                        if (parsed != null && parsed.isSuccess) {
                            result = parsed
                        }
                    }
                }
            }

            val exitCode = startedProcess.waitFor()
            if (exitCode == 0 && result != null) {
                result
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                process?.destroy()
            } catch (_: Exception) {}
        }
    }

    fun parsePingLine(line: String, host: String): PingResult? {
        if (line.contains("(DUP!)") ||
            line.contains("Warning: time of day") ||
            line.contains("wrong data byte")
        ) {
            return null
        }
        val timeIdx = line.indexOf("time=")
        if (timeIdx != -1) {
            val msIdx = line.indexOf(" ms", startIndex = timeIdx)
            if (msIdx != -1) {
                val numStr = line.substring(timeIdx + 5, msIdx).trim()
                val latency = numStr.toFloatOrNull()
                if (latency != null && latency >= 0f && latency < 10000f) {
                    if (latency == 0f && !isLoopbackHost(host)) {
                        return PingResult(latencyMs = null, isSuccess = false, host = host)
                    }
                    return PingResult(latencyMs = latency, isSuccess = true, host = host)
                }
            }
        }
        if (line.contains("no answer yet") ||
            line.contains("Request timeout") ||
            line.contains("100% packet loss") ||
            line.contains("100.0% packet loss") ||
            line.contains("Unreachable") ||
            line.contains("Host is down") ||
            line.contains("Destination Host Unreachable") ||
            line.contains("Destination Net Unreachable") ||
            line.contains("Packet filtered")
        ) {
            return PingResult(latencyMs = null, isSuccess = false, host = host)
        }
        return null
    }

    private fun getOrResolveAddress(host: String): InetAddress? {
        val now = System.currentTimeMillis()
        val cached = dnsCache[host]
        if (cached != null && cached.second > now) {
            return cached.first
        }
        return try {
            val addr = InetAddress.getByName(host)
            dnsCache[host] = Pair(addr, now + 60_000L)
            addr
        } catch (_: Exception) {
            null
        }
    }

    fun executeTcpPing(host: String): PingResult {
        val addr = getOrResolveAddress(host) ?: return PingResult(latencyMs = null, isSuccess = false, host = host)
        val preferred = preferredPorts[host]
        val ports = if (preferred != null) {
            val fallback = if (preferred == 443) 53 else 443
            listOf(preferred, fallback)
        } else {
            listOf(53, 443, 80)
        }

        for (port in ports) {
            var socket: Socket? = null
            try {
                socket = Socket()
                val socketAddress = InetSocketAddress(addr, port)
                val start = System.nanoTime()
                socket.connect(socketAddress, TCP_CONNECT_TIMEOUT_MS)
                val durationMs = ((System.nanoTime() - start) / 1_000_000f).coerceIn(0f, 10000f)
                socket.close()
                preferredPorts[host] = port
                return PingResult(latencyMs = durationMs, isSuccess = true, host = host)
            } catch (_: Exception) {
                try {
                    socket?.close()
                } catch (_: Exception) {}
            }
        }

        if (preferred != null) {
            preferredPorts.remove(host, preferred)
        }
        return PingResult(latencyMs = null, isSuccess = false, host = host)
    }
}
