# Connection handling and lifecycle management

This explains what the app does when things go wrong: the network drops, the other phone disappears,
the user leaves the app, a phone call comes in, or a permission is refused. It also covers how resources
are cleaned up.

There are **two separate connections**, and keeping them apart is the key to the whole design:

| | Signaling connection | Media connection |
|---|---|---|
| What | TCP socket, Client → Host | WebRTC (UDP), phone ↔ phone |
| Carries | join, call-request, SDP, ICE, hang-up | audio + video |
| Health check | Heartbeat (ping every 2 s, 7 s timeout) | WebRTC ICE state |
| Shown as | `connectionState` | `callState` |

A blip on one doesn't automatically kill the other. For example, if only the TCP socket hiccups,
the video keeps playing while signaling reconnects in the background.

---

## 1. Connection states

```mermaid
stateDiagram-v2
  direction LR
  [*] --> idle
  idle --> hosting: Host · startLocalServer
  hosting --> connected: client joined
  connected --> hosting: client lost / left
  hosting --> idle: stopLocalServer

  idle --> connecting: Client · connectToHost
  connecting --> connected: joined
  connecting --> failed: unreachable / wrong room / host busy
  connected --> reconnecting: heartbeat lost
  reconnecting --> connected: re-joined
  reconnecting --> disconnected: 10 attempts failed
  connected --> disconnected: host stopped server
  connected --> idle: disconnect
```

**Connection failures** (wrong IP, Host not running, firewall): the connect attempt times out after 5 s
and the Client shows *"Could not reach the host…"* with the form still filled in, so the user can retry.
A wrong room code or a busy Host gives a clear `join-error` message.

**Unexpected disconnection.** Detected by the heartbeat: if nothing (not even a ping) arrives for 7 s,
the socket is treated as dead. The Host goes back to *Waiting for a client* and **keeps the room**.
The Client starts reconnecting.

**Reconnection (Client).** Every 2 s, up to 10 attempts. The status shows *"Reconnecting… (attempt 3 of 10)"*.
The Client re-joins with the same `clientId`, so the Host recognises it as the same phone, drops the old
dead socket and lets it back in, even during a call. If all attempts fail, the state becomes *Disconnected*.

**The Host stops on purpose.** It sends `host-stopped` first, so the Client knows not to retry.

---

## 2. Call states

```mermaid
stateDiagram-v2
  direction LR
  [*] --> idle
  idle --> outgoing: Client · startVideoCall
  idle --> incoming: Host · call-request received
  outgoing --> connecting: call-accept
  incoming --> connecting: acceptCall
  outgoing --> idle: rejected / busy / no answer (30 s) / cancelled
  incoming --> idle: rejectCall / caller cancelled
  connecting --> active: ICE connected
  active --> reconnecting: ICE disconnected / failed
  reconnecting --> active: ICE connected again
  connecting --> idle: not connected within 20 s
  reconnecting --> idle: not recovered within 20 s
  active --> idle: endCall (either phone)
```

Every way out of a call goes through one function, `endCallInternal(reason)`. It cancels timers,
releases the media (section 7) and sends a single `callState: idle` event with the reason, which the UI
turns into a message such as *"The other person ended the call."* or *"Missed call"*.

**Termination from either device.** Either phone sends `call-end`, and the other side ends with reason
`remote-hangup`. A ringing call cancelled by the caller shows as *Missed call* on the Host.

---

## 3. Network disconnects during a call

What happens when Wi-Fi is switched off on one phone for a few seconds and then back on:

1. **WebRTC notices first.** ICE goes `DISCONNECTED`, and the call screen shows *"Connection lost. Reconnecting…"*.
   A **20-second grace timer** starts.
2. **The heartbeat notices next** (about 7 s). The Client starts reconnecting the TCP socket; the Host waits.
3. **Wi-Fi comes back.** Often ICE recovers by itself (same IP addresses), and the call goes back to `active`.
4. If ICE had **failed** (for example, the phone got a new IP), the Client waits until signaling has re-joined
   and then sends a new offer with **ICE restart**. The phones swap fresh candidates and the media path is
   rebuilt **inside the same call**, without hanging up.
5. If none of that works within 20 s, both phones end the call on their own (reason `connection-lost`).
   They don't need to talk to each other to agree on that.

While the Host is mid-call and the Client is away, the Host refuses other phones (`room-full`)
but lets the same phone back in.

---

## 4. App goes to background / comes back

