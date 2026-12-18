# Known limitations and unresolved issues

Plain list of what this app does **not** do, or does only partly, and why.

## Network

- **Same network only.** Without STUN/TURN, WebRTC only uses *host candidates* (local IP addresses).
  Both phones must be on the same Wi-Fi or one must be the other's hotspot. Calls across the internet, or
  between two different networks, won't connect. That's by design for this brief.
- **"Client isolation" / guest Wi-Fi.** Many public, office and hotel networks block phones from talking to
  each other. Neither discovery nor the call can work there. Use a phone hotspot instead.
- **Multicast blocked.** Some routers drop mDNS, so the Host doesn't show up in the list. Use the manual
  IP + room code form; that always works if the phones can reach each other.
- **Mobile data addresses.** The Host screen may also list a 10.x.x.x address from mobile data. The first
  address listed (Wi-Fi/hotspot interfaces are sorted first) is normally the right one.
- **Hotspot quirks.** On the phone that *is* the hotspot, some Android builds don't run NSD on the hotspot
  interface, so discovery may not see it. Manual IP works (often `192.168.43.1` or similar).
- **IPv4 only** for the signaling address shown and discovered.
- **One client per host.** A second phone gets "room-full". Group calls are out of scope.

## Security

- **Signaling is not encrypted or authenticated.** It's plain TCP on the LAN. Anyone on the same network who
  knows the room code could join an idle room. The room code prevents accidents; it isn't a password.
  The **media itself is encrypted**: WebRTC always uses DTLS-SRTP.
  To harden it: TLS on the socket, or a one-time PIN shown on the Host, plus checking the DTLS fingerprint.

## Media and audio

- **Camera pauses in the background.** Android doesn't allow background camera use without a camera-type
  foreground service. We chose privacy and simplicity: audio continues, video pauses.
- **Audio routing is decided when the call starts.** Plugging in or removing a headset *during* a call isn't
  followed (that would need an `AudioDeviceCallback`). On Android 11 and older, Bluetooth headsets aren't used
  (no SCO setup); wired headsets are.
- **Fixed capture format** of 1280×720 at 30 fps. WebRTC adapts the bitrate, but very old phones may run warm.
- **Permanent audio focus loss** (another VoIP app takes over) mutes us until focus returns; there's no
  "resume anyway" button.

## App lifecycle

- **Closing the app ends the call.** Swiping the app away or backing out destroys the activity, and we end the
  call and stop the server on purpose. There's no "call continues after the UI is gone" mode.
- **No ringing when the app is closed.** The Host must have the app open (or in the background with the
  server running) to receive a call. There are no push notifications, since there's no server to send them.
- **Process death.** If Android kills the app (low memory, permission revoked), the other phone finds out
  through the heartbeat and ICE timeout (up to about 20 s), not instantly.

## Engineering notes

- **Classic native modules, not codegen.** `P2PCall` and `P2PVideoView` are classic modules that run through
  React Native 0.89's New Architecture interop layer. That works, but a future RN release could deprecate the
  interop layer; moving to a codegen TurboModule + Fabric component is the upgrade path.
- **Automated tests cover the JS state reducer only.** The native networking/WebRTC code is tested manually on
  two phones (see TESTING.md). Instrumented tests would need two devices on one network in CI.
- **Debug-keystore signing.** The release APK is signed with the template's debug key: fine for testing,
  not for Play Store.
- **NSD API deprecation.** `NsdManager.resolveService` is deprecated on Android 14+ but still works; the newer
  `registerServiceInfoCallback` would be the modern replacement.
