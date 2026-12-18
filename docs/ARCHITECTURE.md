# Architecture and signaling flow

## The idea in one paragraph

Two phones can't start a WebRTC call on their own. First they have to swap a few small messages:
"here is what my video looks like" (SDP) and "here are the network addresses where you can reach me"
(ICE candidates). Normally a cloud server relays those messages. Here, **the Host phone is that server**.
It opens a TCP port on the local network, and the Client connects straight to it. Once the messages are
swapped, WebRTC sends the actual audio and video **directly** between the two phones. The signaling
server only carries a few kilobytes of text.

## Layers

```mermaid
flowchart TB
  subgraph RN["React Native (TypeScript)"]
    UI["Screens<br/>Home · Host · Client · IncomingCall · Call"]
    Store["CallProvider + reducer<br/>(one event subscription)"]
    Bridge["P2PCall.ts / VideoView.tsx<br/>(typed bridge)"]
    UI --> Store --> Bridge
  end

  subgraph Native["Native Android (Kotlin)"]
    Module["CallModule<br/>state machine · single 'call thread'"]
    Sig["Signaling<br/>TCP server/socket · JSON lines · heartbeat"]
    Disc["Discovery<br/>Android NSD (mDNS)"]
    Rtc["RtcSession<br/>WebRTC PeerConnection · camera · mic"]
    Audio["CallAudio<br/>audio mode · focus · routing"]
    Svc["CallService<br/>foreground service (mic)"]
    View["VideoViewManager<br/>SurfaceViewRenderer"]
    Module --> Sig
    Module --> Disc
    Module --> Rtc
    Module --> Audio
    Module --> Svc
    Rtc -- "video frames" --> View
  end

  Bridge -- "methods: startLocalServer(), acceptCall(), ..." --> Module
  Module -- "events: P2PCallEvent {type, ...}" --> Bridge
  Bridge -- "<P2PVideoView/>" --> View
```

**Who owns what**

| Layer | Owns | Doesn't do |
|---|---|---|
| Screens | What the user sees and taps | Any networking or media |
| CallProvider / reducer | A mirror of native state, built only from events | Deciding anything about calls |
| CallModule (Kotlin) | **The truth**: roles, connection state, call state, timers | Drawing UI |
| Signaling / Discovery / RtcSession / CallAudio | One job each | Knowing about React Native |

Keeping the truth in native code means the call keeps working the same way when the JS screen
re-renders, or when the app goes to the background and JS is paused.

## Two phones on one network

```mermaid
flowchart LR
  subgraph A["Phone A: Host"]
    S["TCP server :8890<br/>room K7QF2M"]
    N["NSD: _p2pvideo._tcp"]
    WA["WebRTC"]
  end
  subgraph B["Phone B: Client"]
    C["TCP client"]
    WB["WebRTC"]
  end
  N -. "1 · mDNS: 'host at 192.168.1.23:8890, room K7QF2M'" .-> C
  C == "2 · signaling: join, call, SDP, ICE (JSON over TCP)" ==> S
  WA <== "3 · audio + video (SRTP over UDP, direct)" ==> WB
```

## Signaling flow (a full call)

```mermaid
sequenceDiagram
  autonumber
  participant C as Client phone
  participant H as Host phone
  Note over H: startLocalServer()<br/>TCP :8890 + room ID + NSD advertise
  C->>C: startDiscovery() → hostFound(ip, port, room)
  C->>H: TCP connect
  C->>H: join {roomId, clientId, deviceName}
  H-->>C: joined {hostName}   (or join-error: wrong-room / room-full)
  Note over C,H: both send ping every 2 s · no traffic for 7 s = connection lost
  C->>C: startVideoCall(): camera + mic + PeerConnection
  C->>H: call-request {deviceName}
  Note over H: incoming call screen
  alt Host declines
    H-->>C: call-reject {reason: "rejected"}
  else Host accepts
    H->>H: acceptCall(): camera + mic + PeerConnection
    H-->>C: call-accept
    C->>H: offer {sdp}
    H-->>C: answer {sdp}
    C->>H: ice {candidate} ...
    H-->>C: ice {candidate} ...
    Note over C,H: ICE connected → audio/video flow directly, peer to peer
    C->>H: media-state {audio, video}   (on mute / camera off / background)
    H-->>C: media-state {audio, video}
    C->>H: call-end {reason: "hangup"}   (either side can send it)
  end
```

