import Foundation
import Combine
import AppKit
import ServiceManagement

@MainActor
public final class AppPreferences: ObservableObject {
    public static let shared = AppPreferences()

    private let defaults = UserDefaults.standard
    private var appearanceObserver: Any? = nil

    private enum Keys {
        static let presetServer = "preset_server"
        static let customHost = "custom_host"
        static let displayMode = "display_mode"
        static let overlayX = "overlay_x"
        static let overlayY = "overlay_y"
        static let lastSavedOverlayX = "last_saved_overlay_x"
        static let lastSavedOverlayY = "last_saved_overlay_y"
        static let lockOverlayPosition = "lock_overlay_position"
        static let blockAppsEnabled = "block_apps_enabled"
        static let blockedBundleIds = "blocked_bundle_ids"
        static let intervalMs = "interval_ms"
        static let serviceActive = "service_active"
        static let themeMode = "theme_mode"
        static let appFont = "app_font"
        static let fontBold = "font_bold"
        static let fontItalic = "font_italic"
        static let fontSizeSp = "font_size_sp"
        static let textShadow = "text_shadow"
        static let startOnBoot = "start_on_boot"
        static let showFloatingOverlay = "show_floating_overlay"
        static let showMsUnit = "show_ms_unit"
        static let greenThresholdMs = "green_threshold_ms"
        static let orangeThresholdMs = "orange_threshold_ms"
    }

    @Published public var selectedPreset: PresetServer {
        didSet { defaults.set(selectedPreset.rawValue, forKey: Keys.presetServer) }
    }

    @Published public var customHost: String {
        didSet { defaults.set(customHost, forKey: Keys.customHost) }
    }

    @Published public var displayMode: DisplayMode {
        didSet { defaults.set(displayMode.rawValue, forKey: Keys.displayMode) }
    }

    @Published public var appFont: AppFont {
        didSet { defaults.set(appFont.rawValue, forKey: Keys.appFont) }
    }

    @Published public var isBold: Bool {
        didSet { defaults.set(isBold, forKey: Keys.fontBold) }
    }

    @Published public var isItalic: Bool {
        didSet { defaults.set(isItalic, forKey: Keys.fontItalic) }
    }

    @Published public var hasTextShadow: Bool {
        didSet { defaults.set(hasTextShadow, forKey: Keys.textShadow) }
    }

    @Published public var showMsUnit: Bool {
        didSet { defaults.set(showMsUnit, forKey: Keys.showMsUnit) }
    }

    @Published public var greenThresholdMs: Int {
        didSet { defaults.set(greenThresholdMs, forKey: Keys.greenThresholdMs) }
    }

    @Published public var orangeThresholdMs: Int {
        didSet { defaults.set(orangeThresholdMs, forKey: Keys.orangeThresholdMs) }
    }

    @Published public var fontSizeSp: Float {
        didSet {
            let clamped = min(max(fontSizeSp, 8.0), 50.0)
            if fontSizeSp != clamped {
                fontSizeSp = clamped
                return
            }
            defaults.set(clamped, forKey: Keys.fontSizeSp)
        }
    }

    @Published public var startOnBoot: Bool {
        didSet {
            defaults.set(startOnBoot, forKey: Keys.startOnBoot)
            updateLoginItem(enabled: startOnBoot)
        }
    }

    @Published public var showFloatingOverlay: Bool {
        didSet { defaults.set(showFloatingOverlay, forKey: Keys.showFloatingOverlay) }
    }

    @Published public var lockOverlayPosition: Bool {
        didSet { defaults.set(lockOverlayPosition, forKey: Keys.lockOverlayPosition) }
    }

    @Published public var blockAppsEnabled: Bool {
        didSet { defaults.set(blockAppsEnabled, forKey: Keys.blockAppsEnabled) }
    }

    @Published public var blockedBundleIds: Set<String> {
        didSet { defaults.set(Array(blockedBundleIds).sorted(), forKey: Keys.blockedBundleIds) }
    }

    @Published public var overlayX: Int {
        didSet { defaults.set(overlayX, forKey: Keys.overlayX) }
    }

    @Published public var overlayY: Int {
        didSet { defaults.set(overlayY, forKey: Keys.overlayY) }
    }

    @Published public var lastSavedOverlayX: Int {
        didSet { defaults.set(lastSavedOverlayX, forKey: Keys.lastSavedOverlayX) }
    }

    @Published public var lastSavedOverlayY: Int {
        didSet { defaults.set(lastSavedOverlayY, forKey: Keys.lastSavedOverlayY) }
    }

    @Published public var intervalMs: Int {
        didSet { defaults.set(intervalMs, forKey: Keys.intervalMs) }
    }

