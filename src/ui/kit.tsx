/** Tiny shared UI pieces. No UI library: plain React Native views. */
import React from 'react';
import { ActivityIndicator, Pressable, StyleSheet, Text, View, type ViewStyle } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

export const colors = {
  bg: '#0F1115',
  card: '#1A1D24',
  border: '#2A2E37',
  text: '#F2F3F5',
  muted: '#9AA0AB',
  primary: '#4F7CFF',
  green: '#22A55B',
  red: '#E5484D',
  amber: '#F5A524',
};

export function Screen({ children }: { children: React.ReactNode }) {
  return (
    <SafeAreaView style={styles.screen} edges={['top', 'bottom']}>
      {children}
    </SafeAreaView>
  );
}

type ButtonProps = {
  title: string;
  onPress: () => void;
  color?: string;
  disabled?: boolean;
  style?: ViewStyle;
};

export function Button({ title, onPress, color = colors.primary, disabled, style }: ButtonProps) {
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ disabled }}
      onPress={onPress}
      disabled={disabled}
      style={({ pressed }) => [
        styles.button,
        { backgroundColor: color, opacity: disabled ? 0.4 : pressed ? 0.75 : 1 },
        style,
      ]}>
      <Text style={styles.buttonText}>{title}</Text>
    </Pressable>
  );
}

export function Card({ children, style }: { children: React.ReactNode; style?: ViewStyle }) {
  return <View style={[styles.card, style]}>{children}</View>;
}

const pillColors: Record<string, string> = {
  connected: colors.green,
  hosting: colors.primary,
  connecting: colors.amber,
  reconnecting: colors.amber,
  failed: colors.red,
  disconnected: colors.red,
  idle: colors.muted,
};

export function StatusPill({ state, label }: { state: string; label: string }) {
  const color = pillColors[state] ?? colors.muted;
  const busy = state === 'connecting' || state === 'reconnecting';
  return (
    <View style={[styles.pill, { borderColor: color }]} accessibilityLabel={`Status: ${label}`}>
      {busy ? <ActivityIndicator size="small" color={color} /> : <View style={[styles.dot, { backgroundColor: color }]} />}
      <Text style={[styles.pillText, { color }]}>{label}</Text>
    </View>
  );
}

/** A dismissible message (errors, "call ended because..."). */
export function Notice({ text, onDismiss, tone = 'info' }: { text: string; onDismiss: () => void; tone?: 'info' | 'error' }) {
  return (
    <Pressable
      onPress={onDismiss}
      accessibilityHint="Tap to dismiss"
      style={[styles.notice, { borderColor: tone === 'error' ? colors.red : colors.border }]}>
      <Text style={styles.noticeText}>{text}</Text>
      <Text style={styles.noticeDismiss}>Tap to dismiss</Text>
    </Pressable>
  );
}

export const text = StyleSheet.create({
  title: { color: colors.text, fontSize: 26, fontWeight: '700' },
  h2: { color: colors.text, fontSize: 18, fontWeight: '600', marginBottom: 8 },
  body: { color: colors.text, fontSize: 15, lineHeight: 21 },
  muted: { color: colors.muted, fontSize: 14, lineHeight: 20 },
  mono: { color: colors.text, fontSize: 16, fontFamily: 'monospace' },
});

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: colors.bg },
  button: { paddingVertical: 14, paddingHorizontal: 18, borderRadius: 12, alignItems: 'center', marginTop: 10 },
  buttonText: { color: '#fff', fontSize: 16, fontWeight: '600' },
  card: { backgroundColor: colors.card, borderRadius: 14, padding: 16, marginTop: 14, borderWidth: 1, borderColor: colors.border },
  pill: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'flex-start',
    borderWidth: 1,
    borderRadius: 999,
    paddingHorizontal: 12,
    paddingVertical: 6,
    gap: 8,
  },
  dot: { width: 8, height: 8, borderRadius: 4 },
  pillText: { fontSize: 14, fontWeight: '600' },
  notice: { backgroundColor: colors.card, borderRadius: 12, borderWidth: 1, padding: 12, marginTop: 12 },
  noticeText: { color: colors.text, fontSize: 14, lineHeight: 20 },
  noticeDismiss: { color: colors.muted, fontSize: 12, marginTop: 4 },
});
