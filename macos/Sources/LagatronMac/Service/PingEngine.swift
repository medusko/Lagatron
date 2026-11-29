import Foundation
import Darwin

public final class PingEngine {
    // Port affinity cache to avoid trying 3 ports sequentially on every TCP ping
    private static var preferredTcpPort: [String: UInt16] = [:]

    // DNS resolution cache to avoid resolving hostname on every single ping
    private struct CachedAddr {
        let addr: sockaddr_storage
        let len: socklen_t
        let expiresAt: TimeInterval
    }
    private static var addressCache: [String: CachedAddr] = [:]
    private static let cacheLock = NSLock()
    private static let posixLocale = Locale(identifier: "en_US_POSIX")
    private static let maxConsecutiveIcmpFailures = 3
    private static let tcpFallbackCooldownSec: TimeInterval = 60.0

    private final class StreamCancellationState: @unchecked Sendable {
        private let lock = NSLock()
        private var cancelled = false
        private var activeProcess: Process? = nil
        private var activeHandle: FileHandle? = nil

        var isCancelled: Bool {
            lock.lock()
            defer { lock.unlock() }
            return cancelled
        }

        func setActiveProcess(_ process: Process?, handle: FileHandle?) {
            lock.lock()
            activeProcess = process
            activeHandle = handle
            let shouldTerminate = cancelled
            lock.unlock()

            if shouldTerminate {
                if let p = process, p.isRunning {
                    p.terminate()
                }
                try? handle?.close()
            }
        }

        func cancel() {
            lock.lock()
            cancelled = true
            let proc = activeProcess
            let handle = activeHandle
            activeProcess = nil
            activeHandle = nil
            lock.unlock()

            if let proc = proc, proc.isRunning {
                proc.terminate()
            }
            try? handle?.close()
        }
    }

    private static func sanitizeHost(_ host: String) -> String {
        let trimmed = host.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed.hasPrefix("-") {
            return "8.8.8.8"
        }
        return trimmed
    }

    // MARK: - Persistent Streaming Ping with Automatic ICMP -> TCP Switchover
    public static func stream(host: String, intervalMs: Int) -> AsyncStream<PingResult> {
        let safeHost = sanitizeHost(host)
        return AsyncStream { continuation in
            let state = StreamCancellationState()

            continuation.onTermination = { @Sendable _ in
                state.cancel()
            }

            DispatchQueue.global(qos: .utility).async {
                let intervalSec = String(
                    format: "%.2f",
                    locale: posixLocale,
                    max(0.25, Double(intervalMs) / 1000.0)
                )

                while !state.isCancelled {
                    let process = Process()
                    process.executableURL = URL(fileURLWithPath: "/sbin/ping")
                    process.arguments = ["-n", "-i", intervalSec, "--", safeHost]

                    let pipe = Pipe()
                    process.standardOutput = pipe
                    process.standardError = pipe
                    let handle = pipe.fileHandleForReading
                    state.setActiveProcess(process, handle: handle)

                    do {
                        try process.run()
                    } catch {
                        state.setActiveProcess(nil, handle: nil)
                        try? handle.close()
                        if !state.isCancelled {
                            runTcpFallbackLoop(
                                host: safeHost,
                                intervalMs: intervalMs,
                                durationLimitSec: nil,
                                state: state,
                                continuation: continuation
                            )
                        }
                        break
                    }

                    var buffer = Data()
                    var receivedAnyOutput = false
                    var consecutiveFailures = 0
                    var switchedToTcp = false

                    pingReadLoop: while !state.isCancelled && process.isRunning {
                        let chunk = handle.availableData
                        if chunk.isEmpty {
                            break
                        }
                        buffer.append(chunk)

                        while let newlineRange = buffer.range(of: Data([0x0A])) { // '\n'
                            let lineData = buffer.subdata(in: 0..<newlineRange.lowerBound)
                            buffer.removeSubrange(0..<newlineRange.upperBound)

                            guard let line = String(data: lineData, encoding: .utf8)?
                                .trimmingCharacters(in: .whitespacesAndNewlines),
                                  !line.isEmpty,
                                  let result = parsePingLine(line, host: safeHost) else {
                                continue
                            }

                            receivedAnyOutput = true
                            if result.isSuccess {
                                consecutiveFailures = 0
                                if case .terminated = continuation.yield(result) {
                                    state.cancel()
                                    break pingReadLoop
                                }
                            } else {
                                consecutiveFailures += 1
                                if consecutiveFailures >= maxConsecutiveIcmpFailures {
                                    let tcpProbe = executeTcpPing(host: safeHost)
                                    if tcpProbe.isSuccess {
                                        if case .terminated = continuation.yield(tcpProbe) {
                                            state.cancel()
                                        } else {
                                            switchedToTcp = true
                                        }
                                        break pingReadLoop
                                    } else {
                                        consecutiveFailures = 0
                                        if case .terminated = continuation.yield(result) {
                                            state.cancel()
                                            break pingReadLoop
                                        }
                                    }
                                } else {
                                    if case .terminated = continuation.yield(result) {
                                        state.cancel()
                                        break pingReadLoop
                                    }
                                }
                            }
                        }
                    }

                    state.setActiveProcess(nil, handle: nil)
                    try? handle.close()
                    if process.isRunning {
                        process.terminate()
                    }
                    process.waitUntilExit()

                    if state.isCancelled {
                        break
                    }

                    if switchedToTcp || !receivedAnyOutput {
                        runTcpFallbackLoop(
                            host: safeHost,
                            intervalMs: intervalMs,
                            durationLimitSec: tcpFallbackCooldownSec,
                            state: state,
                            continuation: continuation
                        )
                    } else {
                        // Avoid tight restart loop if /sbin/ping exited unexpectedly
                        Thread.sleep(forTimeInterval: max(0.5, Double(intervalMs) / 1000.0))
                    }
                }

                continuation.finish()
            }
        }
    }

