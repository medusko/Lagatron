package com.medusko.lagatron.service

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

    // Port affinity cache to remember which port answered for a given host
    private val preferredPorts = ConcurrentHashMap<String, Int>()

    // DNS resolution cache to avoid resolving hostname on every single ping
    private val dnsCache = ConcurrentHashMap<String, Pair<InetAddress, Long>>()

    private fun sanitizeHost(host: String): String = AppPreferences.sanitizeHost(host)

    fun stream(host: String, intervalMs: Long): Flow<PingResult> = flow {
        val safeHost = sanitizeHost(host)
        val intervalSec = maxOf(0.25f, intervalMs / 1000f)
        val formattedInterval = String.format(Locale.US, "%.2f", intervalSec)

        while (currentCoroutineContext().isActive) {
            var process: Process? = null
            var completionHandle: DisposableHandle? = null
            var receivedAnyValid = false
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
                        val result = parsePingLine(line, safeHost)
                        if (result != null) {
                            receivedAnyValid = true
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
                if (!receivedAnyValid) {
                    // ICMP appears blocked or unavailable on this network; remain in pure TCP
                    // fallback for 60s instead of respawning /system/bin/ping on every tick.
                    val fallbackUntilMs = System.currentTimeMillis() + TCP_FALLBACK_COOLDOWN_MS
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
        val icmpResult = executeNativePingOnce(safeHost)
        if (icmpResult != null) {
            return@withContext icmpResult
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
        if (line.contains("(DUP!)") || line.contains("Warning: time of day")) {
            return null
        }
        val timeIdx = line.indexOf("time=")
        if (timeIdx != -1) {
            val msIdx = line.indexOf(" ms", startIndex = timeIdx)
            if (msIdx != -1) {
                val numStr = line.substring(timeIdx + 5, msIdx).trim()
                val latency = numStr.toFloatOrNull()
                if (latency != null && latency >= 0f && latency < 10000f) {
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
            dnsCache[host] = Pair(addr, now + 60_000L) // 60-second DNS TTL
            addr
        } catch (_: Exception) {
            null
        }
    }

    fun executeTcpPing(host: String): PingResult {
        val addr = getOrResolveAddress(host) ?: return PingResult(latencyMs = null, isSuccess = false, host = host)
        val preferred = preferredPorts[host]
        // When a preferred port is already established, try at most 1 fallback port on loss
        // to avoid a 3-port sequential timeout cascade.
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
