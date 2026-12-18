import React from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { describeReason } from '../messages';
import { useCall } from '../state/CallProvider';
import { Button, Card, colors, Notice, Screen, StatusPill, text } from '../ui/kit';

export function HostScreen() {
  const { state, actions } = useCall();
  const { server, connection } = state;
  const running = server !== null;

  const status =
    connection === 'connected'
      ? `Client connected: ${state.peerName ?? 'unknown'}`
      : running
      ? 'Waiting for a client…'
      : 'Server stopped';

  const notice = state.error?.message ?? describeReason(state.callEndReason);
  const connectionNote = connection === 'hosting' ? describeReason(state.connectionReason) : null;

  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content}>
        <Text style={text.title}>Host</Text>
        <View style={styles.row}>
          <StatusPill state={running ? connection : 'idle'} label={status} />
        </View>
        {connectionNote ? <Text style={[text.muted, styles.note]}>{connectionNote}</Text> : null}
        {notice ? <Notice text={notice} tone={state.error ? 'error' : 'info'} onDismiss={actions.dismissNotice} /> : null}

        {running ? (
          <Card>
            <Text style={text.muted}>Room code</Text>
            <Text style={styles.room} selectable accessibilityLabel={`Room code ${server.roomId.split('').join(' ')}`}>
              {server.roomId}
            </Text>
            <Text style={[text.muted, styles.label]}>Host address (type this on the Client if it isn't found)</Text>
            {server.ips.length > 0 ? (
              server.ips.map(ip => (
                <Text key={ip} style={text.mono} selectable>
                  {ip}:{server.port}
                </Text>
              ))
            ) : (
              <Text style={text.body}>No Wi-Fi address found. Connect to Wi-Fi or turn on the hotspot.</Text>
            )}
            <Text style={[text.muted, styles.label]}>Device: {server.deviceName}</Text>
          </Card>
        ) : (
          <Card>
            <Text style={text.body}>
              Starting the server opens a local signaling port, creates a room code and advertises this phone on the
              network so the Client can find it.
            </Text>
          </Card>
        )}

        {running ? (
          <Button title="Stop server" color={colors.red} onPress={actions.stopServer} />
        ) : (
          <Button title="Start server" onPress={actions.startServer} />
        )}
        <Button
          title="Back"
          color={colors.card}
          onPress={() => {
            actions.stopServer();
            actions.setMode('home');
          }}
        />
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  content: { padding: 20 },
  row: { marginTop: 12 },
  note: { marginTop: 8 },
  room: { color: colors.text, fontSize: 44, fontWeight: '800', letterSpacing: 6, marginVertical: 6 },
  label: { marginTop: 12, marginBottom: 4 },
});
