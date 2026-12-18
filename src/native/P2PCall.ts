/**
 * Typed bridge to the Kotlin native module (android/.../call/CallModule.kt).
 *
 * Every method is fire-and-forget. Results and state changes come back as events
 * on a single channel, "P2PCallEvent", so the native side stays the single source of truth.
 */
import { NativeEventEmitter, NativeModules } from 'react-native';

export type Role = 'none' | 'host' | 'client';

export type ConnectionState =
  | 'idle'
  | 'hosting' // Host: server running, waiting for a client
  | 'connecting' // Client: first attempt in progress
  | 'connected'
  | 'reconnecting' // Client: connection dropped, retrying automatically
  | 'disconnected' // gave up, or the host stopped
  | 'failed'; // could not connect (wrong IP, wrong room, host busy)

export type CallState =
  | 'idle'
  | 'outgoing' // Client: ringing the host
  | 'incoming' // Host: someone is calling
  | 'connecting' // accepted, WebRTC negotiating
  | 'active'
  | 'reconnecting'; // media path lost, trying to recover

export type P2PEvent =
  | { type: 'serverStarted'; roomId: string; port: number; ips: string[]; deviceName: string }
  | { type: 'serverStopped' }
  | {
      type: 'connectionState';
      state: ConnectionState;
      role: Role;
      peerName: string | null;
      reason: string | null;
      attempt: number;
    }
  | { type: 'discoveryState'; active: boolean }
  | { type: 'hostFound'; name: string; ip: string; port: number; roomId: string }
  | { type: 'hostLost'; name: string }
  | { type: 'callState'; state: CallState; reason: string | null; peerName: string | null }
  | { type: 'localMedia'; audio: boolean; video: boolean; frontCamera: boolean; sendingVideo: boolean }
  | { type: 'remoteMedia'; audio: boolean; video: boolean }
  | { type: 'audioInterruption'; interrupted: boolean }
  | { type: 'error'; code: string; message: string };

interface P2PCallNative {
  startLocalServer(): void;
  stopLocalServer(): void;
  startDiscovery(): void;
  stopDiscovery(): void;
  connectToHost(ip: string, port: number, roomId: string): void;
  disconnect(): void;
  startVideoCall(): void;
  acceptCall(): void;
  rejectCall(): void;
  endCall(): void;
  toggleMicrophone(): void;
  toggleCamera(): void;
  switchCamera(): void;
}

const native = NativeModules.P2PCall as P2PCallNative | undefined;
if (!native) {
  throw new Error('P2PCall native module not found. This app runs on Android only; rebuild the native app.');
}

export const P2PCall: P2PCallNative = native;

const emitter = new NativeEventEmitter(NativeModules.P2PCall);

/** Subscribe to native events. Returns the unsubscribe function. */
export function subscribe(listener: (event: P2PEvent) => void): () => void {
  const subscription = emitter.addListener('P2PCallEvent', event => listener(event as P2PEvent));
  return () => subscription.remove();
}

export const DEFAULT_PORT = 8890;