| Situation | What happens | Why |
|---|---|---|
| App goes to background during a call | Camera **stops** (LED off) and the other side sees "Paused". **Audio continues.** | Android doesn't allow camera use from the background. A foreground service of type `microphone` (`CallService`) keeps the mic and speaker working, with a *"Video call in progress"* notification |
| App comes back | Camera restarts automatically, if the user hadn't turned it off | `onHostResume` → `RtcSession.setBackground(false)` |
| User taps the notification | Returns to the call | Notification `PendingIntent` → `MainActivity` |
| Activity is destroyed (back out / swipe away) | Call ended, server stopped, everything released; the other phone is told (`app-closed`) | `onHostDestroy` / module `invalidate()` |

The background/foreground signals come from React Native's `LifecycleEventListener`
(`onHostPause` / `onHostResume` / `onHostDestroy`) inside the Kotlin module, so they work even while JS is paused.
While a call is running, the screen is kept on (`FLAG_KEEP_SCREEN_ON`).

---

## 5. Camera and microphone permissions

Permissions are asked **when they're needed**: when the Client taps *Start video call* and when the Host taps *Accept*.
They're never asked at app start.

| User does | App does |
|---|---|
| Allows both | Call proceeds |
| Denies (first time) | Explains why both are needed. Tapping Call/Accept again shows Android's dialog again |
| Denies with "Don't ask again" | Shows *Open Settings* (`Linking.openSettings()`). After allowing there and coming back, the next tap works |
| Revokes in Settings during a call | Android kills the app process (OS behaviour); the other phone sees the connection drop and ends the call |

Native code **re-checks** both permissions right before opening the camera. If they're missing it sends a
`permission-denied` error instead of crashing. The Host's incoming call keeps ringing, so the user can fix it and accept.
On Android 13+ the notification permission is also requested (for the ongoing-call notification), but it's optional.

---

## 6. Audio interruptions

`CallAudio` requests **audio focus** for voice communication when the call starts.

| Event | What happens |
|---|---|
| A regular phone call comes in, or another app takes focus | Our mic is muted and remote audio is silenced. The banner says *"Audio paused by another app"*. The other phone sees us as muted |
| The phone call ends and focus returns | Mic and speaker come back, keeping whatever mute choice the user made |
| Short sounds (notifications, "can duck") | Ignored, so the call continues |

The audio mode is set to `MODE_IN_COMMUNICATION` (hardware echo cancellation, call volume). Audio goes to a
wired, USB or Bluetooth headset if one is connected, otherwise to the loudspeaker.
When the call ends, the previous audio mode is restored and focus is released.

---

## 7. Releasing resources

Everything that holds hardware or native memory is released in **one place**, `RtcSession.release()`, which is
called from **one place**, `endCallInternal()`.

| Resource | Released by |
|---|---|
| Camera | `capturer.stopCapture()` + `dispose()` (camera LED goes off) |
| Capture GL thread | `SurfaceTextureHelper.dispose()` |
| Video/audio sources | `VideoSource.dispose()`, `AudioSource.dispose()` |
| Tracks | Disposed by `PeerConnection.dispose()` (it owns them), or directly if the call never got a PeerConnection |
| PeerConnection (sockets, codecs) | `PeerConnection.dispose()` |
| Remote video sink | `removeSink()` before dispose |
| Audio mode / focus | `CallAudio.stop()` |
| Foreground service + notification | `CallService.stop()` |
| Keep-screen-on flag | Cleared |
| Renderers (views) | `SurfaceViewRenderer.release()` when React unmounts the view |

The `PeerConnectionFactory` (codec setup, audio device) is **kept between calls**, because creating it is slow.
It's disposed only when React Native tears the module down (`invalidate()`), together with the server,
the sockets and NSD.

**Why no double free:** in libwebrtc's Java layer, `PeerConnection.dispose()` disposes the tracks
its senders own, so the session only disposes tracks itself when no PeerConnection was created
(for example, a rejected call).

---

## 8. No duplicate listeners, no leaks

| Risk | How it's prevented |
|---|---|
| Native event listener added on every render / screen | Exactly **one** subscription, in `CallProvider`'s `useEffect`, removed on unmount |
| Back-button handler stacking | `BackHandler` subscription is removed in the effect cleanup |
| Discovery left running | Started by the Client screen's effect and stopped in its cleanup (and when connected) |
| Late callbacks from an old call touching a new call | Every WebRTC callback checks `session === s` before acting |
| Late results from an old connect attempt | A generation counter; stale results are closed and ignored |
| NSD resolve collisions | Resolves are queued (Android only allows one at a time) |
| Threads/sockets after exit | `invalidate()` → end call, stop server, close sockets, unregister NSD, dispose factory, shut down the executor |
| Lifecycle listener | Removed in `invalidate()` |
