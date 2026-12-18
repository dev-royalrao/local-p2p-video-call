import React, { useEffect, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { describeReason } from '../messages';
import { DEFAULT_PORT } from '../native/P2PCall';
import { useCall } from '../state/CallProvider';
import { Button, Card, colors, Notice, Screen, StatusPill, text } from '../ui/kit';

const IPV4 = /^(25[0-5]|2[0-4]\d|1?\d?\d)(\.(25[0-5]|2[0-4]\d|1?\d?\d)){3}$/;

export function ClientScreen() {
  const { state, actions } = useCall();
  const { connection } = state;
  const [ip, setIp] = useState('');
  const [port, setPort] = useState(String(DEFAULT_PORT));
  const [room, setRoom] = useState('');

  const connected = connection === 'connected';
  const busy = connection === 'connecting' || connection === 'reconnecting';

  // Search for hosts while this screen is open and we're not connected. Cleanup stops it.
  useEffect(() => {
    if (connected || busy) {
      return;
    }
    actions.startDiscovery();
    return () => actions.stopDiscovery();
  }, [connected, busy, actions]);

  const portNumber = Number(port);
  const formValid = IPV4.test(ip.trim()) && portNumber > 0 && portNumber < 65536 && room.trim().length === 6;

  const statusLabel: Record<string, string> = {
    idle: 'Not connected',
    connecting: 'Connecting…',
    connected: `Connected to ${state.peerName ?? 'host'}`,
    reconnecting: `Reconnecting… (attempt ${state.reconnectAttempt} of 10)`,
    disconnected: 'Disconnected',
    failed: 'Connection failed',
  };

  const reason = !connected ? describeReason(state.connectionReason) : null;
  const notice = state.error?.message ?? describeReason(state.callEndReason);

  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <Text style={text.title}>Client</Text>
        <View style={styles.row}>
          <StatusPill state={connection} label={statusLabel[connection] ?? connection} />
        </View>
        {reason ? <Text style={[text.muted, styles.note]}>{reason}</Text> : null}
        {notice ? <Notice text={notice} tone={state.error ? 'error' : 'info'} onDismiss={actions.dismissNotice} /> : null}

        {connected ? (
          <Card>
            <Text style={text.h2}>Ready to call</Text>
            <Text style={text.muted}>The Host will see an incoming call and can accept or decline it.</Text>
            <Button title="Start video call" color={colors.green} onPress={actions.startCall} />
            <Button title="Disconnect" color={colors.red} onPress={actions.disconnect} />
          </Card>
        ) : busy ? (
          <Card>
            <Text style={text.body}>
              {connection === 'reconnecting'
                ? 'The connection dropped. Trying to get it back automatically…'
                : 'Connecting to the host…'}
            </Text>
            <Button title="Cancel" color={colors.red} onPress={actions.disconnect} />
          </Card>
        ) : (
          <>
            <Card>
              <Text style={text.h2}>Hosts on this network</Text>
              {state.hosts.length === 0 ? (
                <Text style={text.muted}>
                  {state.discovering ? 'Searching…' : 'Search is off.'} Make sure the other phone pressed "Start server".
                </Text>
              ) : (
                state.hosts.map(h => (
                  <Pressable
                    key={h.name}
                    accessibilityRole="button"
                    onPress={() => actions.connect(h.ip, h.port, h.roomId)}
                    style={({ pressed }) => [styles.host, pressed && styles.hostPressed]}>
                    <Text style={text.body}>{h.name}</Text>
                    <Text style={text.muted}>
                      {h.ip}:{h.port} · room {h.roomId}
                    </Text>
                  </Pressable>
                ))
              )}
            </Card>

            <Card>
              <Text style={text.h2}>Or enter the Host details</Text>
              <TextInput
                style={styles.input}
                placeholder="Host IP, e.g. 192.168.1.23"
                placeholderTextColor={colors.muted}
                keyboardType="decimal-pad"
                value={ip}
                onChangeText={setIp}
                accessibilityLabel="Host IP address"
              />
              <View style={styles.inputRow}>
                <TextInput
                  style={[styles.input, styles.port]}
                  placeholder="Port"
                  placeholderTextColor={colors.muted}
                  keyboardType="number-pad"
                  value={port}
                  onChangeText={setPort}
                  accessibilityLabel="Port"
                />
                <TextInput
                  style={[styles.input, styles.roomInput]}
                  placeholder="Room code"
                  placeholderTextColor={colors.muted}
                  autoCapitalize="characters"
                  maxLength={6}
                  value={room}
                  onChangeText={t => setRoom(t.toUpperCase())}
                  accessibilityLabel="Room code"
                />
              </View>
              <Button
                title="Connect"
                disabled={!formValid}
                onPress={() => actions.connect(ip.trim(), portNumber, room.trim())}
              />
            </Card>
          </>
        )}

        <Button
          title="Back"
          color={colors.card}
          onPress={() => {
            actions.disconnect();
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
  host: { paddingVertical: 12, borderBottomWidth: 1, borderBottomColor: colors.border },
  hostPressed: { opacity: 0.6 },
  input: {
    backgroundColor: colors.bg,
    color: colors.text,
    borderRadius: 10,
    borderWidth: 1,
    borderColor: colors.border,
    paddingHorizontal: 12,
    paddingVertical: 10,
    fontSize: 16,
    marginTop: 8,
  },
  inputRow: { flexDirection: 'row', gap: 8 },
  port: { flex: 1 },
  roomInput: { flex: 2, letterSpacing: 3 },
});
