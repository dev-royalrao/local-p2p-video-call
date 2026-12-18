/**
 * App-wide call state + actions.
 *
 * The native event subscription lives HERE, once, for the lifetime of the app. Screens never
 * subscribe themselves, so navigating back and forth can't stack up duplicate listeners.
 */
import React, { createContext, useContext, useEffect, useMemo, useReducer } from 'react';
import { P2PCall, subscribe } from '../native/P2PCall';
import { ensureCallPermissions } from '../permissions';
import { initialState, reducer, type Mode, type State } from './reducer';

function useCallStore() {
  const [state, dispatch] = useReducer(reducer, initialState);

  useEffect(() => subscribe(event => dispatch({ type: 'native', event })), []);

  const actions = useMemo(
    () => ({
      setMode: (mode: Mode) => dispatch({ type: 'setMode', mode }),
      dismissNotice: () => dispatch({ type: 'dismissNotice' }),

      // Host
      startServer: () => P2PCall.startLocalServer(),
      stopServer: () => P2PCall.stopLocalServer(),

      // Client
      startDiscovery: () => P2PCall.startDiscovery(),
      stopDiscovery: () => P2PCall.stopDiscovery(),
      connect: (ip: string, port: number, roomId: string) => P2PCall.connectToHost(ip, port, roomId),
      disconnect: () => P2PCall.disconnect(),

      // Call: permissions are asked right before they are needed, never at app start.
      startCall: async () => {
        if (await ensureCallPermissions()) {
          P2PCall.startVideoCall();
        }
      },
      acceptCall: async () => {
        if (await ensureCallPermissions()) {
          P2PCall.acceptCall();
        }
        // If refused, the call keeps ringing: the user can open Settings and accept, or decline.
      },
      rejectCall: () => P2PCall.rejectCall(),
      endCall: () => P2PCall.endCall(),
      toggleMicrophone: () => P2PCall.toggleMicrophone(),
      toggleCamera: () => P2PCall.toggleCamera(),
      switchCamera: () => P2PCall.switchCamera(),
    }),
    [],
  );

  return { state, actions };
}

type Store = ReturnType<typeof useCallStore>;
const CallContext = createContext<Store | null>(null);

export function CallProvider({ children }: { children: React.ReactNode }) {
  const store = useCallStore();
  return <CallContext.Provider value={store}>{children}</CallContext.Provider>;
}

export function useCall(): Store {
  const store = useContext(CallContext);
  if (!store) {
    throw new Error('useCall must be used inside <CallProvider>');
  }
  return store;
}

export type { State };
