/**
 * <VideoView/> renders a WebRTC video track with the native P2PVideoView
 * (android/.../call/VideoViewManager.kt, an org.webrtc.SurfaceViewRenderer).
 */
import { requireNativeComponent, type ViewProps } from 'react-native';

type Props = ViewProps & {
  streamType: 'local' | 'remote';
  /** Mirror horizontally (use for the front camera self-view). */
  mirror?: boolean;
  /** Draw above another video view (the small self-view over the full-screen remote video). */
  overlay?: boolean;
  objectFit?: 'cover' | 'contain';
};

export const VideoView = requireNativeComponent<Props>('P2PVideoView');
