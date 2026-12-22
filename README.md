# Lagatron

**Lagatron** is an ultra-lightweight, real-time network latency monitor for **Android** and **macOS** that displays live ping telemetry directly in your **status bar / menu bar** or as an always-on-top **draggable floating HUD overlay**, built with the Medusko Pure Black OLED, Dark Obsidian, and Warm Linen design system shared by [Keyboardy](https://github.com/medusko/Keyboardy), [HotBoi](https://github.com/medusko/HotBoi), and [Hallstat](https://github.com/medusko/Hallstat).

## Live Links

- **Releases:** [github.com/medusko/Lagatron/releases](https://github.com/medusko/Lagatron/releases)
- **Latest Release (`v1.2.0`):** [github.com/medusko/Lagatron/releases/tag/v1.2.0](https://github.com/medusko/Lagatron/releases/tag/v1.2.0)
- **Homebrew Cask (macOS):** `brew install --cask medusko/tap/lagatron`
- **Changelog:** [CHANGELOG.md](CHANGELOG.md)
- **Privacy Policy:** [medusko.github.io/privacy/#lagatron](https://medusko.github.io/privacy/#lagatron)

## Screenshots

| Dashboard (Stopped) | Live Latency Graph & HUD | Typography & Thresholds | Position & Orientation | Floating HUD Overlay |
| :---: | :---: | :---: | :---: | :---: |
| <img src="store_assets/screenshots/Screenshot_20261104-231839.png" width="170" alt="Lagatron Dashboard" /> | <img src="store_assets/screenshots/Screenshot_20261104-231850.png" width="170" alt="Lagatron Live Latency Graph and Active HUD" /> | <img src="store_assets/screenshots/Screenshot_20261104-231907.png" width="170" alt="Lagatron Typography and Latency Color Thresholds" /> | <img src="store_assets/screenshots/Screenshot_20261104-231912.png" width="170" alt="Lagatron Overlay Position and Orientation Controls" /> | <img src="store_assets/screenshots/Screenshot_20261104-231945.png" width="170" alt="Lagatron Floating HUD Overlay" /> |

## Google Play Closed Testing (Join the Android Beta)

> [!NOTE]
> **v1.2.0** is now live for **macOS** and direct **GitHub Releases**, while the **Google Play** Android track is running a **14-day Closed Testing** window prior to public Play Store rollout. Join below to get `v1.2.0` via Google Play.

- **Google Group (Required First):** https://groups.google.com/g/medusko-app-testers
- **Web Opt-In Link (Become a tester):** https://play.google.com/apps/testing/com.medusko.lagatron
- **Android Play Store Link (Download / Update):** https://play.google.com/store/apps/details?id=com.medusko.lagatron

### Tester Instructions (14-Day Window)

1. Join the **Medusko App Testers** Google Group above using your Google Play account.
2. Open the **Web Opt-In Link** and click **"Become a tester"**.
3. Install or update to **Lagatron v1.2.0** from the **Android Play Store Link** and keep it installed for at least **14 days**.
4. Open the app across multiple days to try core features: start the floating ping HUD, switch DNS presets or enter a custom host, toggle **Lock Overlay Position**, **Theme Mode**, and **Display Mode**, and test **Block Overlay in Apps**.
5. Leave **private beta feedback** on the Google Play listing sharing how it performs on your device. Drop a screenshot in the group and we will test your app in return.

## Downloads & Installation

### Install via Homebrew (macOS)

The fastest way to install and keep Lagatron updated on macOS:

```bash
brew install --cask medusko/tap/lagatron
```

*Or add the tap first:*
```bash
brew tap medusko/tap
brew install --cask lagatron
```

### Pre-built Binaries (GitHub Releases)

Grab the latest pre-built binaries from the [GitHub Releases page](https://github.com/medusko/Lagatron/releases):

| Platform | Download | Requirements | Size |
| :--- | :--- | :--- | :--- |
| **Android** | [`Lagatron-v1.2.0.apk`](https://github.com/medusko/Lagatron/releases/download/v1.2.0/Lagatron-v1.2.0.apk) | Android 8.0+ (API 26 to Android 16+) | **3.1 MB** |
| **macOS (DMG)** | [`Lagatron-macOS-v1.2.0.dmg`](https://github.com/medusko/Lagatron/releases/download/v1.2.0/Lagatron-macOS-v1.2.0.dmg) | macOS 13.0+ (Ventura / Sonoma / Sequoia+) | **2.5 MB** |
| **macOS (ZIP)** | [`Lagatron-macOS-v1.2.0.zip`](https://github.com/medusko/Lagatron/releases/download/v1.2.0/Lagatron-macOS-v1.2.0.zip) | macOS 13.0+ (`Lagatron.app` bundle) | **2.1 MB** |

## Features (Android & macOS Parity)

- **Ultra-Low Battery & CPU Overhead**:
  - **Streaming Subprocess Engine**: Replaced per-second subprocess spawning with long-running streaming ping sessions, cutting background CPU usage by >95%.
  - **Screen & Sleep Aware**: Automatically suspends probing during macOS system sleep and Android screen-off / lock-screen / offline states, and stretches intervals in Android Battery Saver.
  - **Lean `:overlay` Process**: Isolated 24.5 MB Android overlay service process with zero WebView/Compose background retention.
  - **Per-App Overlay Blocklist & Touch Lock**: Auto-hide the overlay in selected apps (e.g., Netflix, YouTube) and enable **Lock Overlay Position** (`FLAG_NOT_TOUCHABLE`) so touches pass straight through during games.
  - **Differential UI Rendering**: View hierarchy and typography caching avoids layout invalidations on every tick.
  - **R8 Optimized**: 92% smaller APK size and faster startup.
- **Preset & Custom Ping Targets**:
  - Built-in public DNS presets: **Google DNS** (`8.8.8.8`), **Cloudflare DNS** (`1.1.1.1`), and **Quad9 DNS** (`9.9.9.9`).
  - **Custom Host**: Enter any IP address or domain name (e.g., `192.168.1.1`, `github.com`).
- **4 Customizable Display Modes**:
  - **Dot Only**: Minimalist colored status indicator dot.
  - **Latency (ms)**: Numeric latency reading colored by status threshold.
  - **Dot & Latency**: Colored status dot alongside the numeric latency reading.
  - **White Text Only**: Clean, borderless monochrome white text without a pill container or color coding.
- **Typography & Unit Controls**:
  - **5 Typefaces**: `Poppins` (bundled), `Roboto`, `Monospace`, `Condensed`, and `Serif`.
  - **Styling Toggles**: `Bold`, `Italics`, `Shadow (1px)`, and a **`Show "ms"`** toggle to show or hide the `ms` unit suffix for an ultra-compact readout.
  - **Font Size Scaler**: Adjustable from `9.0 sp` to `18.0 sp` with a live 3-stage overlay preview.
- **Customizable G / Y / R Latency Thresholds**:
  - **Quick Presets**:
    - **Default**: Green `< 10 ms`, Yellow `10-100 ms`, Red `> 100 ms`
    - **Gaming**: Green `< 30 ms`, Yellow `30-80 ms`, Red `> 80 ms`
    - **Relaxed**: Green `< 50 ms`, Yellow `50-150 ms`, Red `> 150 ms`
  - **Custom Cutoff Sliders**: Independently tune your exact Green (`5-150 ms`) and Yellow/Orange (`15-300 ms`) millisecond cutoffs.
- **Live Rolling Latency Graph**:
  - Plots the last 50 ping samples with incrementally computed `MIN`, `AVG`, `MAX`, and `SAMPLES` statistics, dynamic R/Y/G line and gradient coloring, and dashed interruption markers when targets change or monitoring restarts.
- **ICMP Ping with Automatic TCP Fallback**:
  - Native system ICMP `ping` with port affinity and DNS caching, automatically falling back to TCP handshake latency measurement (`53`, `443`, `80`) on networks that block ICMP packets.
- **Adaptive Themes & Auto-Start**:
  - Switch between **System Default**, **Dark Mode** (`#101216`), **Dark OLED Mode** (`#000000` pure black), and **Warm Cream Light Mode** (`#F6F1E8`).
  - **Start on Boot** (Android) / **Start at Login** (macOS).

## macOS Menu Bar & HUD Edition (`macos/`)

Built natively with **Swift, SwiftUI, and AppKit** for ultra-low memory and CPU overhead:
- **Native macOS Menu Bar Item (`NSStatusItem`)**: Displays your live ping directly in the macOS system status bar using your chosen display mode, font family, size, shadow, and G/Y/R color thresholds.
  - **Left-click** the menu bar item to open the Lagatron dashboard popover.
  - **Right-click** the menu bar item for quick actions (`Start/Stop Monitor`, `Show/Hide On-Screen Floating HUD`, `Open Settings`, `Quit`).
- **Optional Draggable Floating HUD (`NSPanel`)**: Enable an always-on-top, non-activating floating pill (`NSWindow.Level.statusBar` + `.fullScreenAuxiliary`) that stays visible even over full-screen games and apps. Drag it anywhere on screen or fine-tune its coordinates with the D-Pad nudger and placement presets.

### Installing & Building on macOS

#### Option 1: Homebrew (Recommended)
```bash
brew install --cask medusko/tap/lagatron
```

#### Option 2: Pre-built DMG / ZIP
Download `Lagatron-macOS-v1.2.0.dmg` from [GitHub Releases](https://github.com/medusko/Lagatron/releases), mount the DMG, and drag `Lagatron.app` into `/Applications`.

#### Option 3: Build from Source
```bash
./macos/build-app.sh
cp -R macos/build/Lagatron.app /Applications/
open /Applications/Lagatron.app
```

## Android Edition (`app/`)

Built with **100% Kotlin & Jetpack Compose**:
- **Status Bar & Cutout Overlay**: Supports dragging directly over the Android status bar and camera cutout areas (`FLAG_LAYOUT_NO_LIMITS`, `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`).
- **Dual Orientation Memory**: Remembers independent `(X, Y)` screen coordinates for **Portrait** and **Landscape** orientations and automatically snaps when you rotate your device.
- **Persistent Notification**: Throttled foreground service (`FOREGROUND_SERVICE_SPECIAL_USE`, Android 14/15 compliant) with live latency readout and a 1-tap **Stop** action.

### Building & Installing on Android
```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Contact

- **Website:** [medusko.com](https://medusko.com)
- **Support:** [support@medusko.com](mailto:support@medusko.com)
- **Privacy:** [privacy@medusko.com](mailto:privacy@medusko.com)
- **Social:** [@meduskodev](https://twitter.com/meduskodev)
