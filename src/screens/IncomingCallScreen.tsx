import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { useCall } from '../state/CallProvider';
import { Button, colors, Notice, Screen, text } from '../ui/kit';

export function IncomingCallScreen() {
  const { state, actions } = useCall();
  const caller = state.peerName ?? 'The client';
  return (
    <Screen>
      <View style={styles.center}>
        <View style={styles.avatar}>
          <Text style={styles.avatarText}>{caller.slice(0, 1).toUpperCase()}</Text>
        </View>
        <Text style={[text.title, styles.centerText]}>{caller}</Text>
        <Text style={[text.muted, styles.centerText]}>is video calling you</Text>
        {state.error ? <Notice text={state.error.message} tone="error" onDismiss={actions.dismissNotice} /> : null}
      </View>
      <View style={styles.actions}>
        <Button title="Decline" color={colors.red} style={styles.action} onPress={actions.rejectCall} />
        <Button title="Accept" color={colors.green} style={styles.action} onPress={actions.acceptCall} />
      </View>
    </Screen>
  );
}

const styles = StyleSheet.create({
  center: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24 },
  centerText: { textAlign: 'center', marginTop: 6 },
  avatar: {
    width: 110,
    height: 110,
    borderRadius: 55,
    backgroundColor: colors.primary,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 18,
  },
  avatarText: { color: '#fff', fontSize: 48, fontWeight: '700' },
  actions: { flexDirection: 'row', gap: 16, padding: 24 },
  action: { flex: 1, paddingVertical: 18 },
});
