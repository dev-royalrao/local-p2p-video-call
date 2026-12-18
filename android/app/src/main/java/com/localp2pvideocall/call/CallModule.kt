package com.localp2pvideocall.call

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import org.json.JSONObject
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection.IceConnectionState
import org.webrtc.PeerConnectionFactory
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.net.Socket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val TAG = "P2PCallModule"
private const val EVENT = "P2PCallEvent"
private const val RING_TIMEOUT_MS = 30_000L // caller gives up if the host doesn't answer
private const val MEDIA_GRACE_MS = 20_000L // how long a call may stay "connecting"/"reconnecting"
private const val RECONNECT_DELAY_MS = 2_000L
private const val MAX_RECONNECT_ATTEMPTS = 10

/**
 * The React Native native module "P2PCall": the only thing JavaScript talks to.
 *
 * Methods (fire-and-forget) : startLocalServer, stopLocalServer, startDiscovery, stopDiscovery,
 *                             connectToHost, disconnect, startVideoCall, acceptCall, rejectCall,
 *                             endCall, toggleMicrophone, toggleCamera, switchCamera
 * Events (one channel)      : "P2PCallEvent" with a `type` field. See src/native/P2PCall.ts.
 *
 * Threading rule: every piece of state below is read and written ONLY on [callThread]. React Native
 * calls, socket threads, NSD callbacks and WebRTC callbacks all `post` onto it. One thread, no locks,
 * no races.
 */
class CallModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext), LifecycleEventListener {

    private enum class Role { NONE, HOST, CLIENT }
    private data class Target(val ip: String, val port: Int, val roomId: String)

    private val callThread = Executors.newSingleThreadScheduledExecutor { Thread(it, "p2p-call") }

    private var role = Role.NONE
    private var connectionState = "idle" // idle | hosting | connecting | connected | reconnecting | disconnected | failed
    private var callState = "idle" // idle | outgoing | incoming | connecting | active | reconnecting

    // Host
    private var server: SignalingServer? = null
    private var roomId: String? = null
    private var peerClientId: String? = null // lets the same phone re-join after a network drop

    // Both: the one signaling connection to the other phone
    private var peer: SignalingConnection? = null
    private var peerName: String? = null

    // Client
    private var target: Target? = null
    private var connectGeneration = 0 // bumps on every new attempt so late results of old attempts are ignored
    private var reconnectAttempt = 0
    private var reconnectTask: ScheduledFuture<*>? = null
    private val clientId = UUID.randomUUID().toString()

    // Call
    private var factory: PeerConnectionFactory? = null
    private var session: RtcSession? = null
    private var ringTimeout: ScheduledFuture<*>? = null
    private var mediaGrace: ScheduledFuture<*>? = null
    private var appInBackground = false

    private val discovery by lazy {
        Discovery(
            reactContext,
            onHostFound = { name, ip, port, room ->
                post { emit("hostFound", "name" to name, "ip" to ip, "port" to port, "roomId" to room) }
            },
            onHostLost = { name -> post { emit("hostLost", "name" to name) } },
            onError = { message -> post { emitError("discovery", message) } },
        )
    }
    private val audio by lazy { CallAudio(reactContext) { interrupted -> post { onAudioInterruption(interrupted) } } }

    init {
        reactContext.addLifecycleEventListener(this)
    }

    override fun getName() = NAME

    // =============================================================================================
    // Host
    // =============================================================================================

    @ReactMethod
    fun startLocalServer() = post {
        if (role == Role.CLIENT) return@post emitError("busy", "Disconnect from the host before hosting")
        if (server == null) {
            val srv = try {
                SignalingServer { socket -> post { onIncomingSocket(socket) } }
            } catch (e: Exception) {
                return@post emitError("server", "Could not start the local server: ${e.message}")
            }
            server = srv
            role = Role.HOST
            val room = newRoomId()
            roomId = room
            discovery.register(srv.port, room, Build.MODEL)
            setConnection("hosting")
        }
        emit(
            "serverStarted",
            "roomId" to roomId, "port" to server?.port, "ips" to localIpv4Addresses(), "deviceName" to Build.MODEL,
        )
    }