    @Published public var isServiceRunning: Bool {
        didSet { defaults.set(isServiceRunning, forKey: Keys.serviceActive) }
    }

    @Published public var themeMode: ThemeMode {
        didSet { defaults.set(themeMode.rawValue, forKey: Keys.themeMode) }
    }

    @Published public private(set) var systemIsDark: Bool

    public var effectiveIsDarkMode: Bool {
        switch themeMode {
        case .dark, .oled: return true
        case .light: return false
        case .system: return systemIsDark
        }
    }

    public var effectiveIsOledMode: Bool {
        themeMode == .oled
    }

    public var nextQuickThemeMode: ThemeMode {
        switch themeMode {
        case .dark: return .oled
        case .oled: return .light
        case .light: return .dark
        case .system: return systemIsDark ? .oled : .dark
        }
    }

    @Published public var showAboutDialog: Bool = false

    private init() {
        let presetRaw = defaults.string(forKey: Keys.presetServer) ?? PresetServer.google.rawValue
        self.selectedPreset = PresetServer(rawValue: presetRaw) ?? .google

        self.customHost = defaults.string(forKey: Keys.customHost) ?? "1.1.1.1"

        let modeRaw = defaults.string(forKey: Keys.displayMode) ?? DisplayMode.both.rawValue
        self.displayMode = DisplayMode(rawValue: modeRaw) ?? .both

        let fontRaw = defaults.string(forKey: Keys.appFont) ?? AppFont.monospace.rawValue
        self.appFont = AppFont(rawValue: fontRaw) ?? .monospace

        if defaults.object(forKey: Keys.fontBold) == nil {
            self.isBold = true
        } else {
            self.isBold = defaults.bool(forKey: Keys.fontBold)
        }

        self.isItalic = defaults.bool(forKey: Keys.fontItalic)
        self.hasTextShadow = defaults.bool(forKey: Keys.textShadow)

        if defaults.object(forKey: Keys.showMsUnit) == nil {
            self.showMsUnit = true
        } else {
            self.showMsUnit = defaults.bool(forKey: Keys.showMsUnit)
        }

        let savedGreen = defaults.integer(forKey: Keys.greenThresholdMs)
        self.greenThresholdMs = savedGreen > 0 ? savedGreen : 10

        let savedOrange = defaults.integer(forKey: Keys.orangeThresholdMs)
        self.orangeThresholdMs = savedOrange > 0 ? savedOrange : 100

        let savedSize = defaults.float(forKey: Keys.fontSizeSp)
        self.fontSizeSp = savedSize > 0 ? min(max(savedSize, 8.0), 50.0) : 12.0

        self.startOnBoot = defaults.bool(forKey: Keys.startOnBoot)
        self.showFloatingOverlay = defaults.bool(forKey: Keys.showFloatingOverlay)
        self.lockOverlayPosition = defaults.bool(forKey: Keys.lockOverlayPosition)
        self.blockAppsEnabled = defaults.bool(forKey: Keys.blockAppsEnabled)

        if let savedApps = defaults.stringArray(forKey: Keys.blockedBundleIds) {
            self.blockedBundleIds = Set(savedApps)
        } else {
            self.blockedBundleIds = []
        }

        let initialX = defaults.object(forKey: Keys.overlayX) == nil ? 1200 : defaults.integer(forKey: Keys.overlayX)
        let initialY = defaults.object(forKey: Keys.overlayY) == nil ? 40 : defaults.integer(forKey: Keys.overlayY)
        self.overlayX = initialX
        self.overlayY = initialY

        self.lastSavedOverlayX = defaults.object(forKey: Keys.lastSavedOverlayX) == nil
            ? initialX
            : defaults.integer(forKey: Keys.lastSavedOverlayX)
        self.lastSavedOverlayY = defaults.object(forKey: Keys.lastSavedOverlayY) == nil
            ? initialY
            : defaults.integer(forKey: Keys.lastSavedOverlayY)

        let savedInterval = defaults.integer(forKey: Keys.intervalMs)
        self.intervalMs = savedInterval > 0 ? savedInterval : 1000

        if defaults.object(forKey: Keys.serviceActive) == nil {
            self.isServiceRunning = true // Start active in menu bar by default on macOS
        } else {
            self.isServiceRunning = defaults.bool(forKey: Keys.serviceActive)
        }

        let themeRaw = defaults.string(forKey: Keys.themeMode) ?? ThemeMode.system.rawValue
        self.themeMode = ThemeMode(rawValue: themeRaw) ?? .system
        self.systemIsDark = Self.detectMacSystemDarkMode()

        appearanceObserver = DistributedNotificationCenter.default().addObserver(
            forName: Notification.Name("AppleInterfaceThemeChangedNotification"),
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.systemIsDark = Self.detectMacSystemDarkMode()
            }
        }
    }

    private static func detectMacSystemDarkMode() -> Bool {
        if let style = UserDefaults.standard.string(forKey: "AppleInterfaceStyle") {
            return style.caseInsensitiveCompare("Dark") == .orderedSame
        }
        if let bestMatch = NSApp?.effectiveAppearance.bestMatch(from: [.darkAqua, .aqua]) {
            return bestMatch == .darkAqua
        }
        return false
    }

    public func toggleQuickTheme() {
        themeMode = nextQuickThemeMode
    }

    public func saveManualOverlayPosition(x: Int, y: Int) {
        overlayX = x
        overlayY = y
        lastSavedOverlayX = x
        lastSavedOverlayY = y
    }

    public func getActiveHost() -> String {
        if selectedPreset == .custom {
            return Self.cleanHostInput(customHost)
        } else {
            return selectedPreset.host
        }
    }

    nonisolated public static func cleanHostInput(_ input: String) -> String {
        var cleaned = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.lowercased().hasPrefix("http://") {
            cleaned = String(cleaned.dropFirst(7))
        } else if cleaned.lowercased().hasPrefix("https://") {
            cleaned = String(cleaned.dropFirst(8))
        }
        if let slashIndex = cleaned.firstIndex(of: "/") {
            cleaned = String(cleaned[..<slashIndex])
        }
        cleaned = cleaned.trimmingCharacters(in: .whitespacesAndNewlines)

        // Handle bracketed IPv6 e.g. [2606:4700:4700::1111]:443
        if cleaned.hasPrefix("[") {
            if let closeBracket = cleaned.firstIndex(of: "]"), closeBracket > cleaned.index(after: cleaned.startIndex) {
                cleaned = String(cleaned[cleaned.index(after: cleaned.startIndex)..<closeBracket])
            }
        } else {
            // Only strip :port if there is a single colon (IPv4 or hostname with port)
            let firstColon = cleaned.firstIndex(of: ":")
            let lastColon = cleaned.lastIndex(of: ":")
            if let first = firstColon, first == lastColon {
                cleaned = String(cleaned[..<first])
            }
        }

        cleaned = cleaned.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty,
              !cleaned.hasPrefix("-"),
              !cleaned.hasPrefix("."),
              !cleaned.hasSuffix("."),
              !cleaned.contains(".."),
              cleaned.count <= 253 else {
            return "8.8.8.8"
        }

        if cleaned.contains(":") {
            // IPv6 literal allowlist
            let ipv6Allowed = CharacterSet(charactersIn: "0123456789abcdefABCDEF:")
            guard cleaned.count >= 2,
                  cleaned.count <= 45,
                  cleaned.unicodeScalars.allSatisfy({ ipv6Allowed.contains($0) }) else {
                return "8.8.8.8"
            }
            return cleaned
        } else {
            // Hostname / IPv4 allowlist
            let hostAllowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-")
            guard !cleaned.hasSuffix("-"),
                  cleaned.unicodeScalars.allSatisfy({ hostAllowed.contains($0) }) else {
                return "8.8.8.8"
            }
            return cleaned
        }
    }

    private func updateLoginItem(enabled: Bool) {
        if #available(macOS 13.0, *) {
            do {
                if enabled {
                    try SMAppService.mainApp.register()
                } else {
                    try SMAppService.mainApp.unregister()
                }
            } catch {
                // Fallback to User LaunchAgent plist if running as an unsigned local app bundle
                updateLaunchAgentFallback(enabled: enabled)
            }
        }
    }

    private func updateLaunchAgentFallback(enabled: Bool) {
        let fm = FileManager.default
        guard let libraryDir = fm.urls(for: .libraryDirectory, in: .userDomainMask).first else { return }
        let launchAgentsDir = libraryDir.appendingPathComponent("LaunchAgents")
        let plistURL = launchAgentsDir.appendingPathComponent("com.medusko.lagatron.mac.plist")

        if enabled {
            guard let execPath = Bundle.main.executablePath else { return }
            try? fm.createDirectory(at: launchAgentsDir, withIntermediateDirectories: true)
            let plist: [String: Any] = [
                "Label": "com.medusko.lagatron.mac",
                "ProgramArguments": [execPath],
                "RunAtLoad": true
            ]
            if let data = try? PropertyListSerialization.data(fromPropertyList: plist, format: .xml, options: 0) {
                try? data.write(to: plistURL)
            }
        } else {
            try? fm.removeItem(at: plistURL)
        }
    }
}
