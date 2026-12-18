package com.localp2pvideocall.call

import android.content.Context
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

private const val TAG = "P2PRtcSession"
private const val STREAM_ID = "p2p-stream"
private const val CAPTURE_WIDTH = 1280
private const val CAPTURE_HEIGHT = 720
private const val CAPTURE_FPS = 30

/**
 * One call's worth of WebRTC: camera + microphone tracks and the PeerConnection.
 * Created when a call starts, [release]d when it ends; nothing survives between calls
 * except the PeerConnectionFactory, which the owner keeps.
 *
 * All public methods are called from CallModule's single "call thread".
 * [Listener] callbacks come from WebRTC's internal threads; the listener moves them back.
 */
class RtcSession(
    private val context: Context,
    private val factory: PeerConnectionFactory,
    private val listener: Listener,
) {
    interface Listener {
        fun onLocalDescription(sdp: SessionDescription)
        fun onLocalCandidate(candidate: IceCandidate)
        fun onIceConnectionChange(state: PeerConnection.IceConnectionState)
        fun onRemoteDescriptionApplied()
        fun onError(message: String)
    }

    private var capturer: CameraVideoCapturer? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var localVideo: VideoTrack? = null
    private var localAudio: AudioTrack? = null
    @Volatile private var remoteVideo: VideoTrack? = null
    @Volatile private var remoteAudio: AudioTrack? = null
    private var pc: PeerConnection? = null

    // Remote ICE candidates can arrive before setRemoteDescription() has finished; they wait here.
    private val pendingCandidates = mutableListOf<IceCandidate>()
    private var remoteDescriptionReady = false

    /** What the user chose with the buttons. */
    var micEnabled = true
        private set
    var cameraEnabled = true
        private set
    @Volatile var frontCamera = true
        private set

    /** Set by the lifecycle (app in background) and by audio interruptions (e.g. a phone call). */
    private var inBackground = false
    @Volatile private var audioInterrupted = false
    private var capturing = false

    val hasPeerConnection get() = pc != null
    val sendingVideo get() = cameraEnabled && !inBackground
    val sendingAudio get() = micEnabled && !audioInterrupted

    // ---- local media -------------------------------------------------------------------------

    fun startLocalMedia(startInBackground: Boolean) {
        if (localVideo != null) return
        inBackground = startInBackground
        val enumerator = if (Camera2Enumerator.isSupported(context)) Camera2Enumerator(context) else Camera1Enumerator(true)
        val names = enumerator.deviceNames
        val name = names.firstOrNull { enumerator.isFrontFacing(it) } ?: names.firstOrNull()
            ?: throw IllegalStateException("This device has no camera")
        frontCamera = enumerator.isFrontFacing(name)

        val cap = enumerator.createCapturer(name, cameraEvents)
            ?: throw IllegalStateException("Could not open the camera")
        val helper = SurfaceTextureHelper.create("p2p-capture", Rtc.eglBase.eglBaseContext)
        val vSource = factory.createVideoSource(false)
        cap.initialize(helper, context.applicationContext, vSource.capturerObserver)
        capturer = cap
        surfaceHelper = helper
        videoSource = vSource
        localVideo = factory.createVideoTrack("video0", vSource).apply { addSink(VideoSinks.local) }

        // Default constraints keep WebRTC's software echo cancellation, noise suppression and gain control on.
        val aSource = factory.createAudioSource(MediaConstraints())
        audioSource = aSource
        localAudio = factory.createAudioTrack("audio0", aSource)

        micEnabled = true
        cameraEnabled = true
        updateCapture()
        applyAudio()
    }

    fun setMicEnabled(enabled: Boolean) {
        micEnabled = enabled
        applyAudio()
    }

    fun setCameraEnabled(enabled: Boolean) {
        cameraEnabled = enabled
        updateCapture()
    }

    fun setBackground(background: Boolean) {
        inBackground = background
        updateCapture()
    }

    fun setAudioInterrupted(interrupted: Boolean) {
        audioInterrupted = interrupted
        applyAudio()
    }

    fun switchCamera(onSwitched: (Boolean) -> Unit) {
        val cap = capturer ?: return
        if (!capturing) {
            listener.onError("Turn the camera on before switching cameras")
            return
        }
        cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                frontCamera = isFrontCamera
                onSwitched(isFrontCamera)
            }

            override fun onCameraSwitchError(errorDescription: String) =
                listener.onError("Could not switch camera: $errorDescription")
        })
    }

    /**
     * Turning the camera "off" really stops the capturer (camera LED off, camera free for other apps),
     * and disables the track so the peer receives black frames instead of a frozen picture.
     */
    private fun updateCapture() {
        val cap = capturer ?: return
        val shouldCapture = sendingVideo
        if (shouldCapture && !capturing) {
            cap.startCapture(CAPTURE_WIDTH, CAPTURE_HEIGHT, CAPTURE_FPS)
            capturing = true
        } else if (!shouldCapture && capturing) {
            try {
                cap.stopCapture()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            capturing = false
        }
        localVideo?.setEnabled(shouldCapture)
    }

    private fun applyAudio() {
        localAudio?.setEnabled(sendingAudio)
        remoteAudio?.setEnabled(!audioInterrupted) // don't play the other side over the phone app
    }

    // ---- peer connection ---------------------------------------------------------------------

    fun createPeerConnection() {
        if (pc != null) return
        // No ICE servers at all: no STUN, no TURN. Only "host" candidates (this phone's own LAN IPs)
        // are gathered, which is exactly what two phones on the same Wi-Fi / hotspot need.
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            // Keep gathering after the first connection so a changed network can be picked up by an ICE restart.
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val peer = factory.createPeerConnection(config, pcObserver)
            ?: throw IllegalStateException("Could not create the WebRTC PeerConnection")
        localAudio?.let { peer.addTrack(it, listOf(STREAM_ID)) }
        localVideo?.let { peer.addTrack(it, listOf(STREAM_ID)) }
        pc = peer
    }

    /** Called by the caller (Client). [iceRestart] = renegotiate network paths after a disconnect. */
    fun createOffer(iceRestart: Boolean = false) {
        val constraints = MediaConstraints()
        if (iceRestart) {
            constraints.mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            remoteDescriptionReady = false // the answer will carry new ICE credentials
        }
        pc?.createOffer(sdpCreated, constraints)
    }

    /** Called by the callee (Host) once the offer is applied. */
    fun createAnswer() {
        pc?.createAnswer(sdpCreated, MediaConstraints())
    }

    fun setRemoteDescription(type: SessionDescription.Type, sdp: String) {
        val peer = pc ?: return
        remoteDescriptionReady = false
        peer.setRemoteDescription(object : SdpAdapter("setRemoteDescription") {
            override fun onSetSuccess() = listener.onRemoteDescriptionApplied()
        }, SessionDescription(type, sdp))
    }

    /** Called (on the call thread) after [Listener.onRemoteDescriptionApplied]. */
    fun flushPendingCandidates() {
        remoteDescriptionReady = true
        pendingCandidates.forEach { pc?.addIceCandidate(it) }
        pendingCandidates.clear()
    }

    fun addRemoteCandidate(candidate: IceCandidate) {
        if (remoteDescriptionReady) pc?.addIceCandidate(candidate) else pendingCandidates.add(candidate)
    }

    // ---- teardown ----------------------------------------------------------------------------

    /** Releases camera, microphone, tracks and the PeerConnection. Safe to call more than once. */
    fun release() {
        remoteVideo?.removeSink(VideoSinks.remote)
        localVideo?.removeSink(VideoSinks.local)
        remoteVideo = null
        remoteAudio = null

        try {
            capturer?.stopCapture()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        capturing = false

        val peer = pc
        if (peer != null) {
            peer.dispose() // also disposes the local tracks it was sending (RtpSender owns them)
        } else {
            localVideo?.dispose() // never handed to a PeerConnection (e.g. call rejected)
            localAudio?.dispose()
        }
        pc = null
        localVideo = null
        localAudio = null

        capturer?.dispose()
        capturer = null
        videoSource?.dispose()
        videoSource = null
        audioSource?.dispose()
        audioSource = null
        surfaceHelper?.dispose()
        surfaceHelper = null
        pendingCandidates.clear()
        remoteDescriptionReady = false
    }

    // ---- WebRTC callbacks --------------------------------------------------------------------

    private val sdpCreated = object : SdpAdapter("createOffer/Answer") {
        override fun onCreateSuccess(sdp: SessionDescription) {
            pc?.setLocalDescription(object : SdpAdapter("setLocalDescription") {
                override fun onSetSuccess() = listener.onLocalDescription(sdp)
            }, sdp)
        }
    }

    private val pcObserver = object : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) = listener.onLocalCandidate(candidate)
        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) =
            listener.onIceConnectionChange(newState)

        override fun onTrack(transceiver: RtpTransceiver) {
            when (val track = transceiver.receiver.track()) {
                is VideoTrack -> {
                    remoteVideo = track
                    track.addSink(VideoSinks.remote)
                }
                is AudioTrack -> {
                    remoteAudio = track
                    track.setEnabled(!audioInterrupted)
                }
            }
        }

        override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(dataChannel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    private val cameraEvents = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(errorDescription: String) = listener.onError("Camera error: $errorDescription")
        override fun onCameraDisconnected() = listener.onError("The camera was taken by another app")
        override fun onCameraFreezed(errorDescription: String) {
            Log.w(TAG, "Camera frozen: $errorDescription")
        }
        override fun onCameraOpening(cameraName: String) = Unit
        override fun onFirstFrameAvailable() = Unit
        override fun onCameraClosed() = Unit
    }

    private open inner class SdpAdapter(private val step: String) : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) = listener.onError("$step failed: $error")
        override fun onSetFailure(error: String) = listener.onError("$step failed: $error")
    }
}
