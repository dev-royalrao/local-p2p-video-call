import { Alert, Linking, PermissionsAndroid, Platform, type Permission } from 'react-native';

const { CAMERA, RECORD_AUDIO, POST_NOTIFICATIONS } = PermissionsAndroid.PERMISSIONS;

/**
 * Ask for camera + microphone (and, on Android 13+, notifications for the ongoing-call notice).
 * Returns true only if camera AND microphone are granted.
 *
 * Denied once      -> we explain and the user can simply try again (Android shows the dialog again).
 * Denied for good  -> Android won't show the dialog any more, so we offer to open Settings.
 * Granted later    -> nothing to do: the next call attempt asks again and succeeds.
 */
export async function ensureCallPermissions(): Promise<boolean> {
  const wanted: Permission[] = [CAMERA, RECORD_AUDIO];
  if (Platform.OS === 'android' && Number(Platform.Version) >= 33) {
    wanted.push(POST_NOTIFICATIONS); // optional: the call works without it
  }
  const result = await PermissionsAndroid.requestMultiple(wanted);
  const required = [CAMERA, RECORD_AUDIO];
  if (required.every(p => result[p] === PermissionsAndroid.RESULTS.GRANTED)) {
    return true;
  }
  if (required.some(p => result[p] === PermissionsAndroid.RESULTS.NEVER_ASK_AGAIN)) {
    Alert.alert(
      'Permission needed',
      'Camera and microphone access are turned off for this app. Open Settings > Permissions, allow both, then try again.',
      [
        { text: 'Cancel', style: 'cancel' },
        { text: 'Open Settings', onPress: () => Linking.openSettings() },
      ],
    );
  } else {
    Alert.alert('Permission needed', 'A video call needs the camera and the microphone. Please allow both.');
  }
  return false;
}
