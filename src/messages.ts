/** Human-readable text for the reason codes the native module sends. */
const reasons: Record<string, string> = {
  // connection
  'unreachable': 'Could not reach the host. Check the IP address and that both phones are on the same Wi-Fi.',
  'wrong-room': 'Wrong room code.',
  'room-full': 'The host is already connected to another phone.',
  'host-lost': 'Lost the connection to the host.',
  'host-stopped': 'The host stopped the server.',
  'peer-lost': 'The client lost its connection. Waiting for it to come back…',
  'client-left': 'The client disconnected.',
  // call
  'hangup': 'Call ended.',
  'remote-hangup': 'The other person ended the call.',
  'rejected': 'Call declined.',
  'missed': 'Missed call: the caller hung up before it was answered.',
  'busy': 'The host is busy in another call.',
  'no-answer': 'No answer.',
  'cancelled': 'Call cancelled.',
  'connection-lost': 'The call dropped: the network connection was lost.',
  'peer-left': 'The other phone disconnected.',
  'app-closed': 'The other phone closed the app.',
};

export function describeReason(reason: string | null): string | null {
  if (!reason) {
    return null;
  }
  return reasons[reason] ?? reason;
}