    private static func runTcpFallbackLoop(
        host: String,
        intervalMs: Int,
        durationLimitSec: TimeInterval?,
        state: StreamCancellationState,
        continuation: AsyncStream<PingResult>.Continuation
    ) {
        let totalSleepSec = max(0.25, Double(intervalMs) / 1000.0)
        let deadline: TimeInterval? = durationLimitSec.map { Date().timeIntervalSince1970 + $0 }

        while !state.isCancelled {
            if let deadline = deadline, Date().timeIntervalSince1970 >= deadline {
                return
            }
            let res = executeTcpPing(host: host)
            if state.isCancelled { break }
            if case .terminated = continuation.yield(res) {
                state.cancel()
                break
            }
            var slept = 0.0
            let step = 0.1
            while slept < totalSleepSec && !state.isCancelled {
                if let deadline = deadline, Date().timeIntervalSince1970 >= deadline {
                    return
                }
                let remaining = min(step, totalSleepSec - slept)
                Thread.sleep(forTimeInterval: remaining)
                slept += remaining
            }
        }
    }

    public static func parsePingLine(_ line: String, host: String) -> PingResult? {
        // Sample: "64 bytes from 1.1.1.1: icmp_seq=0 ttl=54 time=10.514 ms"
        if let timeRange = line.range(of: "time=") {
            let afterTime = line[timeRange.upperBound...]
            if let msRange = afterTime.range(of: " ms") {
                let numPart = afterTime[..<msRange.lowerBound].trimmingCharacters(in: .whitespaces)
                if let latency = Float(numPart), latency >= 0 {
                    return PingResult(latencyMs: latency, isSuccess: true, host: host)
                }
            }
        }
        if line.contains("Request timeout") ||
           line.contains("100.0% packet loss") ||
           line.contains("Host is down") ||
           line.contains("No route to host") ||
           line.contains("Network is unreachable") ||
           line.contains("Communication prohibited") ||
           line.contains("Permission denied") ||
           line.contains("sendto:") {
            return PingResult(latencyMs: nil, isSuccess: false, host: host)
        }
        return nil
    }

    // Single-shot ping for on-demand checks
    public static func ping(host: String) async -> PingResult {
        let safeHost = sanitizeHost(host)
        return await Task.detached(priority: .utility) {
            if let icmpResult = executeNativePingOnce(host: safeHost) {
                return icmpResult
            }
            return executeTcpPing(host: safeHost)
        }.value
    }

    private static func executeNativePingOnce(host: String) -> PingResult? {
        let safeHost = sanitizeHost(host)
        let process = Process()
        process.executableURL = URL(fileURLWithPath: "/sbin/ping")
        process.arguments = ["-c", "1", "-W", "1000", "-n", "--", safeHost]

        let pipe = Pipe()
        process.standardOutput = pipe
        process.standardError = pipe
        let handle = pipe.fileHandleForReading
        defer {
            try? handle.close()
            if process.isRunning {
                process.terminate()
            }
        }

        do {
            try process.run()
            let data = handle.readDataToEndOfFile()
            process.waitUntilExit()

            guard process.terminationStatus == 0,
                  let output = String(data: data, encoding: .utf8) else {
                return nil
            }

            for line in output.components(separatedBy: .newlines) {
                if let result = parsePingLine(line, host: safeHost), result.isSuccess {
                    return result
                }
            }
            return nil
        } catch {
            return nil
        }
    }

