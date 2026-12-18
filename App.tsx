/**
 * Local P2P Video Call
 *
 * Screen routing is plain state: the call state (from native) wins over the mode the user picked.
 * No navigation library needed for five screens.
 */
import React, { useEffect } from 'react';
import { BackHandler, StatusBar } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { CallScreen } from './src/screens/CallScreen';
import { ClientScreen } from './src/screens/ClientScreen';
import { HomeScreen } from './src/screens/HomeScreen';
import { HostScreen } from './src/screens/HostScreen';
import { IncomingCallScreen } from './src/screens/IncomingCallScreen';
import { CallProvider, useCall } from './src/state/CallProvider';

function Router() {
  const { state, actions } = useCall();
  const inCall = state.call !== 'idle' && state.call !== 'incoming';

  // Android back button: never drop a call by accident; otherwise go back to Home.
  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      if (state.call !== 'idle') {
        return true; // use the End / Decline buttons instead
      }
      if (state.mode === 'host') {
        actions.stopServer();
      } else if (state.mode === 'client') {
        actions.disconnect();
      } else {
        return false; // Home: let Android close the app
      }
      actions.setMode('home');
      return true;
    });
    return () => sub.remove();
  }, [state.call, state.mode, actions]);

  if (state.call === 'incoming') {
    return <IncomingCallScreen />;
  }
  if (inCall) {
    return <CallScreen />;
  }
  switch (state.mode) {
    case 'host':
      return <HostScreen />;
    case 'client':
      return <ClientScreen />;
    default:
      return <HomeScreen />;
  }
}

export default function App() {
  return (
    <SafeAreaProvider>
      <StatusBar barStyle="light-content" />
      <CallProvider>
        <Router />
      </CallProvider>
    </SafeAreaProvider>
  );
}
