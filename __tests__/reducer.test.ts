import { initialState, reducer, type State } from '../src/state/reducer';
import type { P2PEvent } from '../src/native/P2PCall';

const play = (events: P2PEvent[], from: State = initialState) =>
  events.reduce((s, event) => reducer(s, { type: 'native', event }), from);

test('host flow: server starts, client joins, call rings, call ends', () => {
  const s = play([
    { type: 'serverStarted', roomId: 'ABC234', port: 8890, ips: ['192.168.1.5'], deviceName: 'Pixel' },
    { type: 'connectionState', state: 'hosting', role: 'host', peerName: null, reason: null, attempt: 0 },
    { type: 'connectionState', state: 'connected', role: 'host', peerName: 'Galaxy', reason: null, attempt: 0 },
    { type: 'callState', state: 'incoming', reason: null, peerName: 'Galaxy' },
  ]);
  expect(s.server?.roomId).toBe('ABC234');
  expect(s.connection).toBe('connected');
  expect(s.call).toBe('incoming');
  expect(s.peerName).toBe('Galaxy');

  const ended = play([{ type: 'callState', state: 'idle', reason: 'rejected', peerName: 'Galaxy' }], s);
  expect(ended.call).toBe('idle');
  expect(ended.callEndReason).toBe('rejected');
});

test('media flags reset when a call ends, so the next call starts with mic and camera on', () => {
  const s = play([
    { type: 'callState', state: 'active', reason: null, peerName: 'Host' },
    { type: 'localMedia', audio: false, video: false, frontCamera: false, sendingVideo: false },
    { type: 'remoteMedia', audio: false, video: false },
    { type: 'audioInterruption', interrupted: true },
    { type: 'callState', state: 'idle', reason: 'hangup', peerName: 'Host' },
  ]);
  expect(s.local).toEqual(initialState.local);
  expect(s.remote).toEqual(initialState.remote);
  expect(s.audioInterrupted).toBe(false);
});

test('discovered hosts are de-duplicated by name and removed when lost', () => {
  const s = play([
    { type: 'discoveryState', active: true },
    { type: 'hostFound', name: 'P2PVideo Pixel', ip: '192.168.1.5', port: 8890, roomId: 'ABC234' },
    { type: 'hostFound', name: 'P2PVideo Pixel', ip: '192.168.1.9', port: 8890, roomId: 'ABC234' },
    { type: 'hostFound', name: 'P2PVideo Moto', ip: '192.168.1.7', port: 8891, roomId: 'XYZ789' },
  ]);
  expect(s.hosts).toHaveLength(2);
  expect(s.hosts.find(h => h.name === 'P2PVideo Pixel')?.ip).toBe('192.168.1.9');
  expect(play([{ type: 'hostLost', name: 'P2PVideo Moto' }], s).hosts).toHaveLength(1);
});

test('reconnect attempts are tracked, and notices can be dismissed', () => {
  let s = play([
    { type: 'connectionState', state: 'reconnecting', role: 'client', peerName: null, reason: 'host-lost', attempt: 3 },
    { type: 'error', code: 'media', message: 'Camera error' },
  ]);
  expect(s.reconnectAttempt).toBe(3);
  expect(s.error?.message).toBe('Camera error');
  s = reducer(s, { type: 'dismissNotice' });
  expect(s.error).toBeNull();
});
