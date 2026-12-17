# PocketAntigravity

**English** | [简体中文](README.zh-CN.md)

An unofficial pure-native Android client for Antigravity Remote Control, built with Jetpack Compose.

No embedded mobile WebView and no extra desktop plugin or third-party proxy required. PocketAntigravity connects directly to your Antigravity desktop instances using Google account authentication and the official Remote Control protocol stack (Boq HTTP/2 RPC + Connect-RPC binary Protobuf + WebRTC `mesh-dc` DataChannel), delivering native remote conversations, live step monitoring, code diff review, artifact preview/download, and command approvals on Android.

---

## Table of Contents

- [Features](#features)
- [Repository Structure](#repository-structure)
- [Protocol & Architecture Overview](#protocol--architecture-overview)
- [Build & Local Setup](#build--local-setup)
- [Repository Ignore Policy](#repository-ignore-policy)
- [Copyright](#copyright)
- [License](#license)
- [Disclaimer](#disclaimer)

---

## Features

- **Native Google Account Auth & Multi-Account Switching**
  - Reads device-signed-in Google accounts via Android `AccountManager` / Google Play Services (`GoogleAuthUtil`). When GMS direct token acquisition is deferred due to app signing restrictions, automatically launches Chrome Custom Tabs with the selected account as `login_hint` for OAuth 2.0 + PKCE loopback login and persistent `refresh_token` renewal.
  - Supports importing external `ya29...` Bearer Tokens, Refresh JSON, or 1P Cookies (`SAPISIDHASH`), storing multiple saved accounts, and auto-switching based on pairing links or host-bound email hints.
- **Official Link Parsing & Dual P2P / HTTP/2 Relay Transport**
  - Auto-discovers online desktop instances under the active account (`ListInstances`), and supports pasting or scanning official links (`https://antigravity.google.com/r/<instanceId>`, `accounts.google.com/AccountChooser` redirects, and bare instance UUIDs).
  - Negotiates a direct WebRTC P2P DataChannel (`"mesh-dc"` with ECDSA P-256 DTLS fingerprint binding, message chunk reassembly, and `x-cancel-request` cancellation), seamlessly falling back to Boq HTTP/2 `ProxyCommand` / `StreamProxyCommand` relay when behind strict NAT or when P2P preference is disabled in settings.
- **Pure-Native Compose Workspace & Dispatch Controls**
  - **Rich Rendering & Collapsible Process**: Native Markdown renderer (tables, copyable/wrappable code blocks, callouts, math blocks, and clickable local file links). Collapses thinking processes, execution steps, and task stages by default (toggleable in Settings).
  - **Queue / Steer & Attachments**: Supports Queue and Steer dispatch modes while tasks run, durable offline outbox reconciliation/retry, `@` workspace file search, `/` live slash commands, automatic local image compression, and text/file attachments.
  - **Right Tools Drawer & Quota Tracking**: Houses turn code diffs (stage, unstage, discard, commit/push via Git RPCs), artifact list preview and download (`Download/PocketAntigravity`), shared 5-hour and weekly quota pools for Gemini and Claude/Codex with reset countdowns, and redacted connection diagnostic log export.
  - **Model Families & Orchestrator Tuning**: Grouped model and thinking-level selector plus fine-grained Orchestrator/Planner configuration (executor model, Agent vs. Read-Only Plan mode, autonomous execution, AI Credits toggle, and response language).
- **Foreground Keep-Alive, Notification Actions & Bilingual UI**
  - `AgyKeepAliveService` holds `PARTIAL_WAKE_LOCK` and `WifiLock` alongside `ConnectivityManager.NetworkCallback` and foreground-resume recovery. Risk-tiered approval notifications support one-tap Allow/Deny directly from Android notifications.
  - Home dashboard aggregates cross-conversation waiting approvals with batch approval support, plus live runtime language switching (`Follow System` / `简体中文` / `English`) and persistent connection/dispatch/alert preferences.

---

## Repository Structure

```text
PocketAntigravity/
├── .gitignore                        # Tracks source code, Gradle build scripts, README.md & README.zh-CN.md only
├── LICENSE                           # MIT License
├── README.md                         # English documentation (default)
├── README.zh-CN.md                   # Simplified Chinese documentation (简体中文说明)
└── android-app/                      # Core project: pure-native Android client (Jetpack Compose)
    ├── build.gradle / settings.gradle / gradle.properties
    ├── gradlew / gradlew.bat / gradle/wrapper/
    └── app/
        ├── build.gradle              # compileSdk 33 / minSdk 26 / targetSdk 33 (applicationId kept as com.agyclient.app)
        └── src/
            ├── main/
            │   ├── AndroidManifest.xml
            │   ├── res/              # App icons, network config, and string resources
            │   └── java/com/agyclient/app/   # Package kept as com.agyclient.app for in-place upgrade compatibility
            │       ├── auth/         # Device GMS and OAuth PKCE multi-account auth
            │       ├── crypto/       # ECDSA P-256 Mesh channel-binding signatures
            │       ├── data/         # Models, host/snippet persistence, and durable outbox
            │       ├── diag/         # Redacted diagnostics log store and artifact downloader
            │       ├── i18n/         # Runtime EN / zh-CN strings and app settings
            │       ├── proto/        # Connect-RPC wire codecs and Antigravity protocol decoders
            │       ├── protocol/     # Disconnect recovery, instance matching, and approval risk classifier
            │       ├── remote/       # Boq HTTP/2, DirectCloud, and WebRTC Mesh transport clients
            │       ├── service/      # Foreground keep-alive service and notification action receivers
            │       └── ui/           # HomeScreen / WorkspaceScreen / SettingsScreen / ViewModel
            └── test/                 # JUnit 4 unit tests (codecs, auth URLs, grouping, i18n, outbox)
```

---

## Protocol & Architecture Overview

1. **Auth & Discovery**: Acquires credentials from device Google Play Services, browser OAuth PKCE, or imported Bearer/Cookie tokens, then queries `ListInstances` or extracts `instanceUuid` and account hints from Remote Control URLs.
2. **Dual-Transport RPC Layer**: `AntigravityRpcClient` orchestrates unified RPC calls over `MeshWebRtcClient` P2P data channels in the background while keeping `BoqApiClient` / `DirectCloudClient` HTTP/2 streams ready for instant fallback on network transitions or sleep wakeups.
3. **Wire Decoding & Timeline Projection**: `WireCodec` and `AntigravityProto` decode streaming state updates, terminal output, diffs, and artifact payloads; `TimelineProjector` folds intermediate steps, absorbed thinking text, and approval gates into the Compose timeline.

---

## Build & Local Setup

### Prerequisites

- **JDK**: Java 11 or newer
- **Android SDK**: `compileSdk 33`, `minSdk 26`, `targetSdk 33` (Gradle Wrapper `7.6.4`, AGP `7.4.2`, Kotlin `1.8.22`)
- **IDE / CLI**: Android Studio or Gradle Wrapper (`gradlew` / `gradlew.bat`)
- **Note**: Machine-specific `local.properties` is excluded from Git. Before running CLI builds, create `android-app/local.properties` with `sdk.dir=<path-to-android-sdk>` (or export `ANDROID_HOME`).

### Optional Configuration: OAuth 2.0 Client Credentials (`local.properties` / Environment Variables)

To keep the public repository free of hardcoded Google OAuth client literals, `AGY_OAUTH_CLIENT_ID` and `AGY_OAUTH_CLIENT_SECRET` are injected into `BuildConfig` at build time from `android-app/local.properties`, Gradle `-P` properties, or environment variables:

```properties
sdk.dir=<path-to-android-sdk>
AGY_OAUTH_CLIENT_ID=<your-oauth-client-id>
AGY_OAUTH_CLIENT_SECRET=<your-oauth-client-secret>
```

**Feature Matrix When Unconfigured (`""`)**:

- **Works Normally**:
  - Pasting official share links (`/r/<instanceId>`, `AccountChooser` redirects, bare UUIDs), QR scanning, and saving/managing host entries.
  - Signing in by manually importing a `ya29...` OAuth Bearer Token or `SAPISID=...` Google Cookie via the top-right key icon; all instance discovery, WebRTC / HTTP/2 messaging, diffs, artifacts, and approvals work as usual.
  - Device GMS direct token lookup (`GoogleAuthUtil.getToken`) does not read these two properties (it verifies the APK package name and signing certificate SHA-1 against Google Play Services).
- **Requires Configuration**:
  - One-tap browser Chrome Custom Tabs OAuth 2.0 + PKCE loopback sign-in (`signInWithCustomTabsOAuth`).
  - Automatic background `refresh_token` renewal once the access token expires.
  - Automatic PKCE fallback when GMS declines an unregistered signing key (the app surfaces a clear message directing you to configure `local.properties` or import a Token/Cookie manually).

### Build, Test & Lint Commands

**Windows (PowerShell)**:

```powershell
$env:JAVA_HOME = "<path-to-jdk>"
$env:ANDROID_HOME = "<path-to-android-sdk>"
cd android-app
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --no-daemon
```

**macOS / Linux**:

```bash
export JAVA_HOME="<path-to-jdk>"
export ANDROID_HOME="<path-to-android-sdk>"
cd android-app
./gradlew testDebugUnitTest assembleDebug lintDebug --no-daemon
```

Debug APKs are built to `android-app/app/build/outputs/apk/debug/app-debug.apk` (ignored by `.gitignore` and never tracked by Git).

---

## Repository Ignore Policy

The root [`.gitignore`](.gitignore) restricts tracked repository contents strictly to source code, build scripts, `LICENSE`, and root documentation:

- **Documentation**: Ignores all `*.md`, `*.txt`, `*.pdf`, `*.doc`, `*.docx`, `docs/`, etc., allowing only root `README.md` (`!/README.md`) and `README.zh-CN.md` (`!/README.zh-CN.md`).
- **Build Artifacts**: Ignores `.gradle/`, `**/build/`, `*.apk`, `*.aab`, `*.dex`, `*.class`, `*.so`, `*.aar`, `*.jar` (except `!/android-app/gradle/wrapper/gradle-wrapper.jar` needed for `./gradlew`), and package cache directories.
- **Local Configs, Secrets & Logs**: Ignores `local.properties`, `*.jks`, `*.keystore`, `google-services.json`, `.env*`, `*.log`, `hs_err_pid*`, `replay_pid*`, `.idea/`, `*.iml`, and `.vscode/`.

---

## Copyright

Copyright (c) 2026 RichmondDuke (`https://github.com/RichmondDuke/PocketAntigravity`). All rights reserved.

All original source code and resources in this repository belong to the copyright holder above and are licensed under the MIT License in [LICENSE](LICENSE). Third-party open-source dependencies (OkHttp, AndroidX Jetpack Compose, WebRTC Android SDK, ZXing, Google Play Services Auth, etc.) remain governed by their respective upstream licenses.

---

## License

This project is released under the **MIT License** — see [LICENSE](LICENSE) for details:

```text
MIT License

Copyright (c) 2026 RichmondDuke

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## Disclaimer

1. **Unofficial Client Notice**: `PocketAntigravity` is an independent third-party open-source client (previously `AgyClient`, retaining internal package `com.agyclient.app` for compatibility) and is not affiliated with, endorsed by, sponsored by, or connected to Google LLC or the Antigravity team. `Google`, `Android`, `Google Play`, `Antigravity`, and related marks remain the trademarks of their respective owners.
2. **Protocol Compatibility & AS-IS Warranty**: This software was developed against observed remote protocol behavior and is provided strictly "AS IS", without warranty of any kind, express or implied, including merchantability, fitness for a particular purpose, or ongoing compatibility with future server/desktop updates.
3. **Credential Storage & Remote Execution Risk**: Credentials you authorize or import remain stored locally on your device and are never transmitted to third-party servers. Because the app can relay prompts, file approvals, terminal commands, and Git actions to your desktop session, protect device access carefully and review every command or permission prompt before approving. You assume full responsibility for all outcomes resulting from its use.
4. **Authorized & Lawful Use**: Intended solely for personal remote development workflows on accounts and host machines you own or are explicitly authorized to control, in compliance with applicable laws and platform terms of service.
