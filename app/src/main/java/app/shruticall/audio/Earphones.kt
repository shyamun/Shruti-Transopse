package app.shruticall.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/** What the sound is playing through. It decides how much clean-up the microphone needs. */
enum class Earphones {
    /** Phone speaker: echo removal has to stay on, which costs some singing quality. */
    NONE,

    /** Best for singing: nothing leaks back into the microphone, so it can stay untouched. */
    WIRED,

    /** No echo, but Bluetooth microphones sound like a phone call. */
    BLUETOOTH;

    companion object {
        fun connected(context: Context): Earphones {
            val types = context.getSystemService(AudioManager::class.java)
                .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .map { it.type }
            return when {
                types.any { it in WIRED_TYPES } -> WIRED
                types.any { it in BLUETOOTH_TYPES } -> BLUETOOTH
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && AudioDeviceInfo.TYPE_BLE_HEADSET in types -> BLUETOOTH
                else -> NONE
            }
        }

        /** Tells [onChange] whenever something is plugged in or out, until the function it returns is called. */
        fun watch(context: Context, onChange: (Earphones) -> Unit): () -> Unit {
            val audio = context.getSystemService(AudioManager::class.java)
            val watcher = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = onChange(connected(context))

                override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onChange(connected(context))
            }
            audio.registerAudioDeviceCallback(watcher, null)
            return { audio.unregisterAudioDeviceCallback(watcher) }
        }

        private val WIRED_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, // Many USB-C to 3.5 mm adapters report this.
        )
        private val BLUETOOTH_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        )
    }
}
