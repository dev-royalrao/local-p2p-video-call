package com.localp2pvideocall.call

import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.annotations.ReactProp
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.WeakHashMap

/** One OpenGL context shared by the camera, the video codecs and every renderer. */
object Rtc {
    // ponytail: lives for the whole process (a few KB); creating/destroying it per call buys nothing.
    val eglBase: EglBase by lazy { EglBase.create() }
}

/**
 * A fixed "socket" that a WebRTC track can stay plugged into while React views come and go.
 * The track sends frames to the proxy; the proxy forwards them to whichever renderer is on screen.
 * So the call code never needs to know about views, and views never need to know about the call.
 */
class ProxyVideoSink : VideoSink {
    private var target: VideoSink? = null

    @Synchronized fun attach(sink: VideoSink) {
        target = sink
    }

    /** Only detaches if [sink] is still the current target (a newer view may already have taken over). */
    @Synchronized fun detach(sink: VideoSink) {
        if (target === sink) target = null
    }

    @Synchronized override fun onFrame(frame: VideoFrame) {
        target?.onFrame(frame)
    }
}

object VideoSinks {
    val local = ProxyVideoSink()
    val remote = ProxyVideoSink()
}

/**
 * Native UI component <P2PVideoView streamType="local|remote" mirror overlay objectFit />.
 */
class VideoViewManager : SimpleViewManager<SurfaceViewRenderer>() {
    private val attached = WeakHashMap<SurfaceViewRenderer, ProxyVideoSink>()

    override fun getName() = NAME

    override fun createViewInstance(reactContext: ThemedReactContext): SurfaceViewRenderer =
        SurfaceViewRenderer(reactContext).apply {
            init(Rtc.eglBase.eglBaseContext, null)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            setEnableHardwareScaler(true)
        }

    @ReactProp(name = "streamType")
    fun setStreamType(view: SurfaceViewRenderer, streamType: String?) {
        attached.remove(view)?.detach(view)
        val proxy = when (streamType) {
            "local" -> VideoSinks.local
            "remote" -> VideoSinks.remote
            else -> return
        }
        proxy.attach(view)
        attached[view] = proxy
    }

    @ReactProp(name = "mirror", defaultBoolean = false)
    fun setMirror(view: SurfaceViewRenderer, mirror: Boolean) = view.setMirror(mirror)

    /** Needed for the small self-view drawn on top of the full-screen remote video (two SurfaceViews). */
    @ReactProp(name = "overlay", defaultBoolean = false)
    fun setOverlay(view: SurfaceViewRenderer, overlay: Boolean) = view.setZOrderMediaOverlay(overlay)

    @ReactProp(name = "objectFit")
    fun setObjectFit(view: SurfaceViewRenderer, fit: String?) = view.setScalingType(
        if (fit == "contain") RendererCommon.ScalingType.SCALE_ASPECT_FIT else RendererCommon.ScalingType.SCALE_ASPECT_FILL,
    )

    override fun onDropViewInstance(view: SurfaceViewRenderer) {
        attached.remove(view)?.detach(view)
        view.release() // frees the renderer's GL thread and surface
        super.onDropViewInstance(view)
    }

    companion object {
        const val NAME = "P2PVideoView"
    }
}
