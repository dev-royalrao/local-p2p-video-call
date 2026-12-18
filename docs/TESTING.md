# Testing on two phones

You need two Android phones (Android 7.0+), the APK installed on both, and one Wi-Fi network,
or one phone's hotspot with the other phone connected to it.
Below, **H** = the Host phone and **C** = the Client phone.

Useful while testing: `adb logcat -s P2PCallModule P2PSignaling P2PDiscovery P2PRtcSession`
shows what the native side is doing (connection states, ICE states, errors).

## Test checklist (assignment section 8)

| # | Scenario | Steps | Expected |
|---|---|---|---|
| 1 | Host starts the local server | H: *Be the Host* → *Start server* | Room code, IP:port and *Waiting for a client…* shown |
| 2 | Client discovers and connects | C: *Be the Client* | H appears under *Hosts on this network* within a few seconds. Tap it → *Connected to …* on C, *Client connected* on H |
| 2b | Connect by IP | C: type H's IP, port and room code → *Connect* | Same as above |
| 2c | Connection failure | C: type a wrong IP → *Connect* | After ~5 s: *Could not reach the host…*. A wrong room code gives *Wrong room code* |
| 3 | Client initiates a call | C: *Start video call*, allow permissions | C: *Calling …*, with own camera in the small view. H: incoming call screen |
| 4a | Host rejects | H: *Decline* | C: *Call declined.* Both back to the connected screen; C's camera LED goes off |
| 4b | Host accepts | Call again. H: *Accept*, allow permissions | Both: *Connecting…* then live video |
| 5 | Live video and audio both ways | Talk and wave on both sides | Each phone shows the other full-screen and itself in the corner; audio both ways, no echo |
| 6 | Camera switching | *Flip* on either phone | Self-view switches front ↔ rear (mirrored only for front); the other phone sees the new camera |
| 7 | Mic mute/unmute | *Mute* on C | H can't hear C, and H shows *… is muted*. *Unmute* restores it |
| 8 | Camera enable/disable | *Camera off* on H | C shows *… turned the camera off*; H's camera LED goes off. *Camera on* restores it |
| 9 | Either device ends | *End* on C (then repeat with *End* on H) | Both leave the call; the other side shows *The other person ended the call.* |
| 10 | Network disconnects during a call | In a call, turn Wi-Fi **off** on C | Within seconds: *Connection lost. Reconnecting…*; C shows *Reconnecting (attempt n of 10)* |
| 11 | Network reconnects | Turn Wi-Fi back **on** within ~15 s | Signaling re-joins and video resumes in the **same call** (ICE recovers or restarts). If it's off for more than 20 s, both phones end the call with *The call dropped…* |
| 12 | Background / foreground | In a call, press Home on H, wait, then reopen | While H is in the background: C sees H's video *Paused* but still hears H. H shows a *Video call in progress* notification. On return, video resumes |
| 13 | Permissions denied, then granted | Fresh install. On C: *Start video call* → **Deny**. Tap again → deny with *Don't ask again*. Tap again → *Open Settings* → allow camera + mic → back to app → tap again | 1st: explanation. 3rd: Settings offer. After granting: the call starts normally |
| 14 | Resources released after a call | End a call | Camera LED off immediately; the ongoing-call notification disappears; other apps (e.g. the Camera app) can open the camera; music apps can play again |
| 15 | Audio interruption | In a call, receive a regular phone call on H (or play a voice note in another app) | H's banner: *Audio paused by another app*; C sees H as muted. After the phone call ends, audio returns |
| 16 | Host stops the server | While connected, H: *Stop server* | C: *Disconnected: The host stopped the server.*, with no endless retrying |

## Automated checks

```bash
npx tsc --noEmit && npx eslint . && npx jest
```

The Jest tests cover the state reducer, which turns native events into UI state.

## Demo recording script (about 3 minutes)

Record both screens at once. The easiest way is to film both phones side by side with a third phone or a webcam.
Or use each phone's built-in screen recorder and put the two videos side by side when you edit.
Speak the step names out loud so the reviewer can follow along.

1. **0:00** Show both phones on the same Wi-Fi (quick look at the Wi-Fi settings).
2. **0:10** H: *Be the Host* → *Start server*. Point at the room code and IP.
3. **0:20** C: *Be the Client*. H shows up in the list automatically. Tap it → both show *Connected*.
4. **0:35** C: *Start video call* → H rings → H **Decline** → C shows *Call declined*.
5. **0:50** C calls again → H **Accept** → live video both ways. Say hello so audio is heard.
6. **1:10** *Flip* camera on C, then on H.
7. **1:25** *Mute* on C (H shows *is muted*), then *Unmute*.
8. **1:40** *Camera off* on H (C shows *turned the camera off*), then *Camera on*.
9. **1:55** Turn Wi-Fi off on C → *Reconnecting…* on both → turn it back on → the call recovers.
10. **2:25** Press Home on H → C shows *Paused* but audio continues → reopen H → video is back.
11. **2:45** *End* on H → both back to the connected screen. Show the camera LED is off.
12. **2:55** (Optional) Permission denial/re-grant from a fresh install, as in test 13.
