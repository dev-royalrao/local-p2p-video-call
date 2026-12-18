import React from 'react';
import { ScrollView, StyleSheet, Text } from 'react-native';
import { useCall } from '../state/CallProvider';
import { Button, Card, colors, Screen, text } from '../ui/kit';

export function HomeScreen() {
  const { actions } = useCall();
  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content}>
        <Text style={text.title}>Local P2P Video Call</Text>
        <Text style={[text.muted, styles.subtitle]}>
          Two Android phones on the same Wi-Fi or hotspot. No internet, no cloud, no accounts.
        </Text>

        <Card>
          <Text style={text.h2}>Host</Text>
          <Text style={text.muted}>
            This phone runs a small server, gets a room code and waits for the other phone to call.
          </Text>
          <Button title="Be the Host" onPress={() => actions.setMode('host')} />
        </Card>

        <Card>
          <Text style={text.h2}>Client</Text>
          <Text style={text.muted}>
            This phone finds the Host on the network (or you type its IP), joins the room and starts the call.
          </Text>
          <Button title="Be the Client" color={colors.green} onPress={() => actions.setMode('client')} />
        </Card>
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  content: { padding: 20 },
  subtitle: { marginTop: 6 },
});
