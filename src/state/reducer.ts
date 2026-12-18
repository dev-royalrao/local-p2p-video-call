/**
 * The whole UI state, derived from native events. A pure function (no React, no native calls),
 * so it is easy to test: see __tests__/reducer.test.ts.
 */
import type { CallState, ConnectionState, P2PEvent } from '../native/P2PCall';

export type Mode = 'home' | 'host' | 'client';

export interface DiscoveredHost {
  name: string;
  ip: string;
  port: number;
  roomId: string;
}

export interface MediaState {
  audio: boolean;
  video: boolean;
}

export interface State {
  mode: Mode;
  connection: ConnectionState;
  connectionReason: string | null;
  reconnectAttempt: number;
  peerName: string | null;
  server: { roomId: string; port: number; ips: string[]; deviceName: string } | null;
  discovering: boolean;
  hosts: DiscoveredHost[];
  call: CallState;
  /** Why the last call ended; shown once as a notice, then dismissed. */
  callEndReason: string | null;
  local: MediaState & { frontCamera: boolean; sendingVideo: boolean };
  remote: MediaState;
  audioInterrupted: boolean;
  error: { code: string; message: string } | null;
}

export type Action =
  | { type: 'setMode'; mode: Mode }
  | { type: 'dismissNotice' }
  | { type: 'native'; event: P2PEvent };

const freshLocal = { audio: true, video: true, frontCamera: true, sendingVideo: true };
const freshRemote = { audio: true, video: true };

export const initialState: State = {
  mode: 'home',
  connection: 'idle',
  connectionReason: null,
  reconnectAttempt: 0,
  peerName: null,
  server: null,
  discovering: false,
  hosts: [],
  call: 'idle',
  callEndReason: null,
  local: freshLocal,
  remote: freshRemote,
  audioInterrupted: false,
  error: null,
};

export function reducer(state: State, action: Action): State {
  switch (action.type) {
    case 'setMode':
      return { ...state, mode: action.mode, error: null, callEndReason: null };
    case 'dismissNotice':
      return { ...state, error: null, callEndReason: null };
    case 'native':
      return onNativeEvent(state, action.event);
  }
}

function onNativeEvent(state: State, e: P2PEvent): State {
  switch (e.type) {
    case 'serverStarted':
      return { ...state, server: { roomId: e.roomId, port: e.port, ips: e.ips, deviceName: e.deviceName } };
    case 'serverStopped':
      return { ...state, server: null };
    case 'connectionState':
      return {
        ...state,
        connection: e.state,
        connectionReason: e.reason,
        reconnectAttempt: e.attempt,
        peerName: e.peerName,
      };
    case 'discoveryState':
      return { ...state, discovering: e.active, hosts: e.active ? [] : state.hosts };
    case 'hostFound': {
      const host = { name: e.name, ip: e.ip, port: e.port, roomId: e.roomId };
      return { ...state, hosts: [...state.hosts.filter(h => h.name !== e.name), host] };
    }
    case 'hostLost':
      return { ...state, hosts: state.hosts.filter(h => h.name !== e.name) };
    case 'callState':
      if (e.state === 'idle') {
        // Call over: reset media flags so the next call starts clean.
        return {
          ...state,
          call: 'idle',
          callEndReason: e.reason,
          local: freshLocal,
          remote: freshRemote,
          audioInterrupted: false,
        };
      }
      return {
        ...state,
        call: e.state,
        callEndReason: null,
        peerName: e.peerName ?? state.peerName,
      };
    case 'localMedia':
      return {
        ...state,
        local: { audio: e.audio, video: e.video, frontCamera: e.frontCamera, sendingVideo: e.sendingVideo },
      };
    case 'remoteMedia':
      return { ...state, remote: { audio: e.audio, video: e.video } };
    case 'audioInterruption':
      return { ...state, audioInterrupted: e.interrupted };
    case 'error':
      return { ...state, error: { code: e.code, message: e.message } };
  }
}