    // MARK: - Optimized TCP Ping with Port Affinity & DNS Cache
    public static func executeTcpPing(host: String) -> PingResult {
        cacheLock.lock()
        let preferred = preferredTcpPort[host]
        cacheLock.unlock()

        let defaultPorts: [UInt16] = [53, 443, 80]
        let portsToTry: [UInt16]
        let perPortTimeoutMs: Int32
        if let p = preferred {
            let fallback = defaultPorts.first(where: { $0 != p }) ?? 443
            portsToTry = [p, fallback]
            perPortTimeoutMs = 800
        } else {
            portsToTry = defaultPorts
            perPortTimeoutMs = 900
        }

        for port in portsToTry {
            if let durationMs = measureTcpConnect(host: host, port: port, timeoutMs: perPortTimeoutMs) {
                cacheLock.lock()
                preferredTcpPort[host] = port
                cacheLock.unlock()
                return PingResult(latencyMs: durationMs, isSuccess: true, host: host)
            }
        }

        if preferred != nil {
            cacheLock.lock()
            preferredTcpPort.removeValue(forKey: host)
            cacheLock.unlock()
        }
        return PingResult(latencyMs: nil, isSuccess: false, host: host)
    }

    private static func getOrResolveAddress(host: String, port: UInt16) -> (sockaddr_storage, socklen_t)? {
        let now = Date().timeIntervalSince1970
        let cacheKey = "\(host):\(port)"

        cacheLock.lock()
        if let cached = addressCache[cacheKey], cached.expiresAt > now {
            cacheLock.unlock()
            return (cached.addr, cached.len)
        }
        cacheLock.unlock()

        var hints = addrinfo()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP

        var res: UnsafeMutablePointer<addrinfo>?
        let status = getaddrinfo(host, String(port), &hints, &res)
        guard status == 0, let firstAddr = res else { return nil }
        defer { freeaddrinfo(res) }

        var storage = sockaddr_storage()
        memcpy(&storage, firstAddr.pointee.ai_addr, Int(firstAddr.pointee.ai_addrlen))
        let len = firstAddr.pointee.ai_addrlen

        cacheLock.lock()
        addressCache[cacheKey] = CachedAddr(addr: storage, len: len, expiresAt: now + 60.0) // 60s DNS TTL
        cacheLock.unlock()

        return (storage, len)
    }

    private static func measureTcpConnect(host: String, port: UInt16, timeoutMs: Int32) -> Float? {
        guard let resolved = getOrResolveAddress(host: host, port: port) else { return nil }
        var addr = resolved.0
        let addrLen = resolved.1

        let sock = socket(Int32(addr.ss_family), SOCK_STREAM, IPPROTO_TCP)
        guard sock >= 0 else { return nil }
        defer { close(sock) }

        // Set non-blocking mode
        let flags = fcntl(sock, F_GETFL, 0)
        _ = fcntl(sock, F_SETFL, flags | O_NONBLOCK)

        let start = DispatchTime.now().uptimeNanoseconds
        let connectRes = withUnsafePointer(to: &addr) { ptr in
            ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                connect(sock, sa, addrLen)
            }
        }

        if connectRes == 0 {
            let elapsed = Float(DispatchTime.now().uptimeNanoseconds - start) / 1_000_000.0
            return elapsed
        }

        guard errno == EINPROGRESS else { return nil }

        var pfd = pollfd(fd: sock, events: Int16(POLLOUT), revents: 0)
        let pollRes = poll(&pfd, 1, timeoutMs)
        guard pollRes > 0 && (pfd.revents & Int16(POLLOUT)) != 0 else {
            return nil
        }

        var soError: Int32 = 0
        var len = socklen_t(MemoryLayout<Int32>.size)
        if getsockopt(sock, SOL_SOCKET, SO_ERROR, &soError, &len) == 0 && soError == 0 {
            let elapsed = Float(DispatchTime.now().uptimeNanoseconds - start) / 1_000_000.0
            return elapsed
        }
        return nil
    }
}