    @ReactMethod
    fun stopLocalServer() = post { stopServerInternal() }

    private fun stopServerInternal() {
        val srv = server ?: return
        endCallInternal("host-stopped", notifyPeer = true)
        peer?.send(json("host-stopped"))
        closePeer()
        srv.close()
        server = null
        discovery.unregister()
        roomId = null
        peerClientId = null
        role = Role.NONE
        emit("serverStopped")
        setConnection("idle")
    }

    private fun onIncomingSocket(socket: Socket) {
        if (server == null) {
            runCatching { socket.close() }
            return
        }
        // Not trusted until it sends a valid "join". A stranger that never talks is dropped by the read timeout.
        newConnection(socket).start()
    }

    private fun onJoin(c: SignalingConnection, msg: JSONObject) {
        if (role != Role.HOST) return c.close()
        val joiningId = msg.optString("clientId")
        val busy = (peer != null || callState != "idle") && joiningId != peerClientId
        val error = when {
            msg.optString("roomId").uppercase() != roomId -> "wrong-room"
            busy -> "room-full"
            else -> null
        }
        if (error != null) {
            c.send(json("join-error", "reason" to error))
            c.close()
            return
        }
        if (peer !== c) peer?.close() // the same phone came back: drop its old, dead socket
        peer = c
        peerClientId = joiningId
        peerName = msg.optString("deviceName", "Client")
        c.send(json("joined", "roomId" to roomId, "hostName" to Build.MODEL))
        setConnection("connected")
        sendMediaState()
    }

    private fun onClientLeft() {
        endCallInternal("peer-left", notifyPeer = false)
        closePeer()
        peerClientId = null
        setConnection("hosting", "client-left")
    }

    // =============================================================================================
    // Client
    // =============================================================================================

    @ReactMethod
    fun startDiscovery() = post {
        discovery.startDiscovery()
        emit("discoveryState", "active" to true)
    }

    @ReactMethod
    fun stopDiscovery() = post {
        discovery.stopDiscovery()
        emit("discoveryState", "active" to false)
    }

    @ReactMethod
    fun connectToHost(ip: String, port: Double, roomId: String) = post {
        if (role == Role.HOST) return@post emitError("busy", "Stop hosting before joining another host")
        disconnectInternal(emitIdle = false)
        role = Role.CLIENT
        target = Target(ip.trim(), port.toInt(), roomId.trim().uppercase())
        reconnectAttempt = 0
        setConnection("connecting")
        openClientSocket()
    }

    @ReactMethod
    fun disconnect() = post { disconnectInternal() }

    private fun disconnectInternal(emitIdle: Boolean = true) {
        if (role != Role.CLIENT) return
        target = null
        connectGeneration++ // forget any connect attempt still in flight
        reconnectTask?.cancel(false)
        endCallInternal("hangup", notifyPeer = true)
        peer?.send(json("leave"))
        closePeer()
        role = Role.NONE
        if (emitIdle) setConnection("idle")
    }

    private fun openClientSocket() {
        val t = target ?: return
        val generation = ++connectGeneration
        thread(name = "p2p-connect", isDaemon = true) {
            val result = runCatching { connectSocket(t.ip, t.port) } // blocking, up to 5 s
            post {
                val socket = result.getOrNull()
                if (generation != connectGeneration || target != t) { // user cancelled or retried meanwhile
                    socket?.let { runCatching { it.close() } }
                    return@post
                }
                if (socket == null) return@post onConnectFailed()
                val conn = newConnection(socket)
                peer = conn
                conn.start()
                conn.send(json("join", "roomId" to t.roomId, "clientId" to clientId, "deviceName" to Build.MODEL))
            }
        }
    }

