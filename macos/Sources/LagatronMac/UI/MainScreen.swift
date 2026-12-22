import SwiftUI
import AppKit
import Combine

@MainActor
private final class MainScreenUIState: ObservableObject {
    static let shared = MainScreenUIState()

    @Published var xInputText: String = ""
    @Published var yInputText: String = ""

    @Published var showBlockedAppsPicker: Bool = false
    @Published var installedApps: [InstalledMacApp] = []
    @Published var isLoadingApps: Bool = false
    @Published var appSearchQuery: String = ""
    @Published var showBlockedOnly: Bool = false
    @Published var activeNudgeIcon: String? = nil

    private var nudgeTask: Task<Void, Never>? = nil

    private init() {}

    func beginNudge(icon: String, action: @escaping () -> Void) {
        guard activeNudgeIcon != icon else { return }
        activeNudgeIcon = icon
        action()
        nudgeTask?.cancel()
        nudgeTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 350_000_000)
            while let self = self, !Task.isCancelled, self.activeNudgeIcon == icon {
                action()
                try? await Task.sleep(nanoseconds: 80_000_000)
            }
        }
    }

    func endNudge(icon: String) {
        if activeNudgeIcon == icon {
            activeNudgeIcon = nil
            nudgeTask?.cancel()
            nudgeTask = nil
        }
    }
}

public struct MainScreen: View {
    private static let posixLocale = Locale(identifier: "en_US_POSIX")

    @ObservedObject private var prefs = AppPreferences.shared
    @ObservedObject private var monitor = PingMonitorService.shared
    @ObservedObject private var uiState = MainScreenUIState.shared

    public init() {}

    private var theme: ThemePalette {
        ThemePalette(isDark: prefs.effectiveIsDarkMode, isOled: prefs.effectiveIsOledMode)
    }

    private var preferredScheme: ColorScheme? {
        switch prefs.themeMode {
        case .system: return nil
        case .dark, .oled: return .dark
        case .light: return .light
        }
    }

    private var appVersionString: String {
        if let ver = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String, !ver.isEmpty {
            return ver.hasPrefix("v") ? ver : "v\(ver)"
        }
        return "v1.2.0"
    }

    private var appBuildString: String {
        if let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String, !build.isEmpty {
            return build
        }
        return "8"
    }

