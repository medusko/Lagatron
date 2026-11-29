import Foundation
import Combine
import AppKit
import Network

@MainActor
public final class PingMonitorService: ObservableObject {
    public static let shared = PingMonitorService()

    private let maxHistorySize = 50
    private let lowPowerFloorMs = 5000
    private let prefs = AppPreferences.shared

    @Published public private(set) var history: [PingPoint] = []
    @Published public private(set) var latestPing: PingResult? = nil

    // Precomputed rolling statistics to eliminate repeated O(N) calculations in SwiftUI views
    @Published public private(set) var minPing: Float = 0
    @Published public private(set) var maxPing: Float = 0
    @Published public private(set) var avgPing: Float = 0
    @Published public private(set) var validSamplesCount: Int = 0

    // Power, reachability, and frontmost blocked-app telemetry state
    @Published public private(set) var isNetworkAvailable: Bool = true
    @Published public private(set) var isLowPowerMode: Bool = ProcessInfo.processInfo.isLowPowerModeEnabled
    @Published public private(set) var isSuppressedByBlockedApp: Bool = false

    private var isSystemAwake: Bool = true
    private var isDisplayAwake: Bool = true
    private var hasReceivedInitialPath: Bool = false

    private var pingTask: Task<Void, Never>? = nil
    private var hostDebounceTask: Task<Void, Never>? = nil
    private var manualRefreshTask: Task<Void, Never>? = nil

    private var workspaceObservers: [Any] = []
    private var powerObserver: Any? = nil
    private let pathMonitor = NWPathMonitor()
    private let pathMonitorQueue = DispatchQueue(label: "com.medusko.lagatron.mac.pathmonitor", qos: .utility)

    private var lastObservedHost: String = ""
    private var lastObservedInterval: Int = 0

    public var onPingUpdated: ((PingResult?) -> Void)?

    public var effectiveIntervalMs: Int {
        isLowPowerMode ? max(prefs.intervalMs, lowPowerFloorMs) : prefs.intervalMs
    }

    private var shouldRunPingLoop: Bool {
        prefs.isServiceRunning && isSystemAwake && isDisplayAwake && isNetworkAvailable
    }

    private init() {
        setupSystemAndAppObservers()
        setupNetworkPathMonitor()
        evaluateFrontmostApp(bundleId: NSWorkspace.shared.frontmostApplication?.bundleIdentifier)
    }

    private func setupSystemAndAppObservers() {
        let wsCenter = NSWorkspace.shared.notificationCenter

        workspaceObservers.append(
            wsCenter.addObserver(forName: NSWorkspace.willSleepNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self = self else { return }
                    self.isSystemAwake = false
                    if self.prefs.isServiceRunning {
                        self.recordInterruption(reason: "Sleep")
                        self.pausePingLoop()
                    }
                }
            }
        )

