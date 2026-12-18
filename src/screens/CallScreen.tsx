import React, { useEffect } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { VideoView } from '../native/VideoView';
import { useCall } from '../state/CallProvider';
import { colors } from '../ui/kit';

/** Outgoing ringing, connecting, active and reconnecting all use this one screen. */
export function CallScreen() {
  const { state, actions } = useCall();
  const insets = useSafeAreaInsets();
  const { call, local, remote } = state;
  const peer = state.peerName ?? 'Peer';

  // In-call errors (e.g. "could not switch camera") are shown briefly, then cleared.
  useEffect(() => {
    if (!state.error) {
      return;
    }
    const timer = setTimeout(actions.dismissNotice, 4000);
    return () => clearTimeout(timer);
  }, [state.error, actions]);

  // Text over the remote video area when there is no live remote picture to show.
  const overlay =
    call === 'outgoing'
      ? `Calling ${peer}…`
      : call === 'connecting'
      ? 'Connecting…'
      : call === 'reconnecting'
      ? 'Connection lost. Reconnecting…'
      : !remote.video
      ? `${peer} turned the camera off`
      : null;

  const banners: string[] = [];
  if (state.connection === 'reconnecting') {
    banners.push(`Signaling reconnecting (attempt ${state.reconnectAttempt})…`);
  }
  if (state.audioInterrupted) {
    banners.push('Audio paused by another app (e.g. a phone call).');
  }
  if (call === 'active' && !remote.audio) {
    banners.push(`${peer} is muted`);
  }
  if (state.error) {
    banners.push(state.error.message);
  }

  return (
    <View style={styles.root}>
      <VideoView streamType="remote" style={StyleSheet.absoluteFill} objectFit="cover" />
      {overlay ? (
        <View style={[StyleSheet.absoluteFill, styles.overlay]}>
          <View style={styles.avatar}>
            <Text style={styles.avatarText}>{peer.slice(0, 1).toUpperCase()}</Text>
          </View>
          <Text style={styles.overlayText}>{overlay}</Text>
        </View>
      ) : null}

      <View style={[styles.selfView, { top: insets.top + 12 }]}>
        <VideoView streamType="local" mirror={local.frontCamera} overlay style={StyleSheet.absoluteFill} />
        {!local.sendingVideo ? (
          <View style={[StyleSheet.absoluteFill, styles.selfOff]}>
            <Text style={styles.selfOffText}>{local.video ? 'Paused' : 'Camera off'}</Text>
          </View>
        ) : null}
      </View>

      <View style={[styles.banners, { top: insets.top + 12 }]} pointerEvents="none">
        {banners.map(b => (
          <Text key={b} style={styles.banner}>
            {b}
          </Text>
        ))}
      </View>

      <View style={[styles.controls, { paddingBottom: insets.bottom + 20 }]}>
        <Control label={local.audio ? 'Mute' : 'Unmute'} active={!local.audio} onPress={actions.toggleMicrophone} />
        <Control label={local.video ? 'Camera off' : 'Camera on'} active={!local.video} onPress={actions.toggleCamera} />
        <Control label="Flip" disabled={!local.sendingVideo} onPress={actions.switchCamera} />
        <Control label={call === 'outgoing' ? 'Cancel' : 'End'} color={colors.red} onPress={actions.endCall} />
      </View>
    </View>
  );
}

function Control(props: { label: string; onPress: () => void; active?: boolean; disabled?: boolean; color?: string }) {
  const bg = props.color ?? (props.active ? '#fff' : 'rgba(255,255,255,0.18)');
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={props.label}
      accessibilityState={{ disabled: props.disabled, selected: props.active }}
      disabled={props.disabled}
      onPress={props.onPress}
      style={({ pressed }) => [styles.control, { backgroundColor: bg, opacity: props.disabled ? 0.4 : pressed ? 0.7 : 1 }]}>
      <Text style={[styles.controlText, props.active && !props.color ? styles.controlTextActive : null]}>{props.label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: '#000' },
  overlay: { backgroundColor: colors.bg, alignItems: 'center', justifyContent: 'center' },
  avatar: {
    width: 96,
    height: 96,
    borderRadius: 48,
    backgroundColor: colors.primary,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 16,
  },
  avatarText: { color: '#fff', fontSize: 42, fontWeight: '700' },
  overlayText: { color: colors.text, fontSize: 18, textAlign: 'center', paddingHorizontal: 24 },
  selfView: {
    position: 'absolute',
    right: 12,
    width: 110,
    height: 160,
    borderRadius: 12,
    overflow: 'hidden',
    backgroundColor: '#222',
  },
  selfOff: { backgroundColor: '#222', alignItems: 'center', justifyContent: 'center' },
  selfOffText: { color: colors.muted, fontSize: 13 },
  banners: { position: 'absolute', left: 12, right: 134 },
  banner: {
    color: '#fff',
    backgroundColor: 'rgba(0,0,0,0.55)',
    paddingHorizontal: 10,
    paddingVertical: 6,
    borderRadius: 8,
    marginBottom: 6,
    fontSize: 13,
  },
  controls: {
    position: 'absolute',
    left: 0,
    right: 0,
    bottom: 0,
    flexDirection: 'row',
    justifyContent: 'space-evenly',
    paddingTop: 16,
    backgroundColor: 'rgba(0,0,0,0.35)',
  },
  control: { width: 76, height: 76, borderRadius: 38, alignItems: 'center', justifyContent: 'center' },
  controlText: { color: '#fff', fontSize: 12, fontWeight: '600', textAlign: 'center' },
  controlTextActive: { color: '#000' },
});