    public var body: some View {
        ZStack {
            theme.background.ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                if prefs.showAboutDialog {
                    aboutScrollView
                } else if uiState.showBlockedAppsPicker {
                    blockedAppsPickerView
                } else {
                    mainSettingsScrollView
                    bottomActionBar
                }
            }
        }
        .frame(minWidth: 420, idealWidth: 430, minHeight: 680, idealHeight: 740)
        .preferredColorScheme(preferredScheme)
        .onAppear {
            uiState.xInputText = "\(prefs.overlayX)"
            uiState.yInputText = "\(prefs.overlayY)"
        }
        .onChange(of: prefs.overlayX) { newVal in
            let str = "\(newVal)"
            if uiState.xInputText != str { uiState.xInputText = str }
        }
        .onChange(of: prefs.overlayY) { newVal in
            let str = "\(newVal)"
            if uiState.yInputText != str { uiState.yInputText = str }
        }
    }

    private var mainSettingsScrollView: some View {
        ScrollView(.vertical, showsIndicators: true) {
            VStack(spacing: 14) {
                targetSelectorCard
                pingGraphCard
                displayModeSelectorCard
                overlayPreviewCard
                floatingOverlayPositionCard
                blockedAppsCard
                themeModeSelectorCard
                startOnBootCard
            }
            .padding(14)
        }
    }

    // MARK: - Top App Bar
    private var topBar: some View {
        HStack(spacing: 10) {
            if prefs.showAboutDialog {
                Button {
                    prefs.showAboutDialog = false
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 13, weight: .bold))
                        Text("About Lagatron")
                            .font(.system(size: 16, weight: .black))
                    }
                    .foregroundColor(theme.onSurface)
                }
                .buttonStyle(.plain)
            } else if uiState.showBlockedAppsPicker {
                Button {
                    uiState.showBlockedAppsPicker = false
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 13, weight: .bold))
                        Text("Block HUD in Apps")
                            .font(.system(size: 16, weight: .black))
                    }
                    .foregroundColor(theme.onSurface)
                }
                .buttonStyle(.plain)
            } else {
                Text("Lagatron")
                    .font(.system(size: 20, weight: .black))
                    .foregroundColor(theme.onSurface)

                let isRunning = prefs.isServiceRunning
                let isOffline = isRunning && !monitor.isNetworkAvailable
                let badgeColor: Color = !isRunning
                    ? LagatronColors.pingRed
                    : (isOffline ? LagatronColors.pingOrange : LagatronColors.pingGreen)
                let badgeLabel: String = !isRunning
                    ? "STOPPED"
                    : (isOffline ? "OFFLINE" : "ACTIVE")

                HStack(spacing: 5) {
                    Circle()
                        .fill(badgeColor)
                        .frame(width: 7, height: 7)
                    Text(badgeLabel)
                        .font(.system(size: 10, weight: .bold))
                        .foregroundColor(badgeColor)
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(badgeColor.opacity(0.15))
                .overlay(
                    Capsule().stroke(badgeColor, lineWidth: 1)
                )
                .clipShape(Capsule())
            }

            Spacer()

            Button {
                uiState.showBlockedAppsPicker = false
                prefs.showAboutDialog.toggle()
            } label: {
                Image(systemName: prefs.showAboutDialog ? "info.circle.fill" : "info.circle")
                    .font(.system(size: 16))
                    .foregroundColor(theme.primary)
            }
            .buttonStyle(.plain)
            .help(prefs.showAboutDialog ? "Back to Settings" : "About Lagatron & What's New")

            Button {
                prefs.toggleQuickTheme()
            } label: {
                Image(systemName: prefs.nextQuickThemeMode.iconName)
                    .font(.system(size: 16))
                    .foregroundColor(theme.primary)
            }
            .buttonStyle(.plain)
            .help("Switch to \(prefs.nextQuickThemeMode.title) (Current: \(prefs.themeMode.title))")

            Button {
                NSApp.terminate(nil)
            } label: {
                Image(systemName: "power")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(theme.onSurfaceVariant)
            }
            .buttonStyle(.plain)
            .help("Quit Lagatron")
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(theme.surface)
        .overlay(
            Rectangle()
                .frame(height: 1)
                .foregroundColor(theme.outline),
            alignment: .bottom
        )
    }

    // MARK: - Target Selector Card
    private var targetSelectorCard: some View {
        CardContainer(theme: theme) {
            VStack(alignment: .leading, spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Ping Target")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(theme.onSurface)
                    Text("Select a public DNS server or specify your own IP / web address")
                        .font(.system(size: 12))
                        .foregroundColor(theme.onSurfaceVariant)
                }

                LazyVGrid(columns: [GridItem(.adaptive(minimum: 135), spacing: 8)], spacing: 8) {
                    ForEach(PresetServer.allCases) { preset in
                        let isSelected = (prefs.selectedPreset == preset)
                        ChipButton(
                            title: preset.chipLabel,
                            isSelected: isSelected,
                            showCheckmark: true,
                            theme: theme
                        ) {
                            prefs.selectedPreset = preset
                            monitor.notifyConfigChanged()
                        }
                    }
                }

                if prefs.selectedPreset == .custom {
                    HStack(spacing: 8) {
                        Image(systemName: "network")
                            .foregroundColor(theme.primary)
                        TextField("e.g. 192.168.1.1 or github.com", text: $prefs.customHost)
                            .textFieldStyle(.plain)
                            .font(.system(size: 13, design: .monospaced))
                            .foregroundColor(theme.onSurface)
                            .onChange(of: prefs.customHost) { _ in
                                monitor.notifyCustomHostChanged()
                            }
                            .onSubmit {
                                monitor.notifyConfigChanged()
                            }
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(theme.surfaceVariant)
                    .cornerRadius(8)
                    .overlay(
                        RoundedRectangle(cornerRadius: 8)
                            .stroke(theme.primary.opacity(0.7), lineWidth: 1)
                    )
                }

                // Ping Frequency Slider (.5 to 60 seconds)
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        Text("Ping Frequency")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(theme.onSurface)
                        Spacer()
                        if prefs.intervalMs != 1000 {
                            Button(action: {
                                prefs.intervalMs = 1000
                                monitor.notifyConfigChanged()
                            }) {
                                Text("Reset")
                                    .font(.system(size: 10.5, weight: .bold))
                                    .foregroundColor(theme.primary)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(theme.surfaceVariant)
                                    .cornerRadius(4)
                            }
                            .buttonStyle(.plain)
                        }
                        Text(String(format: "%.1f sec", locale: Self.posixLocale, Double(prefs.intervalMs) / 1000.0))
                            .font(.system(size: 12.5, weight: .bold, design: .monospaced))
                            .foregroundColor(theme.primary)
                    }

                    if monitor.isLowPowerMode && prefs.intervalMs < 5000 {
                        Text("macOS Low Power Mode active — minimum 5.0s interval enforced")
                            .font(.system(size: 10.5, weight: .semibold))
                            .foregroundColor(LagatronColors.pingOrange)
                    }

                    Slider(
                        value: Binding(
                            get: { Double(prefs.intervalMs) / 1000.0 },
                            set: { newValue in
                                prefs.intervalMs = Int(newValue * 1000.0)
                            }
                        ),
                        in: 0.5...60.0,
                        step: 0.5,
                        onEditingChanged: { isEditing in
                            if !isEditing {
                                monitor.notifyConfigChanged()
                            }
                        }
                    )
                    .tint(theme.primary)

                    HStack {
                        Text("0.5s")
                            .font(.system(size: 10))
                            .foregroundColor(theme.onSurfaceVariant)
                        Spacer()
                        Text("1.0s (Default)")
                            .font(.system(size: 10))
                            .foregroundColor(theme.onSurfaceVariant)
                        Spacer()
                        Text("60.0s")
                            .font(.system(size: 10))
                            .foregroundColor(theme.onSurfaceVariant)
                    }
                }
                .padding(.top, 4)
            }
        }
    }

    // MARK: - Live Latency Graph Card
    private var pingGraphCard: some View {
        let isRunning = prefs.isServiceRunning
        let latest = monitor.latestPing
        let currentStatus = latest?.statusForThresholds(
            greenThresholdMs: prefs.greenThresholdMs,
            orangeThresholdMs: prefs.orangeThresholdMs
        )
        let history = monitor.history
        let minPing = monitor.minPing
        let maxPing = monitor.maxPing
        let avgPing = monitor.avgPing
        let samplesCount = monitor.validSamplesCount

        return CardContainer(theme: theme) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Live Latency Graph")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(theme.onSurface)
                        Text(isRunning ? "Rolling latency (Green <\(prefs.greenThresholdMs)ms, Yellow ≤\(prefs.orangeThresholdMs)ms, Red >\(prefs.orangeThresholdMs)ms)" : "Inactive - start monitor to record")
                            .font(.system(size: 11.5))
                            .foregroundColor(theme.onSurfaceVariant)
                    }

                    Spacer()

                    if isRunning {
                        Button {
                            monitor.manualRefresh()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(theme.primary)
                                .frame(width: 26, height: 26)
                                .background(theme.surfaceVariant)
                                .cornerRadius(7)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 7)
                                        .stroke(theme.outline, lineWidth: 1)
                                )
                        }
                        .buttonStyle(.plain)
                        .help("Refresh Ping Now")
                    }

                    if isRunning, let latest = latest, let currentStatus = currentStatus {
                        let statusColor = currentStatus.swiftUIColor
                        Text(latest.formattedLatency(showMs: prefs.showMsUnit))
                            .font(.system(size: 13, weight: .heavy, design: .monospaced))
                            .foregroundColor(statusColor)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(statusColor.opacity(0.15))
                            .overlay(
                                RoundedRectangle(cornerRadius: 8)
                                    .stroke(statusColor.opacity(0.5), lineWidth: 1)
                            )
                            .cornerRadius(8)
                    }
                }

                // Stats summary row
                HStack {
                    Spacer()
                    StatItemView(label: "MIN", value: samplesCount == 0 ? "--" : String(format: "%.0f ms", locale: Self.posixLocale, minPing), theme: theme)
                    Spacer()
                    StatItemView(label: "AVG", value: samplesCount == 0 ? "--" : String(format: "%.1f ms", locale: Self.posixLocale, avgPing), theme: theme)
                    Spacer()
                    StatItemView(label: "MAX", value: samplesCount == 0 ? "--" : String(format: "%.0f ms", locale: Self.posixLocale, maxPing), theme: theme)
                    Spacer()
                    StatItemView(label: "SAMPLES", value: "\(samplesCount)", theme: theme)
                    Spacer()
                }

                // Canvas Graph
                let activeColor = currentStatus?.swiftUIColor ?? theme.primary
                ZStack {
                    RoundedRectangle(cornerRadius: 10)
                        .fill(theme.surfaceVariant.opacity(0.35))
                        .overlay(
                            RoundedRectangle(cornerRadius: 10)
                                .stroke(theme.outline.opacity(0.4), lineWidth: 1)
                        )

                    if history.isEmpty {
                        Text(isRunning ? "Waiting for ping packets..." : "Start monitor to begin plotting")
                            .font(.system(size: 12))
                            .foregroundColor(theme.onSurfaceVariant)
                    } else {
                        PingGraphCanvas(
                            history: history,
                            maxPing: maxPing,
                            activeColor: activeColor,
                            gridColor: theme.outline.opacity(0.25)
                        )
                        .padding(.horizontal, 8)
                        .padding(.vertical, 12)
                    }
                }
                .frame(height: 130)
            }
        }
    }

    // MARK: - Display Mode & Typography Card
    private var displayModeSelectorCard: some View {
        CardContainer(theme: theme) {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Display Style")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(theme.onSurface)
                    Text("Choose how ping appears in the macOS Menu Bar & Floating HUD")
                        .font(.system(size: 12))
                        .foregroundColor(theme.onSurfaceVariant)
                }

                VStack(spacing: 6) {
                    ForEach(DisplayMode.allCases) { mode in
                        let isSelected = (prefs.displayMode == mode)
                        Button {
                            prefs.displayMode = mode
                            monitor.notifyConfigChanged()
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: isSelected ? "largecircle.fill.circle" : "circle")
                                    .font(.system(size: 15))
                                    .foregroundColor(isSelected ? theme.primary : theme.onSurfaceVariant)

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(mode.displayName)
                                        .font(.system(size: 13, weight: isSelected ? .bold : .medium))
                                        .foregroundColor(theme.onSurface)
                                    Text(mode.description)
                                        .font(.system(size: 11.5))
                                        .foregroundColor(theme.onSurfaceVariant)
                                }
                                Spacer()
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(isSelected ? theme.surfaceVariant : theme.surface)
                            .cornerRadius(10)
                            .overlay(
                                RoundedRectangle(cornerRadius: 10)
                                    .stroke(isSelected ? theme.primary : theme.outline.opacity(0.5), lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }

                Divider()
                    .background(theme.outline.opacity(0.4))

                VStack(alignment: .leading, spacing: 2) {
                    Text("Overlay Typography & Styling")
                        .font(.system(size: 13.5, weight: .bold))
                        .foregroundColor(theme.onSurface)
                    Text("Typeface, weight, and size for status bar & overlay readings")
                        .font(.system(size: 12))
                        .foregroundColor(theme.onSurfaceVariant)
                }

                // Font family chips
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 95), spacing: 8)], spacing: 8) {
                    ForEach(AppFont.allCases) { font in
                        let isSelected = (prefs.appFont == font)
                        ChipButton(
                            title: font.title,
                            isSelected: isSelected,
                            showCheckmark: true,
                            customFont: font.swiftUIFont(size: 12.5, isBold: isSelected, isItalic: false),
                            theme: theme
                        ) {
                            prefs.appFont = font
                            monitor.notifyConfigChanged()
                        }
                    }
                }

                // Bold, Italics, Shadow & Show "ms" toggles
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)], spacing: 8) {
                    StyleToggleChip(
                        title: "Bold",
                        icon: "bold",
                        isSelected: prefs.isBold,
                        theme: theme
                    ) {
                        prefs.isBold.toggle()
                        monitor.notifyConfigChanged()
                    }

                    StyleToggleChip(
                        title: "Italics",
                        icon: "italic",
                        isSelected: prefs.isItalic,
                        theme: theme
                    ) {
                        prefs.isItalic.toggle()
                        monitor.notifyConfigChanged()
                    }

                    StyleToggleChip(
                        title: "Shadow (1px)",
                        icon: "shadow",
                        isSelected: prefs.hasTextShadow,
                        theme: theme
                    ) {
                        prefs.hasTextShadow.toggle()
                        monitor.notifyConfigChanged()
                    }

                    StyleToggleChip(
                        title: "Show \"ms\"",
                        icon: prefs.showMsUnit ? "checkmark.circle.fill" : "circle",
                        isSelected: prefs.showMsUnit,
                        theme: theme
                    ) {
                        prefs.showMsUnit.toggle()
                        monitor.notifyConfigChanged()
                    }
                }

                // Font Size Slider (8.0 to 50.0 sp for Floating HUD; Menu Bar auto-clamps 9–16 pt)
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        Text("Font Size")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(theme.onSurface)
                        Spacer()
                        if prefs.fontSizeSp != 12.0 {
                            Button {
                                prefs.fontSizeSp = 12.0
                                monitor.notifyConfigChanged()
                            } label: {
                                Text("Reset")
                                    .font(.system(size: 10.5, weight: .bold))
                                    .foregroundColor(theme.primary)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(theme.surfaceVariant)
                                    .cornerRadius(4)
                            }
                            .buttonStyle(.plain)
                        }
                        Text(String(format: "%.1f sp", locale: Self.posixLocale, prefs.fontSizeSp))
                            .font(.system(size: 12, weight: .bold, design: .monospaced))
                            .foregroundColor(theme.primary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 2)
                            .background(theme.surfaceVariant)
                            .cornerRadius(6)
                    }

                    Slider(
                        value: Binding(
                            get: { Double(prefs.fontSizeSp) },
                            set: { newVal in
                                prefs.fontSizeSp = Float((newVal * 2).rounded() / 2)
                                monitor.notifyConfigChanged()
                            }
                        ),
                        in: 8.0...50.0,
                        step: 0.5
                    )
                    .tint(theme.primary)

                    HStack {
                        Text("8.0 sp")
                            .font(.system(size: 10))
                            .foregroundColor(theme.onSurfaceVariant)
                        Spacer()
                        Text("Menu Bar auto-fits 9–16 pt • HUD scales to 50 sp")
                            .font(.system(size: 10))
                            .foregroundColor(theme.onSurfaceVariant)
                        Spacer()
                        Text("50.0 sp")
                            .font(.system(size: 10))
                            .foregroundColor(theme.onSurfaceVariant)
                    }
                }

                Divider()
                    .background(theme.outline.opacity(0.4))

                // Latency Color Thresholds (G / Y / R)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Latency Color Thresholds (G / Y / R)")
                        .font(.system(size: 13.5, weight: .bold))
                        .foregroundColor(theme.onSurface)
                    Text("Customize millisecond cutoffs for Green, Yellow, and Red status")
                        .font(.system(size: 12))
                        .foregroundColor(theme.onSurfaceVariant)
                }

                HStack(spacing: 6) {
                    PresetPositionButton(title: "Default (10/100)", theme: theme) {
                        prefs.greenThresholdMs = 10
                        prefs.orangeThresholdMs = 100
                        monitor.notifyConfigChanged()
                    }
                    PresetPositionButton(title: "Gaming (30/80)", theme: theme) {
                        prefs.greenThresholdMs = 30
                        prefs.orangeThresholdMs = 80
                        monitor.notifyConfigChanged()
                    }
                    PresetPositionButton(title: "Relaxed (50/150)", theme: theme) {
                        prefs.greenThresholdMs = 50
                        prefs.orangeThresholdMs = 150
                        monitor.notifyConfigChanged()
                    }
                }

                HStack(spacing: 6) {
                    ThresholdBadgeView(
                        color: LagatronColors.pingGreen,
                        label: "GREEN",
                        range: "< \(prefs.greenThresholdMs) ms",
                        theme: theme
                    )
                    ThresholdBadgeView(
                        color: LagatronColors.pingOrange,
                        label: "YELLOW",
                        range: "\(prefs.greenThresholdMs)–\(prefs.orangeThresholdMs) ms",
                        theme: theme
                    )
                    ThresholdBadgeView(
                        color: LagatronColors.pingRed,
                        label: "RED",
                        range: "> \(prefs.orangeThresholdMs) ms",
                        theme: theme
                    )
                }

                // Green Cutoff Slider
                VStack(spacing: 4) {
                    HStack {
                        Text("Green Cutoff (< ms)")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundColor(theme.onSurface)
                        Spacer()
                        Text("< \(prefs.greenThresholdMs) ms")
                            .font(.system(size: 12, weight: .bold, design: .monospaced))
                            .foregroundColor(LagatronColors.pingGreen)
                    }
                    Slider(
                        value: Binding(
                            get: { Double(prefs.greenThresholdMs) },
                            set: { val in
                                let newGreen = max(5, Int((val / 5.0).rounded()) * 5)
                                prefs.greenThresholdMs = newGreen
                                if prefs.orangeThresholdMs < newGreen + 10 {
                                    prefs.orangeThresholdMs = newGreen + 10
                                }
                                monitor.notifyConfigChanged()
                            }
                        ),
                        in: 5.0...150.0,
                        step: 5.0
                    )
                    .tint(LagatronColors.pingGreen)
                }

                // Yellow Cutoff Slider
                VStack(spacing: 4) {
                    HStack {
                        Text("Yellow Cutoff (≤ ms)")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundColor(theme.onSurface)
                        Spacer()
                        Text("\(prefs.greenThresholdMs) – \(prefs.orangeThresholdMs) ms")
                            .font(.system(size: 12, weight: .bold, design: .monospaced))
                            .foregroundColor(LagatronColors.pingOrange)
                    }
                    Slider(
                        value: Binding(
                            get: { Double(prefs.orangeThresholdMs) },
                            set: { val in
                                let newOrange = max(prefs.greenThresholdMs + 5, Int((val / 5.0).rounded()) * 5)
                                prefs.orangeThresholdMs = newOrange
                                monitor.notifyConfigChanged()
                            }
                        ),
                        in: 15.0...300.0,
                        step: 5.0
                    )
                    .tint(LagatronColors.pingOrange)
                }
            }
        }
    }

    // MARK: - Live Overlay Preview Card
    private var overlayPreviewCard: some View {
        let isMonochrome = (prefs.displayMode == .monochromeText)
        let defaultText = theme.onSurface
        let greenColor = isMonochrome ? defaultText : LagatronColors.pingGreen
        let orangeColor = isMonochrome ? defaultText : LagatronColors.pingOrange
        let redColor = isMonochrome ? defaultText : LagatronColors.pingRed

        let suffix = prefs.showMsUnit ? " ms" : ""
        let sampleGreen = "\(max(1, prefs.greenThresholdMs / 2))\(suffix)"
        let sampleOrange = "\((prefs.greenThresholdMs + prefs.orangeThresholdMs) / 2)\(suffix)"
        let sampleRed = "\(prefs.orangeThresholdMs + 40)\(suffix)"

        let previewFontSize = min(CGFloat(prefs.fontSizeSp), 22.0)

        return CardContainer(theme: theme) {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Live Overlay Preview")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(theme.onSurface)
                    Text(String(format: "How the indicator looks (%@, %.1f sp)", locale: Self.posixLocale, prefs.appFont.title, prefs.fontSizeSp))
                        .font(.system(size: 12))
                        .foregroundColor(theme.onSurfaceVariant)
                }

                HStack {
                    Spacer()
                    PreviewBadgeItem(
                        mode: prefs.displayMode,
                        font: prefs.appFont,
                        isBold: prefs.isBold,
                        isItalic: prefs.isItalic,
                        hasShadow: prefs.hasTextShadow,
                        fontSizeSp: previewFontSize,
                        textColor: greenColor,
                        dotColor: LagatronColors.pingGreen,
                        sampleText: sampleGreen,
                        sublabel: "< \(prefs.greenThresholdMs)ms",
                        theme: theme
                    )
                    Spacer()
                    PreviewBadgeItem(
                        mode: prefs.displayMode,
                        font: prefs.appFont,
                        isBold: prefs.isBold,
                        isItalic: prefs.isItalic,
                        hasShadow: prefs.hasTextShadow,
                        fontSizeSp: previewFontSize,
                        textColor: orangeColor,
                        dotColor: LagatronColors.pingOrange,
                        sampleText: sampleOrange,
                        sublabel: "\(prefs.greenThresholdMs)-\(prefs.orangeThresholdMs)ms",
                        theme: theme
                    )
                    Spacer()
                    PreviewBadgeItem(
                        mode: prefs.displayMode,
                        font: prefs.appFont,
                        isBold: prefs.isBold,
                        isItalic: prefs.isItalic,
                        hasShadow: prefs.hasTextShadow,
                        fontSizeSp: previewFontSize,
                        textColor: redColor,
                        dotColor: LagatronColors.pingRed,
                        sampleText: sampleRed,
                        sublabel: "> \(prefs.orangeThresholdMs)ms",
                        theme: theme
                    )
                    Spacer()
                }
                .padding(.vertical, 14)
                .padding(.horizontal, 10)
                .background(theme.surfaceVariant)
                .cornerRadius(12)
                .overlay(
                    RoundedRectangle(cornerRadius: 12)
                        .stroke(theme.outline.opacity(0.5), lineWidth: 1)
                )
            }
        }
    }

    // MARK: - Floating HUD & Position Adjuster Card
    private var floatingOverlayPositionCard: some View {
        CardContainer(theme: theme) {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Draggable Floating HUD Overlay")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(theme.onSurface)
                        Text("Show an on-screen draggable badge in addition to the macOS Menu Bar item")
                            .font(.system(size: 12))
                            .foregroundColor(theme.onSurfaceVariant)
                    }
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { prefs.showFloatingOverlay },
                        set: { val in
                            prefs.showFloatingOverlay = val
                            FloatingOverlayController.shared.updateVisibilityAndContent(result: monitor.latestPing)
                        }
                    ))
                    .labelsHidden()
                    .toggleStyle(.switch)
                    .tint(theme.primary)
                }

                if prefs.showFloatingOverlay {
                    Divider()
                        .background(theme.outline.opacity(0.4))

                    Text("Screen Placement Presets")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(theme.onSurfaceVariant)

                    let screenW = Int(NSScreen.main?.frame.width ?? 1440)
                    let screenH = Int(NSScreen.main?.frame.height ?? 900)

                    HStack(spacing: 6) {
                        PresetPositionButton(title: "Top Right", theme: theme) {
                            updateFloatingPosition(x: max(40, screenW - 140), y: 36, saveAsManual: false)
                        }
                        PresetPositionButton(title: "Top Left", theme: theme) {
                            updateFloatingPosition(x: 30, y: 36, saveAsManual: false)
                        }
                        PresetPositionButton(title: "Top Center", theme: theme) {
                            updateFloatingPosition(x: screenW / 2 - 40, y: 36, saveAsManual: false)
                        }
                        PresetPositionButton(title: "Bottom Right", theme: theme) {
                            updateFloatingPosition(x: max(40, screenW - 140), y: max(40, screenH - 80), saveAsManual: false)
                        }
                    }

                    HStack(spacing: 14) {
                        // D-Pad Nudge Controls (5px per tap, hold to repeat)
                        VStack(spacing: 4) {
                            NudgeButton(icon: "chevron.up", uiState: uiState, theme: theme) {
                                updateFloatingPosition(x: prefs.overlayX, y: max(0, prefs.overlayY - 5), saveAsManual: true)
                            }
                            HStack(spacing: 6) {
                                NudgeButton(icon: "chevron.left", uiState: uiState, theme: theme) {
                                    updateFloatingPosition(x: max(0, prefs.overlayX - 5), y: prefs.overlayY, saveAsManual: true)
                                }
                                Image(systemName: "arrow.up.and.down.and.arrow.left.and.right")
                                    .font(.system(size: 14))
                                    .foregroundColor(theme.primary)
                                    .frame(width: 24, height: 24)
                                NudgeButton(icon: "chevron.right", uiState: uiState, theme: theme) {
                                    updateFloatingPosition(x: prefs.overlayX + 5, y: prefs.overlayY, saveAsManual: true)
                                }
                            }
                            NudgeButton(icon: "chevron.down", uiState: uiState, theme: theme) {
                                updateFloatingPosition(x: prefs.overlayX, y: prefs.overlayY + 5, saveAsManual: true)
                            }
                        }
                        .frame(width: 118)

                        // Editable Coordinates & Reset/Last Saved Card
                        VStack(spacing: 8) {
                            Text("Screen Coordinates (px)")
                                .font(.system(size: 11, weight: .bold))
                                .foregroundColor(theme.onSurfaceVariant)

                            HStack(spacing: 10) {
                                coordinateField(
                                    label: "X",
                                    text: $uiState.xInputText,
                                    onCommit: { commitCoordinateInputs() }
                                )
                                coordinateField(
                                    label: "Y",
                                    text: $uiState.yInputText,
                                    onCommit: { commitCoordinateInputs() }
                                )
                            }

                            HStack(spacing: 6) {
                                Button {
                                    updateFloatingPosition(x: max(40, screenW - 140), y: 36, saveAsManual: false)
                                } label: {
                                    HStack(spacing: 4) {
                                        Image(systemName: "arrow.counterclockwise")
                                            .font(.system(size: 10.5, weight: .bold))
                                        Text("Default")
                                    }
                                    .font(.system(size: 11.5, weight: .semibold))
                                    .foregroundColor(theme.onSurface)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 5)
                                    .background(theme.surface)
                                    .cornerRadius(6)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 6)
                                            .stroke(theme.outline, lineWidth: 1)
                                    )
                                }
                                .buttonStyle(.plain)

                                Button {
                                    updateFloatingPosition(
                                        x: prefs.lastSavedOverlayX,
                                        y: prefs.lastSavedOverlayY,
                                        saveAsManual: false
                                    )
                                } label: {
                                    HStack(spacing: 4) {
                                        Image(systemName: "pin.fill")
                                            .font(.system(size: 10, weight: .bold))
                                        Text("Last Saved")
                                    }
                                    .font(.system(size: 11.5, weight: .semibold))
                                    .foregroundColor(theme.primary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 5)
                                    .background(theme.surface)
                                    .cornerRadius(6)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 6)
                                            .stroke(theme.primary.opacity(0.45), lineWidth: 1)
                                    )
                                }
                                .buttonStyle(.plain)
                                .help("Restore last manually dragged or typed position (\(prefs.lastSavedOverlayX), \(prefs.lastSavedOverlayY))")
                            }
                        }
                        .padding(10)
                        .frame(maxWidth: .infinity)
                        .background(theme.surfaceVariant)
                        .cornerRadius(12)
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(theme.outline.opacity(0.5), lineWidth: 1)
                        )
                    }

                    Divider()
                        .background(theme.outline.opacity(0.4))

                    HStack {
                        HStack(spacing: 8) {
                            Image(systemName: prefs.lockOverlayPosition ? "lock.fill" : "lock.open")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundColor(prefs.lockOverlayPosition ? theme.primary : theme.onSurfaceVariant)
                                .frame(width: 20)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Lock HUD Position (Click-Through)")
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundColor(theme.onSurface)
                                Text("Pass clicks through the HUD to apps underneath (toggle anytime via Menu Bar ⌘L)")
                                    .font(.system(size: 11))
                                    .foregroundColor(theme.onSurfaceVariant)
                            }
                        }
                        Spacer()
                        Toggle("", isOn: Binding(
                            get: { prefs.lockOverlayPosition },
                            set: { locked in
                                prefs.lockOverlayPosition = locked
                                FloatingOverlayController.shared.updateMouseLock()
                            }
                        ))
                        .labelsHidden()
                        .toggleStyle(.switch)
                        .tint(theme.primary)
                    }
                }
            }
        }
    }

    private func coordinateField(label: String, text: Binding<String>, onCommit: @escaping () -> Void) -> some View {
        HStack(spacing: 5) {
            Text(label)
                .font(.system(size: 11, weight: .heavy))
                .foregroundColor(theme.primary)
            TextField("0", text: text)
                .textFieldStyle(.plain)
                .font(.system(size: 13.5, weight: .bold, design: .monospaced))
                .foregroundColor(theme.onSurface)
                .multilineTextAlignment(.trailing)
                .onSubmit {
                    onCommit()
                }
                .onChange(of: text.wrappedValue) { newVal in
                    let digitsOnly = newVal.filter { $0.isNumber }
                    if digitsOnly != newVal {
                        text.wrappedValue = digitsOnly
                        return
                    }
                    if let parsed = Int(digitsOnly), parsed >= 0, parsed <= 16000 {
                        if label == "X" && parsed != prefs.overlayX {
                            updateFloatingPosition(x: parsed, y: prefs.overlayY, saveAsManual: true)
                        } else if label == "Y" && parsed != prefs.overlayY {
                            updateFloatingPosition(x: prefs.overlayX, y: parsed, saveAsManual: true)
                        }
                    }
                }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 5)
        .frame(maxWidth: .infinity)
        .background(theme.surface)
        .cornerRadius(7)
        .overlay(
            RoundedRectangle(cornerRadius: 7)
                .stroke(theme.outline, lineWidth: 1)
        )
    }

    private func commitCoordinateInputs() {
        let newX = max(0, min(16000, Int(uiState.xInputText) ?? prefs.overlayX))
        let newY = max(0, min(16000, Int(uiState.yInputText) ?? prefs.overlayY))
        uiState.xInputText = "\(newX)"
        uiState.yInputText = "\(newY)"
        updateFloatingPosition(x: newX, y: newY, saveAsManual: true)
    }

    private func updateFloatingPosition(x: Int, y: Int, saveAsManual: Bool) {
        if saveAsManual {
            prefs.saveManualOverlayPosition(x: x, y: y)
        } else {
            prefs.overlayX = x
            prefs.overlayY = y
        }
        FloatingOverlayController.shared.applyPosition(x: x, y: y)
    }

    // MARK: - Block Floating HUD in Selected Apps Card
    private var blockedAppsCard: some View {
        let blockedSorted = Array(prefs.blockedBundleIds).sorted {
            MacAppScanner.resolveAppName(bundleId: $0).localizedCaseInsensitiveCompare(
                MacAppScanner.resolveAppName(bundleId: $1)
            ) == .orderedAscending
        }

        return CardContainer(theme: theme) {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Block Floating HUD in Apps")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(theme.onSurface)
                        Text("Auto-hide the on-screen Floating HUD when selected apps are frontmost")
                            .font(.system(size: 12))
                            .foregroundColor(theme.onSurfaceVariant)
                    }
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { prefs.blockAppsEnabled },
                        set: { enabled in
                            prefs.blockAppsEnabled = enabled
                            monitor.evaluateFrontmostApp()
                            FloatingOverlayController.shared.updateVisibilityAndContent(result: monitor.latestPing)
                        }
                    ))
                    .labelsHidden()
                    .toggleStyle(.switch)
                    .tint(theme.primary)
                }

                if prefs.blockAppsEnabled {
                    Divider()
                        .background(theme.outline.opacity(0.4))

                    HStack {
                        let count = blockedSorted.count
                        Text(count == 0 ? "No apps blocked yet" : "\(count) \(count == 1 ? "app" : "apps") blocked")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(theme.onSurfaceVariant)

                        Spacer()

                        Button {
                            openBlockedAppsPicker()
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: "square.grid.2x2")
                                    .font(.system(size: 11, weight: .bold))
                                Text("Choose Apps…")
                                    .font(.system(size: 12, weight: .bold))
                            }
                            .foregroundColor(.white)
                            .padding(.horizontal, 11)
                            .padding(.vertical, 6)
                            .background(theme.primary)
                            .cornerRadius(8)
                        }
                        .buttonStyle(.plain)
                    }

                    if !blockedSorted.isEmpty {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 125), spacing: 6)], spacing: 6) {
                            ForEach(blockedSorted, id: \.self) { bundleId in
                                let appName = MacAppScanner.resolveAppName(bundleId: bundleId)
                                HStack(spacing: 5) {
                                    Text(appName)
                                        .font(.system(size: 11.5, weight: .semibold))
                                        .foregroundColor(theme.onSurface)
                                        .lineLimit(1)
                                    Spacer(minLength: 2)
                                    Button {
                                        prefs.blockedBundleIds.remove(bundleId)
                                        monitor.evaluateFrontmostApp()
                                        FloatingOverlayController.shared.updateVisibilityAndContent(result: monitor.latestPing)
                                    } label: {
                                        Image(systemName: "xmark.circle.fill")
                                            .font(.system(size: 12))
                                            .foregroundColor(theme.onSurfaceVariant)
                                    }
                                    .buttonStyle(.plain)
                                    .help("Unblock \(appName)")
                                }
                                .padding(.horizontal, 8)
                                .padding(.vertical, 5)
                                .background(theme.surfaceVariant)
                                .cornerRadius(8)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 8)
                                        .stroke(theme.outline, lineWidth: 1)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private func openBlockedAppsPicker() {
        uiState.appSearchQuery = ""
        uiState.showBlockedOnly = false
        uiState.showBlockedAppsPicker = true
        guard uiState.installedApps.isEmpty && !uiState.isLoadingApps else { return }
        uiState.isLoadingApps = true
        Task.detached(priority: .userInitiated) {
            let scanned = MacAppScanner.loadInstalledApps()
            await MainActor.run {
                MainScreenUIState.shared.installedApps = scanned
                MainScreenUIState.shared.isLoadingApps = false
            }
        }
    }

    private var blockedAppsPickerView: some View {
        let query = uiState.appSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let filteredApps = uiState.installedApps.filter { app in
            let matchesFilter = !uiState.showBlockedOnly || prefs.blockedBundleIds.contains(app.bundleId)
            guard matchesFilter else { return false }
            guard !query.isEmpty else { return true }
            return app.name.localizedCaseInsensitiveContains(query) ||
                   app.bundleId.localizedCaseInsensitiveContains(query)
        }

        return VStack(spacing: 0) {
            VStack(spacing: 10) {
                // Search Bar
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(theme.onSurfaceVariant)
                    TextField("Search installed Mac apps or bundle ID…", text: $uiState.appSearchQuery)
                        .textFieldStyle(.plain)
                        .font(.system(size: 13))
                        .foregroundColor(theme.onSurface)
                    if !uiState.appSearchQuery.isEmpty {
                        Button {
                            uiState.appSearchQuery = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.system(size: 13))
                                .foregroundColor(theme.onSurfaceVariant)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(theme.surfaceVariant)
                .cornerRadius(9)
                .overlay(
                    RoundedRectangle(cornerRadius: 9)
                        .stroke(theme.outline, lineWidth: 1)
                )

                // Filter Chips & Clear All
                HStack(spacing: 8) {
                    ChipButton(
                        title: "All (\(uiState.installedApps.count))",
                        isSelected: !uiState.showBlockedOnly,
                        showCheckmark: false,
                        theme: theme
                    ) {
                        uiState.showBlockedOnly = false
                    }
                    .frame(width: 105)

                    ChipButton(
                        title: "Blocked (\(prefs.blockedBundleIds.count))",
                        isSelected: uiState.showBlockedOnly,
                        showCheckmark: false,
                        theme: theme
                    ) {
                        uiState.showBlockedOnly = true
                    }
                    .frame(width: 120)

                    Spacer()

                    if !prefs.blockedBundleIds.isEmpty {
                        Button {
                            prefs.blockedBundleIds.removeAll()
                            monitor.evaluateFrontmostApp()
                            FloatingOverlayController.shared.updateVisibilityAndContent(result: monitor.latestPing)
                        } label: {
                            Text("Clear All")
                                .font(.system(size: 11.5, weight: .bold))
                                .foregroundColor(LagatronColors.pingRed)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 5)
                                .background(LagatronColors.pingRed.opacity(0.12))
                                .cornerRadius(7)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(12)
            .background(theme.surface)
            .overlay(
                Rectangle()
                    .frame(height: 1)
                    .foregroundColor(theme.outline),
                alignment: .bottom
            )

            if uiState.isLoadingApps {
                VStack(spacing: 10) {
                    Spacer()
                    ProgressView()
                        .controlSize(.regular)
                    Text("Scanning installed macOS applications…")
                        .font(.system(size: 12.5, weight: .medium))
                        .foregroundColor(theme.onSurfaceVariant)
                    Spacer()
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if filteredApps.isEmpty {
                VStack(spacing: 8) {
                    Spacer()
                    Image(systemName: "app.dashed")
                        .font(.system(size: 28))
                        .foregroundColor(theme.onSurfaceVariant)
                    Text(uiState.showBlockedOnly ? "No blocked apps match your filter" : "No applications found")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(theme.onSurfaceVariant)
                    Spacer()
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView(.vertical, showsIndicators: true) {
                    LazyVStack(spacing: 6) {
                        ForEach(filteredApps) { app in
                            let isBlocked = prefs.blockedBundleIds.contains(app.bundleId)
                            HStack(spacing: 10) {
                                Image(nsImage: NSWorkspace.shared.icon(forFile: app.appPath))
                                    .resizable()
                                    .interpolation(.high)
                                    .frame(width: 30, height: 30)

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(app.name)
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundColor(theme.onSurface)
                                        .lineLimit(1)
                                    Text(app.bundleId)
                                        .font(.system(size: 10.5, design: .monospaced))
                                        .foregroundColor(theme.onSurfaceVariant)
                                        .lineLimit(1)
                                }

                                Spacer()

                                Toggle("", isOn: Binding(
                                    get: { isBlocked },
                                    set: { blocked in
                                        if blocked {
                                            prefs.blockedBundleIds.insert(app.bundleId)
                                        } else {
                                            prefs.blockedBundleIds.remove(app.bundleId)
                                        }
                                        monitor.evaluateFrontmostApp()
                                        FloatingOverlayController.shared.updateVisibilityAndContent(result: monitor.latestPing)
                                    }
                                ))
                                .labelsHidden()
                                .toggleStyle(.switch)
                                .tint(theme.primary)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(isBlocked ? theme.surfaceVariant : theme.surface)
                            .cornerRadius(10)
                            .overlay(
                                RoundedRectangle(cornerRadius: 10)
                                    .stroke(isBlocked ? theme.primary.opacity(0.6) : theme.outline.opacity(0.6), lineWidth: 1)
                            )
                        }
                    }
                    .padding(12)
                }
            }

            // Done Footer Bar
            VStack(spacing: 0) {
                Rectangle()
                    .frame(height: 1)
                    .foregroundColor(theme.outline)
                Button {
                    uiState.showBlockedAppsPicker = false
                } label: {
                    Text("Done (\(prefs.blockedBundleIds.count) Blocked)")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 40)
                        .background(theme.primary)
                        .cornerRadius(10)
                }
                .buttonStyle(.plain)
                .padding(12)
                .background(theme.surface)
            }
        }
    }

    // MARK: - 4-Way Theme Mode Selector Card
    private var themeModeSelectorCard: some View {
        CardContainer(theme: theme) {
            VStack(alignment: .leading, spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Appearance & Theme")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(theme.onSurface)
                    Text("Follow macOS appearance automatically or lock Dark, Dark OLED, or Light palette")
                        .font(.system(size: 12))
                        .foregroundColor(theme.onSurfaceVariant)
                }

                HStack(spacing: 8) {
                    ForEach(ThemeMode.allCases) { mode in
                        let isSelected = (prefs.themeMode == mode)
                        Button {
                            prefs.themeMode = mode
                        } label: {
                            VStack(spacing: 4) {
                                Image(systemName: mode.iconName)
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundColor(isSelected ? .white : theme.primary)
                                Text(mode.shortLabel)
                                    .font(.system(size: 12, weight: isSelected ? .bold : .semibold))
                                    .foregroundColor(isSelected ? .white : theme.onSurface)
                            }
                            .padding(.vertical, 8)
                            .frame(maxWidth: .infinity)
                            .background(isSelected ? theme.primary : theme.surfaceVariant)
                            .cornerRadius(9)
                            .overlay(
                                RoundedRectangle(cornerRadius: 9)
                                    .stroke(isSelected ? theme.primary : theme.outline, lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)
                        .help(mode.description)
                    }
                }
            }
        }
    }

    // MARK: - Start on Boot Card
    private var startOnBootCard: some View {
        CardContainer(theme: theme) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Start at Login")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(theme.onSurface)
                    Text("Automatically launch Lagatron in the macOS Menu Bar when you log in")
                        .font(.system(size: 12))
                        .foregroundColor(theme.onSurfaceVariant)
                }
                Spacer()
                Toggle("", isOn: $prefs.startOnBoot)
                    .labelsHidden()
                    .toggleStyle(.switch)
                    .tint(theme.primary)
            }
        }
    }

    // MARK: - Info Footer Card
    private var infoFooterCard: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "menubar.rectangle")
                .font(.system(size: 16))
                .foregroundColor(theme.primary)
                .padding(.top, 2)

            VStack(alignment: .leading, spacing: 2) {
                Text("macOS Menu Bar & Full-Screen HUD")
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundColor(theme.onSurface)
                Text("Lagatron displays your live ping directly in the macOS status bar. Enable the Draggable Floating HUD above if you also want an always-on-top overlay that stays visible over full-screen games and apps.")
                    .font(.system(size: 11.5))
                    .foregroundColor(theme.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer()
        }
        .padding(12)
        .background(theme.surfaceVariant.opacity(0.5))
        .cornerRadius(12)
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .stroke(theme.outline, lineWidth: 1)
        )
    }

    // MARK: - Bottom Action Bar
    private var bottomActionBar: some View {
        let isRunning = prefs.isServiceRunning
        let activeHost = prefs.getActiveHost()

        return VStack(spacing: 0) {
            Rectangle()
                .frame(height: 1)
                .foregroundColor(theme.outline)

            Button {
                monitor.toggle()
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: isRunning ? "stop.fill" : "play.fill")
                        .font(.system(size: 15, weight: .bold))
                    Text(isRunning ? "Stop Monitor" : "Start Monitor (\(activeHost))")
                        .font(.system(size: 15, weight: .bold))
                }
                .foregroundColor(.white)
                .frame(maxWidth: .infinity)
                .frame(height: 44)
                .background(isRunning ? LagatronColors.pingRed : theme.primary)
                .cornerRadius(12)
            }
            .buttonStyle(.plain)
            .padding(14)
            .background(theme.surface)
        }
    }

    // MARK: - About Screen (Full Page)
    private var aboutScrollView: some View {
        ScrollView(.vertical, showsIndicators: true) {
            VStack(alignment: .leading, spacing: 14) {
                // 1. HERO IDENTITY CARD
                aboutSectionGroup(header: "APPLICATION") {
                    HStack(spacing: 14) {
                        Image(nsImage: loadAppIcon())
                            .resizable()
                            .interpolation(.high)
                            .aspectRatio(contentMode: .fit)
                            .frame(width: 48, height: 48)
                            .cornerRadius(12)
                            .overlay(
                                RoundedRectangle(cornerRadius: 12)
                                    .stroke(theme.outline.opacity(0.8), lineWidth: 1)
                            )
                            .shadow(color: Color.black.opacity(0.15), radius: 3, x: 0, y: 1.5)

                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 6) {
                                Text("Lagatron")
                                    .font(.system(size: 16, weight: .black, design: .rounded))
                                    .foregroundColor(theme.onSurface)

                                Text("macOS")
                                    .font(.system(size: 10, weight: .black, design: .rounded))
                                    .foregroundColor(theme.primary)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(theme.primary.opacity(0.12))
                                    .cornerRadius(6)
                            }

                            Text("Real-Time Subprocess ICMP & TCP Network Latency HUD")
                                .font(.system(size: 11, weight: .medium))
                                .foregroundColor(theme.onSurfaceVariant)
                        }

                        Spacer()

                        VStack(alignment: .trailing, spacing: 3) {
                            Text(appVersionString)
                                .font(.system(size: 11, weight: .black, design: .monospaced))
                                .foregroundColor(theme.primary)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3.5)
                                .background(theme.primary.opacity(0.12))
                                .cornerRadius(7)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 7)
                                        .stroke(theme.primary.opacity(0.35), lineWidth: 1)
                                )

                            Text("Build \(appBuildString)")
                                .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                                .foregroundColor(theme.onSurfaceVariant)
                        }
                    }

                    aboutRowDivider

                    // Quick Diagnostic Status Bar
                    HStack(spacing: 12) {
                        let isRunning = prefs.isServiceRunning
                        let activeHost = prefs.getActiveHost()
                        HStack(spacing: 5) {
                            Circle()
                                .fill(isRunning ? LagatronColors.pingGreen : LagatronColors.pingRed)
                                .frame(width: 7, height: 7)
                            Text(isRunning ? "Engine Active (\(activeHost))" : "Engine Idle")
                                .font(.system(size: 10, weight: .bold))
                                .foregroundColor(isRunning ? LagatronColors.pingGreen : LagatronColors.pingRed)
                        }

                        Spacer()

                        HStack(spacing: 5) {
                            Image(systemName: "timer")
                                .font(.system(size: 10, weight: .bold))
                            Text(String(format: "Interval: %.1fs", locale: Self.posixLocale, Double(monitor.effectiveIntervalMs) / 1000.0))
                                .font(.system(size: 10, weight: .bold))
                        }
                        .foregroundColor(theme.onSurfaceVariant)

                        HStack(spacing: 5) {
                            Image(systemName: "cpu")
                                .font(.system(size: 10, weight: .bold))
                            Text("ICMP + TCP Auto")
                                .font(.system(size: 10, weight: .bold))
                        }
                        .foregroundColor(theme.onSurfaceVariant)
                    }
                    .padding(.top, 2)
                }

                // 2. ARCHITECTURE & TELEMETRY ENGINE
                aboutSectionGroup(header: "ZERO-OVERHEAD TELEMETRY") {
                    Text("Lagatron is an ultra-lightweight telemetry HUD and macOS status bar monitor engineered to provide continuous, real-time round-trip latency visibility for network engineers, competitive gamers, and remote professionals.")
                        .font(.system(size: 11.5))
                        .foregroundColor(theme.onSurface)
                        .lineSpacing(2.5)
                        .fixedSize(horizontal: false, vertical: true)

                    aboutRowDivider

                    VStack(alignment: .leading, spacing: 9) {
                        aboutFeatureRow(
                            icon: "bolt.fill",
                            iconColor: Color.yellow,
                            title: "Native Subprocess Streaming Engine",
                            description: "Pipes high-efficiency native /sbin/ping streams asynchronously with sub-millisecond precision and zero kernel extension requirements."
                        )

                        aboutFeatureRow(
                            icon: "menubar.rectangle",
                            iconColor: theme.primary,
                            title: "macOS Menu Bar HUD & Floating Overlay",
                            description: "Provides live glanceable latency in your macOS top menu bar, alongside an optional draggable HUD overlay that stays pinned above full-screen apps."
                        )

                        aboutFeatureRow(
                            icon: "gauge.with.needle.fill",
                            iconColor: LagatronColors.pingGreen,
                            title: "Adaptive Latency Thresholds",
                            description: "Dynamically shifts visual styling across optimal (<50ms green), moderate (50-100ms amber), and degraded (>100ms red) thresholds to surface jitter instantly."
                        )

                        aboutFeatureRow(
                            icon: "textformat",
                            iconColor: Color.purple,
                            title: "Dynamic Typography & Display Modes",
                            description: "Supports 4 distinct display formats (Raw RTT, Delta Jitter, Dual Metrics, Icon-Only) and custom Poppins typography with dark/light theme switching."
                        )

                        aboutFeatureRow(
                            icon: "battery.100.bolt",
                            iconColor: Color.green,
                            title: "Zero-Waste Power Management",
                            description: "Engineered for all-day battery efficiency on Apple Silicon with event-driven background thread synchronization and zero polling loops."
                        )

                        aboutFeatureRow(
                            icon: "arrow.triangle.2.circlepath",
                            iconColor: LagatronColors.pingOrange,
                            title: "Socket & TCP Fallback Mode",
                            description: "Seamlessly transitions between ICMP echo requests and TCP socket probes with instant target switching across Google, Cloudflare, Quad9, or Custom IPs."
                        )
                    }
                }

                // 3. RELEASE NOTES & WHAT'S NEW
                aboutSectionGroup(header: "RELEASE NOTES & WHAT'S NEW") {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Lagatron for macOS \(appVersionString)")
                                .font(.system(size: 12.5, weight: .bold))
                                .foregroundColor(theme.onSurface)
                            Text("Full Android v1.2.0 Feature & Battery Parity")
                                .font(.system(size: 10.5))
                                .foregroundColor(theme.onSurfaceVariant)
                        }

                        Spacer()

                        Text("Current Build")
                            .font(.system(size: 10, weight: .heavy))
                            .foregroundColor(LagatronColors.pingGreen)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(LagatronColors.pingGreen.opacity(0.12))
                            .cornerRadius(6)
                    }

                    aboutRowDivider

                    VStack(alignment: .leading, spacing: 8) {
                        whatsNewRow(
                            title: "New Dark OLED Pure Black Theme",
                            detail: "Added a 4th Dark OLED theme mode featuring pure #000000 black backgrounds and cards alongside System, Dark, and Light palettes."
                        )
                        whatsNewRow(
                            title: "Per-App Floating HUD Auto-Hide",
                            detail: "Choose installed macOS apps (video players, meetings, or games) to automatically hide the Floating HUD when focused."
                        )
                        whatsNewRow(
                            title: "Click-Through HUD Lock & Precision Coordinates",
                            detail: "Lock the Floating HUD for 100% mouse click-through, edit exact X/Y coordinates, hold D-pad buttons to repeat, or restore Last Saved placement."
                        )
                        whatsNewRow(
                            title: "4-Way Appearance & 8 to 50 sp Scaling",
                            detail: "Follow macOS System Default appearance automatically or lock Dark, Dark OLED, or Light themes, and scale Floating HUD typography up to 50 sp."
                        )
                        whatsNewRow(
                            title: "Automatic ICMP to TCP Switchover & Power Gating",
                            detail: "Seamlessly switches to non-blocking TCP probes after 3 blocked ICMP attempts with event-driven offline pause, display-sleep suspension, and Low Power Mode gating."
                        )
                    }
                }

                // 4. QUICK ACTIONS & LINKS
                aboutSectionGroup(header: "LINKS & RESOURCES") {
                    HStack(spacing: 8) {
                        aboutLinkButton(
                            title: "Full Changelog",
                            icon: "doc.text.magnifyingglass",
                            url: "https://github.com/medusko/Lagatron/blob/main/CHANGELOG.md"
                        )

                        aboutLinkButton(
                            title: "All Releases",
                            icon: "arrow.down.circle",
                            url: "https://github.com/medusko/Lagatron/releases"
                        )

                        aboutLinkButton(
                            title: "Source Code",
                            icon: "curlybraces",
                            url: "https://github.com/medusko/Lagatron"
                        )
                    }

                    aboutRowDivider

                    HStack(spacing: 8) {
                        aboutLinkButton(
                            title: "medusko.com ↗",
                            icon: "globe",
                            url: "https://medusko.com"
                        )
                        aboutLinkButton(
                            title: "Support ✉",
                            icon: "envelope.fill",
                            url: "mailto:support@medusko.com"
                        )
                        aboutLinkButton(
                            title: "@meduskodev ↗",
                            icon: "bubble.left.and.bubble.right.fill",
                            url: "https://twitter.com/meduskodev"
                        )
                    }
                }

                    HStack(spacing: 8) {
                        Button {
                            prefs.showAboutDialog = false
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "arrow.left")
                                    .font(.system(size: 11, weight: .bold))
                                Text("Back to Telemetry Monitor")
                                    .font(.system(size: 11, weight: .bold))
                            }
                            .foregroundColor(theme.primary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(theme.surfaceVariant)
                            .cornerRadius(8)
                            .overlay(
                                RoundedRectangle(cornerRadius: 8)
                                    .stroke(theme.outline, lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)

                        Spacer()

                        Button {
                            if let url = URL(string: "https://github.com/medusko/Lagatron/issues") {
                                NSWorkspace.shared.open(url)
                            }
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: "bubble.left.and.exclamationmark.bubble.right")
                                    .font(.system(size: 11, weight: .bold))
                                Text("Report Issue")
                                    .font(.system(size: 11, weight: .bold))
                            }
                            .foregroundColor(theme.onSurfaceVariant)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 7)
                            .background(theme.surfaceVariant)
                            .cornerRadius(8)
                            .overlay(
                                RoundedRectangle(cornerRadius: 8)
                                    .stroke(theme.outline, lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)
                    }

                // 5. FOOTER
                HStack {
                    Spacer()
                    Text("Designed & Engineered by Medusko • Lagatron \(appVersionString) (Build \(appBuildString))")
                        .font(.system(size: 9.5, weight: .medium))
                        .foregroundColor(theme.onSurfaceVariant.opacity(0.8))
                    Spacer()
                }
                .padding(.top, 4)
                .padding(.bottom, 6)
            }
            .padding(14)
        }
    }

    private func loadAppIcon() -> NSImage {
        if let img = NSApp.applicationIconImage {
            return img
        }
        return NSImage(systemSymbolName: "waveform.path.ecg", accessibilityDescription: nil) ?? NSImage()
    }

    private var aboutRowDivider: some View {
        Rectangle()
            .frame(height: 1)
            .foregroundColor(theme.outline.opacity(0.8))
    }

    private var contactSectionView: some View {
        VStack(alignment: .leading, spacing: 5) {
            contactRow(label: "Website:", text: "medusko.com", url: "https://medusko.com")
            contactRow(label: "Support:", text: "support@medusko.com", url: "mailto:support@medusko.com")
            contactRow(label: "Social:", text: "@meduskodev on Twitter", url: "https://twitter.com/meduskodev")
        }
        .padding(.vertical, 2)
    }

    @ViewBuilder
    private func contactRow(label: String, text: String, url: String) -> some View {
        HStack {
            Text(label)
                .font(.system(size: 11, weight: .semibold))
                .foregroundColor(theme.onSurfaceVariant)
                .frame(width: 60, alignment: .leading)
            if let linkUrl = URL(string: url) {
                Link(text, destination: linkUrl)
                    .font(.system(size: 11, weight: .bold))
                    .foregroundColor(theme.primary)
            }
        }
    }

    private func aboutSectionGroup<Content: View>(header: String? = nil, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if let header = header {
                Text(header)
                    .font(.system(size: 10.5, weight: .heavy))
                    .foregroundColor(theme.onSurfaceVariant)
                    .tracking(0.8)
                    .padding(.leading, 2)
            }
            VStack(alignment: .leading, spacing: 10) {
                content()
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.surface)
            .cornerRadius(12)
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .stroke(theme.outline, lineWidth: 1)
            )
        }
    }

    private func aboutFeatureRow(icon: String, iconColor: Color, title: String, description: String) -> some View {
        HStack(alignment: .top, spacing: 9) {
            Image(systemName: icon)
                .font(.system(size: 12, weight: .bold))
                .foregroundColor(iconColor)
                .frame(width: 18, height: 18)
                .padding(4)
                .background(iconColor.opacity(0.12))
                .cornerRadius(6)

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 11.5, weight: .bold))
                    .foregroundColor(theme.onSurface)
                Text(description)
                    .font(.system(size: 10.5))
                    .foregroundColor(theme.onSurfaceVariant)
                    .lineSpacing(1.5)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func whatsNewRow(title: String, detail: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(.system(size: 11, weight: .bold))
                .foregroundColor(theme.onSurface)
            Text(detail)
                .font(.system(size: 10))
                .foregroundColor(theme.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.vertical, 1)
    }

    private func aboutLinkButton(title: String, icon: String, url: String) -> some View {
        Button {
            if let targetUrl = URL(string: url) {
                NSWorkspace.shared.open(targetUrl)
            }
        } label: {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.system(size: 10.5, weight: .bold))
                Text(title)
                    .font(.system(size: 11, weight: .bold))
            }
            .foregroundColor(theme.primary)
            .padding(.horizontal, 9)
            .padding(.vertical, 6)
            .frame(maxWidth: .infinity)
            .background(theme.surfaceVariant)
            .cornerRadius(7)
            .overlay(
                RoundedRectangle(cornerRadius: 7)
                    .stroke(theme.outline, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Reusable Subcomponents

private struct CardContainer<Content: View>: View {
    let theme: ThemePalette
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.surface)
            .cornerRadius(16)
            .overlay(
                RoundedRectangle(cornerRadius: 16)
                    .stroke(theme.outline, lineWidth: 1)
            )
    }
}

