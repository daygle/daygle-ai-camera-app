# Daygle AI Camera - Android Application

[![Android CI](https://github.com/daygle/daygle-ai-camera-app/actions/workflows/ci.yml/badge.svg)](https://github.com/daygle/daygle-ai-camera-app/actions/workflows/ci.yml)
[![CodeQL](https://github.com/daygle/daygle-ai-camera-app/actions/workflows/codeql.yml/badge.svg)](https://github.com/daygle/daygle-ai-camera-app/actions/workflows/codeql.yml)

A modern, native Android client for your self-hosted [Daygle AI Camera](https://github.com/daygle/daygle-ai-camera) server. View live feeds, browse detection events, and play back recordings with high-performance native tools.

The app is first of all a **viewer**: a fluid, mobile-first way to monitor your home or business. Administrators can also change alert recipients and AI Verify, apply AI Insights, download, update and delete the server's AI models, choose the detection model each camera runs, and edit camera zones, camera sounds, camera profiles and common server settings from it; cameras are added, and behaviour rules such as line crossing set up, in your server's web dashboard.

---

## 📖 Table of Contents
- [Features](#features)
- [How it Connects](#how-it-connects)
- [Push Alerts (ntfy)](#push-alerts)
- [Advanced Connectivity](#advanced-connectivity)
- [Requirements & Building](#requirements--building)
- [Tech Stack](#tech-stack)
- [Project Layout](#project-layout)

---

## ✨ Features

- **Seamless Connection** - Connect to your server over HTTPS, on your network or the internet (debug builds also accept plain `http://` LAN addresses). Verified on sign-in and remembered between sessions.
- **Cameras Dashboard** - Clean grid view of all configured cameras with live snapshot thumbnails and real-time status.
- **Immersive Live View** - Tap any camera for a full-screen, landscape feed with pinch-to-zoom (up to 5x) and fluid panning.
- **Deep Event Log** - Opens on today, as Recordings and Snapshots do; pick another time period to go further back. Search and filter by keyword, date, camera, label, object group, AI tag or face on the server, with more results loading as you scroll. An event, recording or snapshot ID is found whatever its date. Jump from an event directly to its annotated snapshot or triggered recording. Objects, sounds and motion with a colour of their own on the server have it here too, and in Recordings, Snapshots and the timeline.
- **Video Recordings** - High-performance playback of saved clips with a full video scrubber and pinch-to-zoom support. A clip the server is still writing shows as *Preparing…* and becomes playable on its own, from Events and Snapshots too; H.265 recordings play through the server's H.264 playback copy.
- **AI Descriptions & Tags** - See the one-sentence description your server's local vision model wrote for each event, plus the extra objects it tagged (ladder, parcel, hi-vis vest...), on Events, Recordings, Snapshots, clip details and alert snapshots.
- **Ask AI Search** - Search events in plain English ("red car in the driveway yesterday afternoon"); the app shows how the server understood the question. Keyword search also matches AI tags, descriptions, zones and recognised faces.
- **Faces & AI Verdicts** - Recognised people, unknown faces and the AI alert-verification verdict (Verified / Filtered) appear beside each event. Filter any list by AI tag, alone or together with a detected object.
- **False Positives** - Events, snapshots and recordings that your server's AI check or a user marked as false positives (nothing real was there) show a **False Positive** chip naming who marked it (e.g. **False Positive · sam**, or **AI**); tap it to see why. A **False Positives** filter on every list hides them or lists only them, so you can review what the server will purge. Any signed-in user can **Mark False Positive** (or **Not False Positive**) from a snapshot, including one opened from a push alert, from a recording's details, where it applies to every event in the clip, or by long-pressing an Events row. Needs a server with false-positive support; servers from before viewer marking allow admins only.
- **AI Verdict on Every Detection** - Each detected object shows what your server's AI model made of it: ✓ confirmed, 🔄 reclassified with what the detector said (e.g. "Cat (55%) 🔄 was Dog"), ✗ not there, ? could not tell. The Events **AI Check** filter adds **AI Confirmed Object** and **AI Rejected Object** (needs a server with per-detection verdicts).
- **Activity Timeline** - Every camera's clips for a day on one timeline, or pick a single camera. Filter it by object group, object, sound or AI tag, and **Alert Only** narrows it to clips that fired an alert. Motion entries show the share of the zone that changed.
- **Server Stats (admins)** - **Settings → Server Stats** shows the server's live CPU, load, RAM, GPU temperature and VRAM (as on the web System page, with the same warning levels), disk space and what recordings, snapshots and the database use against the retention limit, which cameras are offline, where each camera's video is decoded, and today's or all-time detection and alert counts. It refreshes every 5 seconds while open (storage needs a server with `/api/system/storage`).
- **AI Insights (admins)** - **Settings → AI Insights** shows what your server's AI model suggests changing, as on the web AI page: raise a minimum confidence it keeps disagreeing with, ignore (or stop ignoring) a spot where it keeps saying an object is not there, shown outlined on the camera's picture, and AI tags it keeps naming that no alert watches. Every change asks first (needs a server with AI Insights).
- **Camera Zones (admins)** - **Settings → Camera Zones** shows each camera's picture with its zones drawn on it. Draw a zone by tapping its corners, drag its corners or all of it, add or remove corners, or cover the full picture; undo any step. Name a zone, turn it off, delete it, and choose what it detects: objects and groups, motion and faces, each with recording, minimum confidence (or how much must move), size limits and set times. All of a camera's zones are saved together, and a change someone made to another zone meanwhile is kept. Line crossing, loitering and the other behaviour rules stay as they are and are changed on the server's Zones page, as is email and push delivery on its Alerts page.
- **Camera Sounds (admins)** - **Settings → Camera Sounds** turns listening on for a camera and chooses which of the server's sounds it listens for, such as a doorbell, a barking dog, breaking glass or a smoke alarm, each with a minimum confidence and recording, and how often it is checked for them. It also says whether the camera is being listened to, and if not why, for example because its stream has no sound. A sound that is turned off keeps its settings; set times, cooldown, email and push are under Alerts. **Sound Colours** sets the colour each sound has in the app's event, recording, snapshot and timeline lists and on the server's web pages; everyone who signs in sees them.
- **Camera Profiles (admins)** - **Settings → Camera Profiles** lists the Day and Night detection profiles your cameras choose from, with the cameras using each. View the built-in ones, create your own from scratch or by duplicating another, and edit them: saving updates every camera that uses the profile, and a setting left on *Global Default* follows the server's Live Performance value. Your own profiles can be deleted once no camera uses them. Choose each camera's Day and Night profile there too, and what switches it between them: sunrise and sunset at its location, set times, its own night mode (ONVIF), or you (needs a server with `/api/camera-profile-presets`).
- **Role-aware** - The app reads your account's role from the server and only shows what it allows: viewer accounts don't see admin-only items such as Alerts, AI Insights or Server Stats, and the app doesn't send requests the server would refuse them.
- **Real-time Push Alerts** - Stay notified with instant object/sound detection alerts delivered while the app is backgrounded.
- **Adaptive UI** - Full support for light/dark themes and 12/24-hour time formats.

---

## 🔒 How it Connects

The server uses browser-style **session-cookie authentication with a CSRF token**. The app reproduces this secure handshake:

1. **Token Fetch**: Performs a `GET /login` to acquire a CSRF token.
2. **Authentication**: Performs a `POST /login` with credentials and the token to establish a session.
3. **Session Persistence**: The session cookie is managed by a shared OkHttp client, used transparently by Retrofit, Coil (images), and ExoPlayer (video).
4. **Sign-out**: Signing out revokes the session on the server (`POST /logout`) before the app forgets it.

> [!TIP]
> Authentication is automatic. If your session expires, the app silently re-authenticates and retries your request without interrupting your workflow.

---

## 🔔 Push Alerts

Daygle uses [ntfy](https://ntfy.sh) for secure, real-time alerts without relying on cloud push infrastructure (FCM/Firebase).

- **Instant Delivery**: The app subscribes to your server's ntfy topic via a lightweight foreground service.
- **Server-Managed**: By default (**Use Server's Settings**) the ntfy server and topic come from your Daygle dashboard and are re-read every time the app opens, so changing them on the server is enough. Turn it off to enter them by hand, e.g. when the server's ntfy address is only reachable on its own network.
- **Your Own Topic**: Set a **Push Topic** on your Daygle profile and the app listens to it as well as the shared topic, on the same connection. Alerts that name you as a push recipient arrive there; alerts that name nobody still arrive on the shared topic. It always follows your profile, even when the server and topic are entered by hand.
- **Alerts (admins)**: **Settings → Alerts** lists every alert on the server, camera offline alerts included, and lets an administrator turn its emails and pushes on or off and tick who gets them, with the same user picker as the server's web Alerts page. Each alert can be sent **Only at Set Times**, an object alert can have several schedules, each with its own people and times, and sounds and behaviour alerts such as line crossing have a **Cooldown** before they can go off again. A sound can also be listened for only at set times. Object alerts also have an **AI Verify** switch, so the server's vision model confirms the object is really there before the alert is sent, and **AI Verify Skip Above**, the confidence from which it isn't asked. Alerts for people the server recognizes, or for anyone it doesn't, can be added to a zone and removed. Only those change; everything else stays as set on the server.
- **Tap to Open**: Tapping an alert opens the event that triggered it (the server tags each alert with its event id).
- **Persistence**: A WorkManager-backed keep-alive ensures you never miss an alert, even if Android restarts the background service.

---

## 🌐 Advanced Connectivity

### Cloudflare Access
If your server is behind a Cloudflare Tunnel protected by **Cloudflare Access**, you can enter your **Service Token** (Client ID and Secret) in the *Network & Proxy Settings*. This allows the app to bypass the Access login page automatically.

### Custom Headers
For environments requiring specific HTTP headers (like proxy API keys), configure them under *Advanced Options*. These headers are attached to **every** request, including the login handshake and media streams.

---

## 🛠 Requirements & Building

### Prerequisites
- **Target OS**: Android 8.0 (API 26) or newer.
- **Daygle Server**: A reachable Daygle AI Camera server (LAN or public HTTPS).
- **Development**: JDK 21 and Android SDK with API 37.2 platform.

> [!IMPORTANT]
> **Release builds require HTTPS**. For security, the app forbids cleartext HTTP in production. Use a valid SSL certificate or a Cloudflare Tunnel for remote access. Debug builds permit local `http://` addresses for development.

### Build Commands
```bash
./gradlew assembleDebug    # Debug APK for local testing -> app/build/outputs/apk/debug/
./gradlew lintDebug lintRelease  # Lint; any warning fails the build (warningsAsErrors)
./gradlew bundleRelease    # Signed release App Bundle -> app/build/outputs/bundle/release/ (see Release signing)
```

### Release signing
Release builds are signed from a keystore that must **never** be committed. The four signing values are read first from environment variables, then (for local builds) from an optional `keystore.properties` file in the project root, which is gitignored:

```properties
RELEASE_KEYSTORE_FILE=keystore/daygle-release.keystore   # absolute path, or relative to the project root
RELEASE_KEYSTORE_PASSWORD=...
RELEASE_KEY_ALIAS=daygle
RELEASE_KEY_PASSWORD=...
```

If no keystore is configured, `bundleRelease` produces an unsigned bundle that Google Play will not accept.

To let CI publish signed release bundles, add these repository secrets under *Settings → Secrets and variables → Actions*:

| Secret | Value |
| --- | --- |
| `RELEASE_KEYSTORE_B64` | the keystore file, base64-encoded: `base64 -w0 keystore/daygle-release.keystore` |
| `RELEASE_KEYSTORE_PASSWORD` | keystore password |
| `RELEASE_KEY_ALIAS` | key alias |
| `RELEASE_KEY_PASSWORD` | key password |

> [!WARNING]
> Back up the keystore and its passwords. Android only installs an update over an existing app when both are signed with the same key — if the key is lost, users must uninstall and reinstall. Phones that previously installed a *debug* APK must also be uninstalled once before the first signed release APK can be installed.

### Releases
Pushing a `vMAJOR.MINOR.PATCH` tag (e.g. `v1.2.3`, or `v1.3.0-beta.1` for a pre-release) runs lint and the unit tests, then publishes a signed **App Bundle** as `DaygleAICamera-<version>-release.aab` to GitHub Releases. The `versionCode` is derived from the tag (`v1.2.3` → `1002003`) so it always increases.

- Lint runs first with `warningsAsErrors` on, so any lint warning stops the release before anything is built or published.
- The release-signing secrets (see above) are required; without them the workflow fails rather than publishing an unsigned bundle.
- The `.aab` is also uploaded as a workflow artifact on its own, not wrapped in a zip.

Release builds are minified with R8. The `.aab` embeds both the R8 deobfuscation mapping and the native debug symbols, so Google Play picks them up automatically on upload; copies (`mapping.txt`, `native-debug-symbols.zip`) are also kept as a workflow artifact for retracing stack traces locally.

---

## 🏗 Tech Stack

| Layer | Technology |
| --- | --- |
| **Language** | Kotlin 2.5.0 (JDK 21) |
| **UI Framework** | Jetpack Compose (Material 3) |
| **Build System** | Gradle 9.9.4 with AGP 9.5.3 |
| **Networking** | OkHttp 5.5.1, Retrofit 3.0, Kotlinx Serialization |
| **Dependency Injection** | Hilt 2.61 (KSP) |
| **Image / Video** | Coil 3.7.0, Media3 / ExoPlayer 1.11.2 |
| **Architecture** | MVVM / MVI with DataStore persistence |

---

## 📁 Project Layout

```text
app/src/main/java/com/daygle/aicamera/
├── DaygleApp.kt                 # App-root & Coil configuration
├── data/
│   ├── CameraRepository.kt      # Unified domain access
│   ├── SessionManager.kt        # Auth & API state orchestration
│   ├── Interceptors.kt          # Auth, Cloudflare & Custom Header logic
│   ├── DaygleApi.kt             # Server endpoints (Retrofit)
│   ├── NetworkExtensions.kt     # Safe Coroutine execution & error mapping
│   ├── SettingsStore.kt         # Secure credential & URL persistence
│   ├── SecretStore.kt           # Android Keystore AES-GCM secret storage
│   ├── AppPreferencesStore.kt   # Theme, time format, refresh & tab order
│   ├── NotificationSettingsStore.kt # ntfy subscription persistence
│   └── PushSettingsSync.kt      # Follow the server's ntfy settings
├── push/
│   ├── NtfyService.kt           # Foreground streaming alert listener
│   ├── PushController.kt        # Alert lifecycle management
│   ├── PushKeepAliveWorker.kt   # WorkManager keep-alive
│   └── BootReceiver.kt          # Restart the listener after reboot
├── util/
│   └── FileDownloader.kt        # MediaStore saves for snapshots & clips
└── ui/
    ├── DaygleNavHost.kt         # Route definition & auth gating
    ├── ErrorUtils.kt            # Centralized UI error reporting
    ├── alerts/                  # Alert recipients and AI Verify (admins)
    ├── components/              # Shared Compose building blocks
    ├── connect/                 # Sign-in & connection details
    ├── dashboard/               # Live camera grid & full-screen live view
    ├── events/                  # Filterable detection log & alert cards
    ├── insights/                # AI Insights (admins)
    ├── library/                 # Cursor paging & shared filter widgets
    ├── notifications/           # Push alert setup
    ├── onboarding/              # First-launch introduction
    ├── permissions/             # Notification & battery permissions
    ├── player/                  # Native video playback with pinch-to-zoom
    ├── profiles/                # Camera Day/Night profiles (admins)
    ├── recordings/              # Historical clip management
    ├── snapshots/               # Snapshot library & viewer
    ├── sounds/                  # Which sounds each camera listens for, and their colours (admins)
    ├── stats/                   # Server stats: host health & activity
    ├── timeline/                # Camera-day activity timeline
    ├── zones/                   # Camera zones: drawing them and what they detect (admins)
    └── settings/                # App preferences & server details
```
