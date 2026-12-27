package com.example.util

import android.media.MediaActionSound

/**
 * Lightweight preloaded shutter & record sound player using platform MediaActionSound.
 */
class ShutterSoundPlayer {
    private val sound: MediaActionSound? = try {
        MediaActionSound().apply {
            load(MediaActionSound.SHUTTER_CLICK)
            load(MediaActionSound.START_VIDEO_RECORDING)
            load(MediaActionSound.STOP_VIDEO_RECORDING)
        }
    } catch (_: Throwable) {
        null
    }

    fun playShutter() {
        runCatching { sound?.play(MediaActionSound.SHUTTER_CLICK) }
    }

    fun playStartRecord() {
        runCatching { sound?.play(MediaActionSound.START_VIDEO_RECORDING) }
    }

    fun playStopRecord() {
        runCatching { sound?.play(MediaActionSound.STOP_VIDEO_RECORDING) }
    }

    fun release() {
        runCatching { sound?.release() }
    }
}