private struct ChipButton: View {
    let title: String
    let isSelected: Bool
    var showCheckmark: Bool = false
    var customFont: Font? = nil
    let theme: ThemePalette
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                if isSelected && showCheckmark {
                    Image(systemName: "checkmark")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundColor(.white)
                }
                Text(title)
                    .font(customFont ?? .system(size: 12.5, weight: isSelected ? .bold : .regular))
                    .foregroundColor(isSelected ? .white : theme.onSurface)
                    .lineLimit(1)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .frame(maxWidth: .infinity)
            .background(isSelected ? theme.primary : theme.surfaceVariant)
            .cornerRadius(8)
            .overlay(
                RoundedRectangle(cornerRadius: 8)
                    .stroke(isSelected ? theme.primary : theme.outline, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}

private struct StyleToggleChip: View {
    let title: String
    let icon: String
    let isSelected: Bool
    let theme: ThemePalette
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .bold))
                Text(title)
                    .font(.system(size: 12, weight: isSelected ? .bold : .medium))
            }
            .foregroundColor(isSelected ? theme.primary : theme.onSurface)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .frame(maxWidth: .infinity)
            .background(isSelected ? theme.primary.opacity(0.2) : theme.surfaceVariant)
            .cornerRadius(8)
            .overlay(
                RoundedRectangle(cornerRadius: 8)
                    .stroke(isSelected ? theme.primary : theme.outline, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}

private struct StatItemView: View {
    let label: String
    let value: String
    let theme: ThemePalette

    var body: some View {
        VStack(spacing: 2) {
            Text(label)
                .font(.system(size: 10, weight: .bold))
                .foregroundColor(theme.onSurfaceVariant)
            Text(value)
                .font(.system(size: 13, weight: .heavy, design: .monospaced))
                .foregroundColor(theme.onSurface)
        }
    }
}

private struct PreviewBadgeItem: View {
    let mode: DisplayMode
    let font: AppFont
    let isBold: Bool
    let isItalic: Bool
    let hasShadow: Bool
    let fontSizeSp: CGFloat
    let textColor: Color
    let dotColor: Color
    let sampleText: String
    let sublabel: String
    let theme: ThemePalette

    var body: some View {
        let isMonochrome = (mode == .monochromeText)
        VStack(spacing: 6) {
            HStack(spacing: mode == .both ? 5 : 0) {
                if mode == .dotOnly || mode == .both {
                    Circle()
                        .fill(dotColor)
                        .frame(width: 9, height: 9)
                }
                if mode != .dotOnly {
                    Text(sampleText)
                        .font(font.swiftUIFont(size: fontSizeSp, isBold: isBold, isItalic: isItalic))
                        .foregroundColor(textColor)
                        .shadow(
                            color: hasShadow ? Color.black.opacity(0.85) : .clear,
                            radius: hasShadow ? 1.5 : 0,
                            x: hasShadow ? -1.5 : 0,
                            y: hasShadow ? 1.5 : 0
                        )
                }
            }
            .padding(.horizontal, isMonochrome ? 6 : 8)
            .padding(.vertical, 4)
            .background(
                Group {
                    if !isMonochrome {
                        RoundedRectangle(cornerRadius: 14)
                            .fill(Color(hex: 0x121212, alpha: 0.8))
                            .overlay(
                                RoundedRectangle(cornerRadius: 14)
                                    .stroke(Color.white.opacity(0.2), lineWidth: 1)
                            )
                    }
                }
            )

            Text(sublabel)
                .font(.system(size: 11))
                .foregroundColor(theme.onSurfaceVariant)
        }
    }
}

private struct PresetPositionButton: View {
    let title: String
    let theme: ThemePalette
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 11.5, weight: .medium))
                .foregroundColor(theme.onSurface)
                .padding(.horizontal, 8)
                .padding(.vertical, 5)
                .frame(maxWidth: .infinity)
                .background(theme.surfaceVariant)
                .cornerRadius(6)
                .overlay(
                    RoundedRectangle(cornerRadius: 6)
                        .stroke(theme.outline, lineWidth: 1)
                )
        }
        .buttonStyle(.plain)
    }
}