        workspaceObservers.append(
            wsCenter.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self = self else { return }
                    self.isSystemAwake = true
                    if self.shouldRunPingLoop && self.pingTask == nil {
                        self.recordInterruption(reason: "Wake")
                        self.startPingLoop()
                    }
                }
            }
        )

        workspaceObservers.append(
            wsCenter.addObserver(forName: NSWorkspace.screensDidSleepNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self = self else { return }
                    self.isDisplayAwake = false
                    if self.prefs.isServiceRunning {
                        self.recordInterruption(reason: "Display Off")
                        self.pausePingLoop()
                    }
                }
            }
        )

        workspaceObservers.append(
            wsCenter.addObserver(forName: NSWorkspace.screensDidWakeNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self = self else { return }
                    self.isDisplayAwake = true
                    if self.shouldRunPingLoop && self.pingTask == nil {
                        self.recordInterruption(reason: "Display Wake")
                        self.startPingLoop()
                    }
                }
            }
        )

        workspaceObservers.append(
            wsCenter.addObserver(forName: NSWorkspace.didActivateApplicationNotification, object: nil, queue: .main) { [weak self] notification in
                let app = notification.userInfo?[NSWorkspace.applicationUserInfoKey] as? NSRunningApplication
                let bundleId = app?.bundleIdentifier ?? NSWorkspace.shared.frontmostApplication?.bundleIdentifier
                Task { @MainActor [weak self] in
                    self?.evaluateFrontmostApp(bundleId: bundleId)
                }
            }
        )

        powerObserver = NotificationCenter.default.addObserver(
            forName: Notification.Name.NSProcessInfoPowerStateDidChange,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            let lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
            Task { @MainActor [weak self] in
                guard let self = self, self.isLowPowerMode != lowPower else { return }
                self.isLowPowerMode = lowPower
                if self.prefs.isServiceRunning {
                    self.recordInterruption(reason: lowPower ? "Low Power On" : "Low Power Off")
                    if self.shouldRunPingLoop {
                        self.startPingLoop()
                    }
                }
            }
        }
    }

    private func setupNetworkPathMonitor() {
        pathMonitor.pathUpdateHandler = { [weak self] path in
            let satisfied = (path.status == .satisfied)
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                let wasInitialized = self.hasReceivedInitialPath
                self.hasReceivedInitialPath = true

                guard self.isNetworkAvailable != satisfied || !wasInitialized else { return }
                let previous = self.isNetworkAvailable
                self.isNetworkAvailable = satisfied

                guard self.prefs.isServiceRunning else { return }

                if !satisfied {
                    self.recordInterruption(reason: "No Network")
                    self.pausePingLoop()
                    let errResult = PingResult(latencyMs: nil, isSuccess: false, host: self.prefs.getActiveHost())
                    self.latestPing = errResult
                    self.onPingUpdated?(errResult)
                } else if wasInitialized && !previous {
                    self.recordInterruption(reason: "Network Restored")
                    if self.shouldRunPingLoop {
                        self.startPingLoop()
                    }
                }
            }
        }
        pathMonitor.start(queue: pathMonitorQueue)
    }

    public func evaluateFrontmostApp(bundleId: String? = nil) {
        let activeBundleId = bundleId ?? NSWorkspace.shared.frontmostApplication?.bundleIdentifier
        let shouldSuppress: Bool
        if prefs.blockAppsEnabled,
           !prefs.blockedBundleIds.isEmpty,
           let id = activeBundleId,
           id != "com.medusko.lagatron.mac",
           id != Bundle.main.bundleIdentifier {
            shouldSuppress = prefs.blockedBundleIds.contains(id)
        } else {
            shouldSuppress = false
        }

        if isSuppressedByBlockedApp != shouldSuppress {
            isSuppressedByBlockedApp = shouldSuppress
            onPingUpdated?(latestPing)
        }
    }

    public func start() {
        prefs.isServiceRunning = true
        evaluateFrontmostApp()
        recordInterruption(reason: "Started")
        if shouldRunPingLoop {
            startPingLoop()
        } else if !isNetworkAvailable {
            let errResult = PingResult(latencyMs: nil, isSuccess: false, host: prefs.getActiveHost())
            latestPing = errResult
        }
        onPingUpdated?(latestPing)
    }

    public func stop() {
        prefs.isServiceRunning = false
        manualRefreshTask?.cancel()
        manualRefreshTask = nil
        recordInterruption(reason: "Stopped")
        pausePingLoop()
        onPingUpdated?(nil)
    }

    public func toggle() {
        if prefs.isServiceRunning {
            stop()
        } else {
            start()
        }
    }

    public func manualRefresh() {
        guard prefs.isServiceRunning else { return }
        manualRefreshTask?.cancel()
        let host = prefs.getActiveHost()
        manualRefreshTask = Task { @MainActor [weak self] in
            let result = await PingEngine.ping(host: host)
            guard let self = self, !Task.isCancelled, self.prefs.isServiceRunning else { return }
            self.recordPing(result)
            self.onPingUpdated?(result)
        }
    }

    public func notifyConfigChanged() {
        hostDebounceTask?.cancel()
        hostDebounceTask = nil
        evaluateFrontmostApp()

        let activeHost = prefs.getActiveHost()
        let activeInterval = effectiveIntervalMs

        if activeHost != lastObservedHost || activeInterval != lastObservedInterval {
            if prefs.isServiceRunning {
                if activeHost != lastObservedHost {
                    recordInterruption(reason: "Target: \(activeHost)")
                }
                if shouldRunPingLoop {
                    startPingLoop()
                }
            }
        }
        onPingUpdated?(latestPing)
    }

    public func notifyCustomHostChanged() {
        hostDebounceTask?.cancel()
        hostDebounceTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 500_000_000)
            guard let self = self, !Task.isCancelled else { return }
            self.notifyConfigChanged()
        }
    }

    private func pausePingLoop() {
        hostDebounceTask?.cancel()
        hostDebounceTask = nil
        pingTask?.cancel()
        pingTask = nil
    }

    private func startPingLoop() {
        pausePingLoop()
        guard shouldRunPingLoop else { return }

        let host = prefs.getActiveHost()
        let interval = effectiveIntervalMs
        lastObservedHost = host
        lastObservedInterval = interval

        pingTask = Task { [weak self] in
            guard let self = self else { return }

            let stream = PingEngine.stream(host: host, intervalMs: interval)
            for await result in stream {
                if Task.isCancelled || !self.shouldRunPingLoop {
                    break
                }
                self.recordPing(result)
                self.onPingUpdated?(result)
            }
        }
    }

    public func recordPing(_ result: PingResult) {
        latestPing = result
        let latency = result.latencyMs ?? -1.0
        var updated = history
        updated.append(PingPoint(latencyMs: latency, isInterruption: false))
        if updated.count > maxHistorySize {
            updated.removeFirst(updated.count - maxHistorySize)
        }
        history = updated
        updateStatistics(history: updated)
    }

    public func recordInterruption(reason: String) {
        var updated = history
        if let last = updated.last, !last.isInterruption {
            updated.append(PingPoint(latencyMs: -2.0, isInterruption: true, label: reason))
            if updated.count > maxHistorySize {
                updated.removeFirst(updated.count - maxHistorySize)
            }
            history = updated
            updateStatistics(history: updated)
        }
    }

    private func updateStatistics(history: [PingPoint]) {
        var minVal: Float = .greatestFiniteMagnitude
        var maxVal: Float = 0
        var sum: Float = 0
        var count: Int = 0

        for point in history {
            if !point.isInterruption && point.latencyMs >= 0 {
                let ms = point.latencyMs
                if ms < minVal { minVal = ms }
                if ms > maxVal { maxVal = ms }
                sum += ms
                count += 1
            }
        }

        if count > 0 {
            self.minPing = minVal
            self.maxPing = maxVal
            self.avgPing = sum / Float(count)
            self.validSamplesCount = count
        } else {
            self.minPing = 0
            self.maxPing = 0
            self.avgPing = 0
            self.validSamplesCount = 0
        }
    }

    public func clearHistory() {
        history = []
        latestPing = nil
        minPing = 0
        maxPing = 0
        avgPing = 0
        validSamplesCount = 0
    }
}