    private fun onConnectFailed() {
        if (connectionState == "reconnecting") return scheduleReconnect()
        role = Role.NONE
        target = null
        setConnection("failed", "unreachable")
    }

    /** Automatic reconnection: every 2 s, up to 10 times, then give up. */
    private fun scheduleReconnect() {
        if (target == null) return
        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
            target = null
            role = Role.NONE
            endCallInternal("connection-lost", notifyPeer = false)
            return setConnection("disconnected", "host-lost")
        }
        reconnectAttempt++
        setConnection("reconnecting", "host-lost", reconnectAttempt)
        reconnectTask = schedule(RECONNECT_DELAY_MS) { openClientSocket() }
    }

    private fun onJoined(msg: JSONObject) {
        if (role != Role.CLIENT) return
        val wasReconnecting = connectionState == "reconnecting"
        reconnectAttempt = 0
        peerName = msg.optString("hostName", "Host")
        setConnection("connected")
        val s = session ?: return
        sendMediaState()
        // The call outlived the drop: ask for a fresh media path over whatever network we have now.
        if (wasReconnecting && s.hasPeerConnection) s.createOffer(iceRestart = true)
    }

    private fun onJoinError(reason: String) {
        target = null // retrying can't fix a wrong room code or a busy host
        role = Role.NONE
        closePeer()
        endCallInternal("connection-lost", notifyPeer = false)
        setConnection("failed", reason)
    }

    private fun onHostStopped() {
        target = null
        role = Role.NONE
        closePeer()
        endCallInternal("host-stopped", notifyPeer = false)
        setConnection("disconnected", "host-stopped")
    }

    // =============================================================================================
    // Signaling plumbing (both roles)
    // =============================================================================================

    private fun newConnection(socket: Socket) = SignalingConnection(
        socket,
        onMessage = { c, msg -> post { onMessage(c, msg) } },
        onClosed = { c -> post { onConnectionClosed(c) } },
    )

    private fun onMessage(c: SignalingConnection, msg: JSONObject) {
        val type = msg.optString("type")
        if (type == "join") return onJoin(c, msg)
        if (c !== peer) return // stale socket, or a host-side socket that hasn't joined yet
        when (type) {
            "joined" -> onJoined(msg)
            "join-error" -> onJoinError(msg.optString("reason"))
            "host-stopped" -> onHostStopped()
            "leave" -> onClientLeft()
            "call-request" -> onCallRequest()
            "call-accept" -> onCallAccepted()
            "call-reject" -> endCallInternal(msg.optString("reason", "rejected"), notifyPeer = false)
            "call-end" -> endCallInternal(remoteEndReason(msg.optString("reason")), notifyPeer = false)
            "offer" -> onRemoteSdp(SessionDescription.Type.OFFER, msg.optString("sdp"))
            "answer" -> onRemoteSdp(SessionDescription.Type.ANSWER, msg.optString("sdp"))
            "ice" -> session?.addRemoteCandidate(
                IceCandidate(msg.optString("sdpMid"), msg.optInt("sdpMLineIndex"), msg.optString("candidate")),
            )
            "media-state" -> emit("remoteMedia", "audio" to msg.optBoolean("audio", true), "video" to msg.optBoolean("video", true))
            else -> Log.w(TAG, "Unknown message type: $type")
        }
    }

    /** The other phone's reason, seen from this side (their "hangup" is our "remote-hangup"). */
    private fun remoteEndReason(reason: String) = when (reason) {
        "hangup" -> "remote-hangup"
        "cancelled", "no-answer" -> "missed"
        else -> reason
    }

    /** The TCP connection died without a goodbye (Wi-Fi off, out of range, app killed). */
    private fun onConnectionClosed(c: SignalingConnection) {
        if (c !== peer) return
        peer = null
        if (callState == "outgoing" || callState == "incoming") endCallInternal("connection-lost", notifyPeer = false)
        // An active call is NOT ended here: media may still be flowing. ICE state + the grace timer decide.
        when (role) {
            Role.HOST -> setConnection("hosting", "peer-lost") // keep the room; the same client may come back
            Role.CLIENT -> {
                // Only a drop of a working connection starts a fresh series of attempts; a socket that dies
                // mid-reconnect counts against the current series (no infinite retry loop).
                if (connectionState == "connected") reconnectAttempt = 0
                connectionState = "reconnecting"
                scheduleReconnect()
            }
            Role.NONE -> Unit
        }
    }

    private fun closePeer() {
        peer?.close()
        peer = null
        peerName = null
    }

    // =============================================================================================
    // Calls
    // =============================================================================================

    @ReactMethod
    fun startVideoCall() = post {
        val p = peer
        if (role != Role.CLIENT || p == null || connectionState != "connected") {
            return@post emitError("not-connected", "Connect to a host first")
        }
        if (callState != "idle") return@post
        if (!startMedia()) return@post
        p.send(json("call-request", "deviceName" to Build.MODEL))
        setCall("outgoing")
        ringTimeout = schedule(RING_TIMEOUT_MS) {
            if (callState == "outgoing") endCallInternal("no-answer", notifyPeer = true)
        }
    }

    private fun onCallRequest() {
        if (role != Role.HOST) return
        if (callState != "idle") return peer?.send(json("call-reject", "reason" to "busy")) ?: Unit
        setCall("incoming")
    }

    @ReactMethod
    fun acceptCall() = post {
        if (callState != "incoming") return@post
        if (!startMedia()) return@post // e.g. permission missing: keep ringing so the user can fix it or decline
        peer?.send(json("call-accept"))
        setCall("connecting")
        startMediaGrace()
    }

    @ReactMethod
    fun rejectCall() = post {
        if (callState != "incoming") return@post
        peer?.send(json("call-reject", "reason" to "rejected"))
        endCallInternal("rejected", notifyPeer = false)
    }

    @ReactMethod
    fun endCall() = post {
        endCallInternal(if (callState == "outgoing") "cancelled" else "hangup", notifyPeer = true)
    }

    private fun onCallAccepted() {
        if (role != Role.CLIENT || callState != "outgoing") return
        ringTimeout?.cancel(false)
        setCall("connecting")
        session?.createOffer()
        startMediaGrace()
    }

    private fun onRemoteSdp(type: SessionDescription.Type, sdp: String) {
        val s = session
        if (s == null || !s.hasPeerConnection) {
            // The other phone thinks a call exists but we already ended it (e.g. our grace timer ran out).
            peer?.send(json("call-end", "reason" to "connection-lost"))
            return
        }
        s.setRemoteDescription(type, sdp)
    }

    /** Camera + microphone + PeerConnection + audio mode + foreground service. False if anything failed. */
    private fun startMedia(): Boolean {
        if (session != null) return true
        if (!hasMediaPermissions()) {
            emitError("permission-denied", "Camera and microphone permissions are required for a video call")
            return false
        }
        val f = factory ?: createFactory().also { factory = it }
        lateinit var s: RtcSession
        s = RtcSession(reactContext, f, object : RtcSession.Listener {
            // Each callback checks `session === s` so a late callback from an old call can't touch a new one.
            override fun onLocalDescription(sdp: SessionDescription) = post {
                if (session === s) peer?.send(json(sdp.type.canonicalForm(), "sdp" to sdp.description))
            }

            override fun onLocalCandidate(candidate: IceCandidate) = post {
                if (session === s) {
                    peer?.send(
                        json("ice", "sdpMid" to candidate.sdpMid, "sdpMLineIndex" to candidate.sdpMLineIndex, "candidate" to candidate.sdp),
                    )
                }
            }

            override fun onIceConnectionChange(state: IceConnectionState) = post { if (session === s) onIceState(state) }

            override fun onRemoteDescriptionApplied() = post {
                if (session !== s) return@post
                s.flushPendingCandidates()
                if (role == Role.HOST) s.createAnswer() // the Host only ever receives offers
            }

            override fun onError(message: String) = post { emitError("media", message) }
        })
        try {
            s.startLocalMedia(startInBackground = appInBackground)
            s.createPeerConnection()
        } catch (e: Exception) {
            s.release()
            emitError("media", e.message ?: "Could not start the camera or microphone")
            return false
        }
        session = s
        audio.start()
        CallService.start(reactContext)
        keepScreenOn(true)
        emitLocalMedia()
        return true
    }

    private fun onIceState(state: IceConnectionState) {
        Log.i(TAG, "ICE connection state: $state")
        when (state) {
            IceConnectionState.CONNECTED, IceConnectionState.COMPLETED -> {
                mediaGrace?.cancel(false)
                mediaGrace = null
                if (callState != "active") setCall("active")
                sendMediaState()
            }
            IceConnectionState.DISCONNECTED -> if (callState == "active") {
                setCall("reconnecting")
                startMediaGrace()
            }
            IceConnectionState.FAILED -> {
                if (callState == "active") setCall("reconnecting")
                startMediaGrace()
                // Only the Client makes offers. If signaling is up, look for a new network path right away.
                if (role == Role.CLIENT && peer != null && connectionState == "connected") session?.createOffer(iceRestart = true)
            }
            else -> Unit
        }
    }

    /** A call may sit in connecting/reconnecting for at most MEDIA_GRACE_MS before it's ended. */
    private fun startMediaGrace() {
        if (mediaGrace != null) return
        mediaGrace = schedule(MEDIA_GRACE_MS) {
            mediaGrace = null
            if (callState == "connecting" || callState == "reconnecting") endCallInternal("connection-lost", notifyPeer = true)
        }
    }

    /** The single exit path for every call. Releases everything, then tells JS why. */
    private fun endCallInternal(reason: String, notifyPeer: Boolean) {
        if (callState == "idle" && session == null) return
        if (notifyPeer) peer?.send(json("call-end", "reason" to reason))
        ringTimeout?.cancel(false)
        ringTimeout = null
        mediaGrace?.cancel(false)
        mediaGrace = null
        session?.release()
        session = null
        audio.stop()
        CallService.stop(reactContext)
        keepScreenOn(false)
        setCall("idle", reason)
    }

    // ---- in-call controls ----------------------------------------------------------------------

    @ReactMethod
    fun toggleMicrophone() = post {
        session?.let { it.setMicEnabled(!it.micEnabled); mediaChanged() }
    }

    @ReactMethod
    fun toggleCamera() = post {
        session?.let { it.setCameraEnabled(!it.cameraEnabled); mediaChanged() }
    }

    @ReactMethod
    fun switchCamera() = post {
        session?.switchCamera { post { emitLocalMedia() } }
    }

    private fun onAudioInterruption(interrupted: Boolean) {
        val s = session ?: return
        s.setAudioInterrupted(interrupted)
        emit("audioInterruption", "interrupted" to interrupted)
        sendMediaState()
    }

    private fun mediaChanged() {
        emitLocalMedia()
        sendMediaState()
    }

    private fun emitLocalMedia() {
        val s = session ?: return
        emit("localMedia", "audio" to s.micEnabled, "video" to s.cameraEnabled, "frontCamera" to s.frontCamera, "sendingVideo" to s.sendingVideo)
    }

    /** Tells the other phone whether to show our video and a "muted" badge. */
    private fun sendMediaState() {
        val s = session ?: return
        peer?.send(json("media-state", "audio" to s.sendingAudio, "video" to s.sendingVideo))
    }

    // =============================================================================================
    // Lifecycle
    // =============================================================================================

    override fun onHostResume() = post {
        appInBackground = false
        session?.setBackground(false)
        mediaChanged()
    }

    /** Camera pauses in the background (Android forbids background camera use); audio continues via CallService. */
    override fun onHostPause() = post {
        appInBackground = true
        session?.setBackground(true)
        mediaChanged()
    }

    override fun onHostDestroy() = post { shutdown("app-closed") }

    /** React Native is tearing the module down (app exit or JS reload): release absolutely everything. */
    override fun invalidate() {
        reactContext.removeLifecycleEventListener(this)
        post {
            shutdown("app-closed")
            factory?.dispose()
            factory = null
        }
        callThread.shutdown() // finishes the task above, then the thread exits
        super.invalidate()
    }

    private fun shutdown(reason: String) {
        endCallInternal(reason, notifyPeer = true)
        stopServerInternal()
        disconnectInternal()
        discovery.stopDiscovery()
    }

    // Required by NativeEventEmitter on the JS side; events are emitted regardless.
    @ReactMethod
    fun addListener(eventName: String) = Unit

    @ReactMethod
    fun removeListeners(count: Double) = Unit

    // =============================================================================================
    // Helpers
    // =============================================================================================

    private fun setConnection(state: String, reason: String? = null, attempt: Int = 0) {
        connectionState = state
        emit(
            "connectionState",
            "state" to state, "role" to role.name.lowercase(), "peerName" to peerName, "reason" to reason, "attempt" to attempt,
        )
    }

    private fun setCall(state: String, reason: String? = null) {
        callState = state
        emit("callState", "state" to state, "reason" to reason, "peerName" to peerName)
    }

    private fun emit(type: String, vararg fields: Pair<String, Any?>) {
        val map = Arguments.createMap()
        map.putString("type", type)
        for ((key, value) in fields) {
            when (value) {
                null -> map.putNull(key)
                is String -> map.putString(key, value)
                is Boolean -> map.putBoolean(key, value)
                is Int -> map.putInt(key, value)
                is List<*> -> map.putArray(key, Arguments.createArray().apply { value.forEach { pushString(it.toString()) } })
                else -> map.putString(key, value.toString())
            }
        }
        if (reactContext.hasActiveReactInstance()) reactContext.emitDeviceEvent(EVENT, map)
    }

    private fun emitError(code: String, message: String) {
        Log.w(TAG, "$code: $message")
        emit("error", "code" to code, "message" to message)
    }

    private fun post(block: () -> Unit) {
        try {
            callThread.execute { guarded(block) }
        } catch (e: RejectedExecutionException) {
            // Module already invalidated: nothing left to do.
        }
    }

    private fun schedule(delayMs: Long, block: () -> Unit): ScheduledFuture<*> =
        callThread.schedule(Runnable { guarded(block) }, delayMs, TimeUnit.MILLISECONDS)

    private fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error", e)
            emitError("internal", e.message ?: e.toString())
        }
    }

    private fun hasMediaPermissions() = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).all {
        ContextCompat.checkSelfPermission(reactContext, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun keepScreenOn(on: Boolean) {
        val activity = reactContext.currentActivity ?: return
        activity.runOnUiThread {
            if (on) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    private fun createFactory(): PeerConnectionFactory {
        if (!webRtcInitialized) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(reactContext.applicationContext).createInitializationOptions(),
            )
            webRtcInitialized = true
        }
        val egl = Rtc.eglBase.eglBaseContext
        val adm = JavaAudioDeviceModule.builder(reactContext.applicationContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()
        val f = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl))
            .createPeerConnectionFactory()
        adm.release() // the factory holds its own reference
        return f
    }

    companion object {
        const val NAME = "P2PCall"

        @Volatile private var webRtcInitialized = false // PeerConnectionFactory.initialize must run once per process

        private val random = SecureRandom()

        /** 6 characters, no look-alikes (0/O, 1/I), easy to read out loud. */
        fun newRoomId(): String {
            val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            return (1..6).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        }

        private fun json(type: String, vararg fields: Pair<String, Any?>): JSONObject =
            JSONObject().put("type", type).apply { for ((key, value) in fields) put(key, value) }
    }
}
