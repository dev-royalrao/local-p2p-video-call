package com.localp2pvideocall.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Puts the phone in "call mode" for the duration of a call:
 *  - MODE_IN_COMMUNICATION, so the hardware echo canceller and call volume are used,
 *  - audio focus, so music etc. pauses and we hear about interruptions (e.g. a phone call),
 *  - routing: wired/Bluetooth headset if one is connected, otherwise the loudspeaker.
 *
 * [onInterruption] is called with true when another app (typically the phone app) takes the
 * audio focus, and false when we get it back.
 */
class CallAudio(context: Context, private val onInterruption: (Boolean) -> Unit) {
    private val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var savedMode = AudioManager.MODE_NORMAL
    private var active = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onInterruption(true)
            AudioManager.AUDIOFOCUS_GAIN -> onInterruption(false)
            // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK (e.g. a notification sound): keep talking.
        }
    }

    fun start() {
        if (active) return
        active = true
        savedMode = am.mode
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        requestFocus()
        routeAudio()
    }

    @Suppress("DEPRECATION")
    fun stop() {
        if (!active) return
        active = false
        if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { am.abandonAudioFocusRequest(it) } else am.abandonAudioFocus(focusListener)
        focusRequest = null
        if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else am.isSpeakerphoneOn = false
        am.mode = savedMode
    }

    @Suppress("DEPRECATION")
    private fun requestFocus() {
        if (Build.VERSION.SDK_INT >= 26) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = request
            am.requestAudioFocus(request)
        } else {
            am.requestAudioFocus(focusListener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN)
        }
    }

    // ponytail: routing is decided once, when the call starts. Plugging a headset in mid-call is not
    // followed; add an AudioDeviceCallback here if that matters.
    @Suppress("DEPRECATION")
    private fun routeAudio() {
        if (Build.VERSION.SDK_INT >= 31) {
            val devices = am.availableCommunicationDevices
            val target = devices.firstOrNull { it.type in HEADSET_TYPES }
                ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            target?.let { am.setCommunicationDevice(it) }
        } else {
            am.isSpeakerphoneOn = !am.isWiredHeadsetOn
        }
    }

    private companion object {
        val HEADSET_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
    }
}
