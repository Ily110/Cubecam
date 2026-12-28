package com.example.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Zero-jank, zero-IPC camera acoustic engine using SoundPool + tiny 22.05kHz cached WAVs:
 * - NO synchronous MediaActionSound init on Main Thread.
 * - Caches ringer mode via BroadcastReceiver (ZERO Binder IPC on every tap/tick!).
 * - Plays authentic mechanical shutter, AF lock chirp, dial detent ticks, toggle click,
 *   timer pips, and cinema record start/stop chimes with instant response.
 */
class ShutterSoundPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = runCatching {
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }.getOrNull()

    @Volatile private var isRingerNormal: Boolean = true
    @Volatile var mutedForRecording: Boolean = false
    @Volatile private var soundPool: SoundPool? = null
    @Volatile private var shutterId = 0
    @Volatile private var focusId = 0
    @Volatile private var dialTickId = 0
    @Volatile private var toggleClickId = 0
    @Volatile private var timerTickId = 0
    @Volatile private var timerFinalId = 0
    @Volatile private var recStartId = 0
    @Volatile private var recStopId = 0
    @Volatile private var lastTickMs = 0L
    @Volatile private var warmedUp = false
    private val sampleRate: Int = resolveNativeSampleRate(audioManager)
    private var receiverRegistered = false

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refreshRingerMode()
        }
    }

    init {
        Thread {
            runCatching {
                refreshRingerMode()
                registerRingerReceiver()
                buildAndLoadSounds()
            }
        }.apply {
            name = "CubeCamSfxInit"
            isDaemon = true
            start()
        }
    }

    private fun refreshRingerMode() {
        isRingerNormal = (audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL) ==
            AudioManager.RINGER_MODE_NORMAL
    }

    private fun registerRingerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(ringerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(ringerReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    private fun buildAndLoadSounds() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val pool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attrs)
            .build()
        pool.setOnLoadCompleteListener { sp, sampleId, status ->
            // Silently wake AudioFlinger FastMixer once so the very first shutter tap has zero latency
            if (status == 0 && !warmedUp && sampleId == toggleClickId) {
                warmedUp = true
                runCatching { sp.play(sampleId, 0f, 0f, 0, 0, 1.0f) }
            }
        }
        soundPool = pool

        val dir = File(appContext.cacheDir, "cubecam_sfx_${sampleRate}").apply { mkdirs() }
        toggleClickId = loadWav(pool, dir, "toggle_click_v4.wav") { synthesizeToggleClick(sampleRate) }
        shutterId = loadWav(pool, dir, "shutter_v4.wav") { synthesizeMechanicalShutter(sampleRate) }
        focusId = loadWav(pool, dir, "af_lock_v4.wav") { synthesizeFocusLockChirp(sampleRate) }
        dialTickId = loadWav(pool, dir, "dial_tick_v4.wav") { synthesizeDialDetentTick(sampleRate) }
        timerTickId = loadWav(pool, dir, "timer_tick_v4.wav") { synthesizeTimerPip(sampleRate, 1240.0, 0.045) }
        timerFinalId = loadWav(pool, dir, "timer_final_v4.wav") { synthesizeTimerPip(sampleRate, 1780.0, 0.070) }
        recStartId = loadWav(pool, dir, "rec_start_v4.wav") { synthesizeRecordChime(sampleRate, ascending = true) }
        recStopId = loadWav(pool, dir, "rec_stop_v4.wav") { synthesizeRecordChime(sampleRate, ascending = false) }
    }

    private fun loadWav(pool: SoundPool, dir: File, name: String, generator: () -> ShortArray): Int {
        val file = File(dir, name)
        if (!file.exists() || file.length() < 44L) {
            writeWav(file, sampleRate, generator())
        }
        return pool.load(file.absolutePath, 1)
    }

    fun playShutter() {
        if (!isRingerNormal || mutedForRecording) return
        val pool = soundPool ?: return
        val id = shutterId
        if (id != 0) pool.play(id, 0.92f, 0.92f, 3, 0, 1.0f)
    }

    fun playFocusLock() {
        if (!isRingerNormal || mutedForRecording) return
        val pool = soundPool ?: return
        val id = focusId
        if (id != 0) pool.play(id, 0.38f, 0.38f, 2, 0, 1.0f)
    }

    fun playDialTick() {
        if (!isRingerNormal || mutedForRecording) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTickMs < 36L) return
        lastTickMs = now
        val pool = soundPool ?: return
        val id = dialTickId
        if (id != 0) {
            val pitchJitter = 0.97f + (now % 7L) * 0.01f
            pool.play(id, 0.28f, 0.28f, 1, 0, pitchJitter)
        }
    }

    fun playToggleClick() {
        if (!isRingerNormal || mutedForRecording) return
        val pool = soundPool ?: return
        val id = toggleClickId
        if (id != 0) pool.play(id, 0.42f, 0.42f, 1, 0, 1.0f)
    }

    fun playTimerTick(isFinal: Boolean) {
        if (!isRingerNormal || mutedForRecording) return
        val pool = soundPool ?: return
        val id = if (isFinal) timerFinalId else timerTickId
        if (id != 0) pool.play(id, 0.48f, 0.48f, 2, 0, 1.0f)
    }

    fun playStartRecord() {
        if (!isRingerNormal || mutedForRecording) return
        val pool = soundPool ?: return
        val id = recStartId
        if (id != 0) pool.play(id, 0.50f, 0.50f, 2, 0, 1.0f)
    }

    fun playStopRecord() {
        if (!isRingerNormal || mutedForRecording) return
        val pool = soundPool ?: return
        val id = recStopId
        if (id != 0) pool.play(id, 0.46f, 0.46f, 2, 0, 1.0f)
    }

    fun release() {
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(ringerReceiver) }
            receiverRegistered = false
        }
        runCatching { soundPool?.release() }
        soundPool = null
    }

    companion object {
        private fun resolveNativeSampleRate(am: AudioManager?): Int {
            val raw = runCatching {
                am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
            }.getOrNull()
            return if (raw != null && raw in 16000..96000) raw else 48000
        }

        private fun synthesizeMechanicalShutter(sampleRate: Int): ShortArray {
            val totalSamples = (sampleRate * 0.13).toInt()
            val out = ShortArray(totalSamples)
            val rng = Random(42)
            var lp1 = 0.0
            var lp2 = 0.0

            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                val white = rng.nextDouble() * 2.0 - 1.0
                lp1 += 0.48 * (white - lp1)
                lp2 += 0.12 * (lp1 - lp2)
                val crispNoise = lp1 - lp2

                var sample = 0.0
                if (t < 0.035) {
                    val envSharp = exp(-t / 0.0028)
                    val envBody = exp(-t / 0.0095)
                    sample += crispNoise * 0.95 * envSharp +
                        sin(2.0 * PI * 2850.0 * t) * 0.28 * exp(-t / 0.0022) +
                        sin(2.0 * PI * 1120.0 * t) * 0.24 * exp(-t / 0.0045) +
                        sin(2.0 * PI * 128.0 * t) * 0.46 * envBody
                }
                val t2 = t - 0.048
                if (t2 >= 0.0 && t2 < 0.070) {
                    val envSnap = exp(-t2 / 0.0034)
                    val envTail = exp(-t2 / 0.013)
                    sample += (white * 0.25 + crispNoise * 0.85) * envSnap +
                        sin(2.0 * PI * 2180.0 * t2) * 0.22 * exp(-t2 / 0.0030) +
                        sin(2.0 * PI * 760.0 * t2) * 0.25 * exp(-t2 / 0.0065) +
                        sin(2.0 * PI * 98.0 * t2) * 0.52 * envTail
                }
                val t3 = t - 0.095
                if (t3 >= 0.0 && t3 < 0.024) {
                    sample += crispNoise * 0.16 * exp(-t3 / 0.0025)
                }
                val limited = sample / (1.0 + kotlin.math.abs(sample) * 0.45)
                out[i] = (limited.coerceIn(-0.98, 0.98) * 32767.0).toInt().toShort()
            }
            return out
        }

        private fun synthesizeFocusLockChirp(sampleRate: Int): ShortArray {
            val totalSamples = (sampleRate * 0.11).toInt()
            val out = ShortArray(totalSamples)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                var s = 0.0
                if (t in 0.0..0.040) {
                    s += sin(2.0 * PI * 2093.0 * t) * toneEnvelope(t, 0.040, 0.004, 0.012)
                }
                val t2 = t - 0.056
                if (t2 in 0.0..0.048) {
                    s += sin(2.0 * PI * 2637.0 * t2) * toneEnvelope(t2, 0.048, 0.004, 0.015)
                }
                out[i] = ((s * 0.55).coerceIn(-0.98, 0.98) * 32767.0).toInt().toShort()
            }
            return out
        }

        private fun synthesizeDialDetentTick(sampleRate: Int): ShortArray {
            val totalSamples = (sampleRate * 0.012).toInt()
            val out = ShortArray(totalSamples)
            val rng = Random(13)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                val noise = (rng.nextDouble() * 2.0 - 1.0) * 0.35 * exp(-t / 0.0014)
                val body = sin(2.0 * PI * 2900.0 * t) * 0.42 * exp(-t / 0.0018) +
                    sin(2.0 * PI * 940.0 * t) * 0.36 * exp(-t / 0.0028)
                out[i] = ((noise + body).coerceIn(-0.95, 0.95) * 32767.0).toInt().toShort()
            }
            return out
        }

        private fun synthesizeToggleClick(sampleRate: Int): ShortArray {
            val totalSamples = (sampleRate * 0.018).toInt()
            val out = ShortArray(totalSamples)
            val rng = Random(7)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                val noise = (rng.nextDouble() * 2.0 - 1.0) * 0.25 * exp(-t / 0.002)
                val ping = sin(2.0 * PI * 1650.0 * t) * 0.40 * exp(-t / 0.0045) +
                    sin(2.0 * PI * 520.0 * t) * 0.30 * exp(-t / 0.006)
                out[i] = ((noise + ping).coerceIn(-0.95, 0.95) * 32767.0).toInt().toShort()
            }
            return out
        }

        private fun synthesizeTimerPip(sampleRate: Int, freqHz: Double, durSec: Double): ShortArray {
            val totalSamples = (sampleRate * durSec).toInt()
            val out = ShortArray(totalSamples)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                val env = toneEnvelope(t, durSec, 0.003, durSec * 0.38)
                val s = (sin(2.0 * PI * freqHz * t) + 0.14 * sin(2.0 * PI * freqHz * 2.0 * t)) * env * 0.62
                out[i] = (s.coerceIn(-0.95, 0.95) * 32767.0).toInt().toShort()
            }
            return out
        }

        private fun synthesizeRecordChime(sampleRate: Int, ascending: Boolean): ShortArray {
            val totalSamples = (sampleRate * 0.145).toInt()
            val out = ShortArray(totalSamples)
            val f1 = if (ascending) 660.0 else 990.0
            val f2 = if (ascending) 990.0 else 587.3
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                var s = 0.0
                if (t in 0.0..0.058) {
                    s += sin(2.0 * PI * f1 * t) * toneEnvelope(t, 0.058, 0.005, 0.020)
                }
                val t2 = t - 0.062
                if (t2 in 0.0..0.078) {
                    s += sin(2.0 * PI * f2 * t2) * toneEnvelope(t2, 0.078, 0.005, 0.032)
                }
                out[i] = ((s * 0.56).coerceIn(-0.95, 0.95) * 32767.0).toInt().toShort()
            }
            return out
        }

        private fun toneEnvelope(t: Double, duration: Double, attack: Double, release: Double): Double {
            return when {
                t < attack -> (t / attack).coerceIn(0.0, 1.0)
                t > duration - release -> ((duration - t) / release).coerceIn(0.0, 1.0)
                else -> 1.0
            }
        }

        private fun writeWav(file: File, sampleRate: Int, pcm: ShortArray) {
            val dataBytes = pcm.size * 2
            val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(36 + dataBytes)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1)
                putShort(1)
                putInt(sampleRate)
                putInt(sampleRate * 2)
                putShort(2)
                putShort(16)
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataBytes)
                for (sample in pcm) putShort(sample)
            }.array()
            FileOutputStream(file).use { it.write(buf) }
        }
    }
}
