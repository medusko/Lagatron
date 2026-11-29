# Lagatron — Agent & Release Engineering Rules

## 1. Mandatory Google Play `.aab` Output Folder
- Whenever building a release or Google Play Store update (`./gradlew bundleRelease`), you **MUST always** copy the signed Android App Bundle (`app/build/outputs/bundle/release/app-release.aab`) into:
  ```text
  /Users/lappy/Github/Medusko Assets /Medusko-AAB-Releases/Lagatron-v<VERSION>-release.aab
  ```
  *(Note the trailing space in `Medusko Assets `.)*
- **Never** commit `.aab` or `.apk` binaries to git, and **never** upload `.aab` bundles to public GitHub Releases. Public GitHub Releases only attach `.apk`, `.dmg`, and `.zip` artifacts.
- **Always embed & archive native debug symbols**: Keep `ndk { debugSymbolLevel = "FULL" }` enabled in `app/build.gradle.kts` (with Android NDK installed) so every `.aab` automatically embeds `BUNDLE-METADATA/com.android.tools.build.debugsymbols/` and produces zero Play Console symbol warnings.
- Always increment `versionCode` in `app/build.gradle.kts` before building a new Play Store `.aab`.

## 2. Branching & Semantic Versioning Policy (Medusko Parity: HotBoi & Keyboardy)
- **Active Release Development Branch**: `production` (merged into `main` when cutting a public release).
- **Semantic Versioning (`MAJOR.MINOR.PATCH` — starting at `1.1.0`)**:
  - **Small updates / bug fixes (`#.#.X`, baseline `#.#.0`)**: Increment the 3rd (patch) number (e.g. `1.1.0` → `1.1.1`).
  - **Bigger bug fixes or new features (`#.X.0` / `#.1.#` tier)**: Increment the 2nd (minor) number and reset patch to `0` (e.g. `1.0.x` → `1.1.0`, `1.1.x` → `1.2.0`).
  - **Major app updates (`X.0.0` / `1.#.#` tier)**: Increment the 1st (major) number and reset minor/patch to `0` (e.g. `1.x.x` → `2.0.0`).