private struct ThresholdBadgeView: View {
    let color: Color
    let label: String
    let range: String
    let theme: ThemePalette

    var body: some View {
        HStack(spacing: 5) {
            Circle()
                .fill(color)
                .frame(width: 7, height: 7)
            VStack(alignment: .leading, spacing: 1) {
                Text(label)
                    .font(.system(size: 9, weight: .heavy))
                    .foregroundColor(color)
                Text(range)
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                    .foregroundColor(theme.onSurface)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 5)
        .frame(maxWidth: .infinity)
        .background(color.opacity(0.12))
        .cornerRadius(8)
        .overlay(
            RoundedRectangle(cornerRadius: 8)
                .stroke(color.opacity(0.4), lineWidth: 1)
        )
    }
}

private struct NudgeButton: View {
    let icon: String
    @ObservedObject var uiState: MainScreenUIState
    let theme: ThemePalette
    let action: () -> Void

    var body: some View {
        let isPressing = (uiState.activeNudgeIcon == icon)
        Image(systemName: icon)
            .font(.system(size: 13, weight: .bold))
            .foregroundColor(theme.onSurface)
            .frame(width: 36, height: 32)
            .background(isPressing ? theme.primary.opacity(0.22) : theme.surfaceVariant)
            .cornerRadius(8)
            .overlay(
                RoundedRectangle(cornerRadius: 8)
                    .stroke(isPressing ? theme.primary : theme.outline.opacity(0.6), lineWidth: 1)
            )
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        uiState.beginNudge(icon: icon, action: action)
                    }
                    .onEnded { _ in
                        uiState.endNudge(icon: icon)
                    }
            )
            .onDisappear {
                uiState.endNudge(icon: icon)
            }
    }
}

