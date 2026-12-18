# Local P2P Video Call (Android)

A video calling app for **two Android phones on the same Wi-Fi or hotspot**, with no internet,
no cloud and no accounts.

One phone is the **Host**. It runs a tiny signaling server and gets a room code.
The other phone is the **Client**. It finds the Host on the network (or you type the Host's IP), joins the room and calls.
Once the Host accepts, video and audio flow **directly between the two phones** over WebRTC.

Built with **React Native (TypeScript)** for the UI and **Kotlin** for everything native:
the server, discovery, the camera, audio and WebRTC.

| | |
|---|---|
| Platform | Android 7.0+ (API 24+), targets API 37 |
| UI | React Native 0.89 (New Architecture), TypeScript |
| Native | Kotlin: native module `P2PCall` + native UI component `P2PVideoView` |
| Media | WebRTC (`org.webrtc`, libwebrtc build `io.getstream:stream-webrtc-android`) |
| Signaling | Plain TCP socket on the Host, newline-delimited JSON |
| Discovery | Android NSD (mDNS / DNS-SD), plus a manual IP fallback |
| Servers needed | **None.** No STUN, no TURN, no backend |

---

## Documentation

| Document | What's inside |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Architecture diagram, signaling flow diagram, message protocol, design decisions |
| [docs/CONNECTION_AND_LIFECYCLE.md](docs/CONNECTION_AND_LIFECYCLE.md) | Connection handling, reconnection, background/foreground, permissions, audio interruptions, resource cleanup |
| [docs/LIMITATIONS.md](docs/LIMITATIONS.md) | Known limitations and unresolved issues |
| [docs/TESTING.md](docs/TESTING.md) | Step-by-step test plan for two phones, plus the demo recording script |
| [docs/presentation.pptx](docs/presentation.pptx) | Slide deck explaining the project |

---

## Quick start: install the APK

1. Download **`P2PVideoCall.apk`** from the [latest release](https://github.com/dev-royalrao/local-p2p-video-call/releases/latest) onto **both** phones and install it.
   Allow "install from unknown sources" if Android asks. The APK is built for 64-bit ARM phones (`arm64-v8a`),
   which covers practically every Android phone from the last several years.
2. Put both phones on the **same Wi-Fi**, or turn on the hotspot on one phone and connect the other phone to it.
3. **Phone A:** open the app, tap **Be the Host**, then **Start server**. You'll see a room code like `K7QF2M` and an address like `192.168.1.23:8890`.
4. **Phone B:** open the app and tap **Be the Client**. Phone A appears under *Hosts on this network*. Tap it.
   (If it doesn't appear, type the IP, port and room code shown on Phone A, then tap **Connect**.)
5. Phone B: tap **Start video call** and allow camera + microphone.
6. Phone A: tap **Accept** and allow camera + microphone. You're in a call.

In the call: **Mute**, **Camera off/on**, **Flip** (front/rear camera) and **End**. Either phone can end the call.

---

## Build it yourself

### Requirements

| Tool | Version |
|---|---|
| Node.js | 22.11 or newer |
| JDK | 17 or newer (Android Studio's bundled JDK works) |
| Android SDK | Platform 37, Build-Tools 37.0.0 |
| Android NDK | 28.2.13676358 (Android Studio installs it on first build) |

The easiest route is to install **Android Studio**, open the `android/` folder once and let it download
the SDK, NDK and Gradle. Then use the commands below.

### Run in development (two phones over USB)

```bash
npm install
npx react-native start          # Metro bundler, keep it running
npx react-native run-android    # builds and installs on the connected phone
```

Connect the second phone and run `npx react-native run-android` again, or install the APK from the next step on it.

> Emulators are not useful here: you need two real cameras and two real phones on one Wi-Fi.

### Build the APK for testing

```bash
npm install
cd android
./gradlew assembleRelease        # Windows: gradlew.bat assembleRelease
```

The APK is written to `android/app/build/outputs/apk/release/app-release.apk`.
To build only for 64-bit phones (smaller and faster), add `-PreactNativeArchitectures=arm64-v8a`.
It is signed with the debug keystore that ships with the React Native template, which is fine for testing
and **not** for publishing on the Play Store.

### Checks

```bash
npx tsc --noEmit    # type check
npx eslint .        # lint
npx jest            # unit tests for the state reducer
```

---

## Project structure

```
App.tsx                         Screen routing (plain state, no navigation library)
src/
  native/P2PCall.ts             Typed bridge to the Kotlin module + event types
  native/VideoView.tsx          <VideoView/> = native P2PVideoView
  state/reducer.ts              All UI state, derived from native events (pure function, unit-tested)
  state/CallProvider.tsx        The ONE native event subscription + user actions
  permissions.ts                Camera/mic permission flow (deny, never-ask-again, Settings)
  messages.ts                   Reason codes -> human text
  screens/                      Home, Host, Client, IncomingCall, Call
  ui/kit.tsx                    Buttons, cards, status pill, notice
android/app/src/main/java/com/localp2pvideocall/call/
  CallModule.kt                 React Native module: state machine, signaling, calls, lifecycle
  Signaling.kt                  TCP server/connection, JSON lines, heartbeat, LAN IPs
  Discovery.kt                  Android NSD advertise / browse / resolve
  RtcSession.kt                 WebRTC: camera, mic, PeerConnection, SDP, ICE
  CallAudio.kt                  Audio mode, audio focus (interruptions), speaker/headset routing
  CallService.kt                Foreground service that keeps call audio alive in the background
  VideoViewManager.kt           Native UI component that renders video frames
  CallPackage.kt                Registers the module and the view with React Native
__tests__/reducer.test.ts       Unit tests
docs/                           Architecture, lifecycle, limitations, testing, slides
```

---

## Native API exposed to React Native

**Methods** (module `P2PCall`, all fire-and-forget; results arrive as events):

| Method | Who | What it does |
|---|---|---|
| `startLocalServer()` | Host | Opens the TCP server (port 8890, or any free port), makes a room code, advertises via NSD |
| `stopLocalServer()` | Host | Ends any call, tells the client, closes the server, stops advertising |
| `startDiscovery()` / `stopDiscovery()` | Client | Browses the network for hosts |
| `connectToHost(ip, port, roomId)` | Client | Connects and joins the room |
| `disconnect()` | Client | Leaves the room |
| `startVideoCall()` | Client | Starts camera/mic and rings the host |
| `acceptCall()` / `rejectCall()` | Host | Answers or declines the incoming call |
| `endCall()` | Both | Hangs up (or cancels a ringing call) |
| `toggleMicrophone()` / `toggleCamera()` / `switchCamera()` | Both | In-call controls |

**Events** (one channel, `P2PCallEvent`, each with a `type`):
`serverStarted`, `serverStopped`, `connectionState`, `discoveryState`, `hostFound`, `hostLost`,
`callState`, `localMedia`, `remoteMedia`, `audioInterruption`, `error`.
They are fully typed in [src/native/P2PCall.ts](src/native/P2PCall.ts).

**Native UI component:** `<P2PVideoView streamType="local|remote" mirror overlay objectFit />`.

---

## Dependencies

Runtime:

| Dependency | Why |
|---|---|
| `react`, `react-native` 0.89 | UI framework |
| `react-native-safe-area-context` | Correct padding under the status bar and navigation bar (edge-to-edge) |
| `io.getstream:stream-webrtc-android:1.3.10` (Gradle) | Prebuilt Google libwebrtc for Android: PeerConnection, camera capturer, audio device module, renderers |
| `androidx.core:core-ktx` (Gradle) | Notification/foreground-service helpers |

Everything else (TCP sockets, NSD, AudioManager, permissions) comes from the Android SDK and React Native itself.
There's no navigation library, no state library, no UI kit and no WebRTC JS wrapper.

Dev only: TypeScript, ESLint, Prettier, Jest, Babel and the React Native CLI (the standard template tooling).

---

## Requirements checklist

| Requirement | Where |
|---|---|
| Host/Client modes, start/stop server, room ID | `HostScreen`, `CallModule.startLocalServer/stopLocalServer` |
| Discover host or connect by IP | `Discovery.kt` (NSD) + manual form in `ClientScreen` |
| Connection status, failures, unexpected disconnects, reconnection | `connectionState` events, heartbeat in `Signaling.kt`, auto-reconnect in `CallModule` |
| Call from Client, incoming call screen, accept/reject | `startVideoCall`, `IncomingCallScreen`, `acceptCall/rejectCall` |
| Two-way video + audio, local and remote preview | `RtcSession.kt`, `P2PVideoView` |
| Camera on/off, front/rear switch, mute, end call | `toggleCamera`, `switchCamera`, `toggleMicrophone`, `endCall` |
| Native Kotlin, methods + events exposed to RN | `CallModule.kt`, `CallPackage.kt`, `VideoViewManager.kt` |
| Network drop in call, termination from either side | ICE state + grace timer + ICE restart (see lifecycle doc) |
| Background/foreground | Camera pauses, audio continues (`CallService`) |
| Permission denial and re-grant | `permissions.ts` + native re-check before using the camera |
| Audio interruptions | Audio focus in `CallAudio.kt` |
| Resource release, no duplicate listeners | Single `endCallInternal` exit path; single JS subscription in `CallProvider` |
| No cloud, no STUN/TURN | Empty ICE server list → only local host candidates |