## Message protocol

Each message is one JSON object on one line (`\n`-terminated) over the TCP socket.
`JSONObject` escapes the line breaks inside SDP, so a message never spans two lines.

| Type | Direction | Fields | Meaning |
|---|---|---|---|
| `ping` | both | – | Heartbeat every 2 s |
| `join` | C → H | `roomId`, `clientId`, `deviceName` | Join the room. `clientId` lets the same phone re-join after a drop |
| `joined` | H → C | `roomId`, `hostName` | Welcome |
| `join-error` | H → C | `reason`: `wrong-room` \| `room-full` | Refused |
| `leave` | C → H | – | Client is leaving on purpose |
| `host-stopped` | H → C | – | Host closed the server (don't try to reconnect) |
| `call-request` | C → H | `deviceName` | Ring the host |
| `call-accept` | H → C | – | Accepted. The Client now sends the offer |
| `call-reject` | H → C | `reason`: `rejected` \| `busy` | Declined |
| `offer` / `answer` | C → H / H → C | `sdp` | WebRTC session description |
| `ice` | both | `sdpMid`, `sdpMLineIndex`, `candidate` | One ICE candidate (trickle ICE) |
| `media-state` | both | `audio`, `video` | Whether I'm sending audio/video (for "muted" / "camera off" UI) |
| `call-end` | both | `reason` | Hang up, cancel, no-answer or connection-lost |

## Design decisions (and why)

**All WebRTC in Kotlin, not in JavaScript.**
The usual React Native route is `react-native-webrtc`, which exposes the browser WebRTC API to JS.
The brief asks for native methods like `switchCamera()` and `toggleMicrophone()`, and for media to be
handled natively. So the PeerConnection, the camera and the audio live in Kotlin, and JS only sends commands
and draws state. It also means less traffic over the JS bridge (SDP and ICE never touch JS).

**Plain TCP with JSON lines, not WebSocket.**
Both ends are our own app, so we don't need the HTTP upgrade handshake or framing that WebSocket adds for
browsers. `java.net.ServerSocket` plus one `readLine()` loop gives the same thing with zero dependencies and
very little code. If a browser ever had to join, a WebSocket server would be the next step.

**A heartbeat instead of trusting TCP.**
If Wi-Fi drops, a TCP socket can stay "open" for minutes. Both sides ping every 2 s and use a 7 s read timeout,
so a dead link is noticed in about 7 seconds.

**No ICE servers at all.**
`RTCConfiguration(emptyList())`, so there's no STUN and no TURN. WebRTC then only gathers *host candidates*
(the phone's own LAN addresses), which is all two phones on one network need, and nothing leaves the network.

**One thread owns all call state.**
Socket threads, NSD callbacks, WebRTC callbacks and React Native calls all `post` onto one
single-threaded executor in `CallModule`. No locks, and no "two callbacks changed the state at the same time" bugs.

**Video views are decoupled from the call through proxy sinks.**
The WebRTC tracks always send frames to two fixed `ProxyVideoSink`s (local, remote). A `<P2PVideoView>`
attaches itself to one when it mounts and detaches when it unmounts. Screens can re-render or remount freely
without touching the call.

**NSD for discovery, with manual IP as a fallback.**
NSD (mDNS) is built into Android and needs no permission. The room ID travels in the TXT record, so tapping a
discovered host connects without typing anything. Some routers block multicast, so the manual IP + room code
form is always there.

**Room ID.**
6 characters from an alphabet without look-alikes (`0/O`, `1/I`), made with `SecureRandom`. It's short
enough to read out loud. It stops a phone from joining the wrong host by accident; it's not meant as security
(see LIMITATIONS.md).

## Alternatives considered

| Option | Why not (for this brief) |
|---|---|
| `react-native-webrtc` (JS WebRTC) | Media would be driven from JS; the brief wants native Kotlin methods |
| WebSocket server (e.g. Ktor, NanoHTTPD) | Extra dependency for no gain between two copies of the same app |
| Wi-Fi Direct / Nearby Connections | Would work without a router, but needs location/nearby permissions and is less predictable; the brief specifies Wi-Fi/hotspot + NSD |
| Codegen TurboModule + Fabric component | Possible, but classic modules run fine through RN 0.89's interop layer and are simpler to read |