private struct PingGraphCanvas: View {
    let history: [PingPoint]
    let maxPing: Float
    let activeColor: Color
    let gridColor: Color

    var body: some View {
        Canvas { context, size in
            let width = size.width
            let height = size.height

            // Horizontal baseline grid lines
            for yFrac in [0.0, 0.5, 1.0] {
                var gridPath = Path()
                let y = height * yFrac
                gridPath.move(to: CGPoint(x: 0, y: y))
                gridPath.addLine(to: CGPoint(x: width, y: y))
                context.stroke(gridPath, with: .color(gridColor), lineWidth: 1)
            }

            let peakY = CGFloat(max(maxPing, 100.0) * 1.15)
            let stepX = history.count > 1 ? width / CGFloat(history.count - 1) : width

            var linePath = Path()
            var fillPath = Path()
            var firstPoint = true

            for (index, point) in history.enumerated() {
                let x = CGFloat(index) * stepX

                if point.isInterruption {
                    if !firstPoint {
                        fillPath.addLine(to: CGPoint(x: x - stepX, y: height))
                        fillPath.closeSubpath()
                    }

                    var dashLine = Path()
                    dashLine.move(to: CGPoint(x: x, y: 0))
                    dashLine.addLine(to: CGPoint(x: x, y: height))
                    context.stroke(
                        dashLine,
                        with: .color(LagatronColors.interruptGray),
                        style: StrokeStyle(lineWidth: 1.5, dash: [6, 4])
                    )

                    let pipRect = CGRect(x: x - 3, y: 1, width: 6, height: 6)
                    context.fill(Path(ellipseIn: pipRect), with: .color(LagatronColors.interruptGray))

                    firstPoint = true
                } else {
                    let pingVal = CGFloat(point.latencyMs)
                    let safeVal = pingVal < 0 ? peakY : pingVal
                    let normalized = (safeVal / peakY) * height
                    let clamped = min(max(normalized, 4.0), height - 4.0)
                    let y = height - clamped

                    if firstPoint {
                        linePath.move(to: CGPoint(x: x, y: y))
                        fillPath.move(to: CGPoint(x: x, y: height))
                        fillPath.addLine(to: CGPoint(x: x, y: y))
                        firstPoint = false
                    } else {
                        linePath.addLine(to: CGPoint(x: x, y: y))
                        fillPath.addLine(to: CGPoint(x: x, y: y))
                    }
                }
            }

            if !firstPoint {
                let lastX = CGFloat(history.count - 1) * stepX
                fillPath.addLine(to: CGPoint(x: lastX, y: height))
                fillPath.closeSubpath()
            }

            context.fill(
                fillPath,
                with: .linearGradient(
                    Gradient(colors: [activeColor.opacity(0.35), .clear]),
                    startPoint: CGPoint(x: 0, y: 0),
                    endPoint: CGPoint(x: 0, y: height)
                )
            )

            context.stroke(
                linePath,
                with: .color(activeColor),
                style: StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round)
            )

            if let lastPoint = history.last, !lastPoint.isInterruption {
                let lastVal = CGFloat(lastPoint.latencyMs)
                let lastSafe = lastVal < 0 ? peakY : lastVal
                let lastX = CGFloat(history.count - 1) * stepX
                let clamped = min(max((lastSafe / peakY) * height, 4.0), height - 4.0)
                let lastY = height - clamped

                let outerRect = CGRect(x: lastX - 6, y: lastY - 6, width: 12, height: 12)
                let innerRect = CGRect(x: lastX - 3, y: lastY - 3, width: 6, height: 6)
                context.fill(Path(ellipseIn: outerRect), with: .color(activeColor.opacity(0.3)))
                context.fill(Path(ellipseIn: innerRect), with: .color(activeColor))
            }
        }
    }
}
