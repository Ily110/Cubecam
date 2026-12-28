package com.example.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaActionSound
import android.media.SoundPool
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
 * Low-latency synthesized real-camera acoustic engine using SoundPool + tiny cached PCM WAVs:
 * - Authentic two-stage mechanical curtain shutter ("ka-chak" front release + rear close + body thump)
 * - Soft dual-tone rangefinder AF lock confirmation chirp ("pi-pip")
 * - Precision metal lens-ring detent tick for EV / ISO / SS / WB / LUT dials
 * - Crisp mechanical toggle click for zoom / Photo↔Video mode switching
 * - Quartz self-timer countdown pips (higher final pip)
 * - Warm cinema record start / stop chimes
 * Respects device ringer mode so silent phones stay quiet.
 */
class ShutterSoundPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = runCatching {
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }.getOrNull()

    private val fallbackSound: MediaActionSound? = runCatching {
        MediaActionSound().apply {
            load(MediaActionSound.SHUTTER_CLICK)
        }
    }.getOrNull()

    private var soundPool: SoundPool? = null
    private var shutterId = 0
    private var focusId = 0
    private var dialTickId = 0
    private var toggleClickId = 0
    private var timerTickId = 0
    private var timerFinalId = 0
    private var recStartId = 0
    private var recStopId = 0

    @Volatile private var lastTickMs = 0L

    init {
        Thread {
            runCatching { buildAndLoadSounds() }
        }.apply {
            name = "CubeCamSfxInit"
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    private fun buildAndLoadSounds() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val pool = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(attrs)
            .build()
        soundPool = pool

        val dir = File(appContext.cacheDir, "cubecam_sfx").apply { mkdirs() }
        shutterId = loadWav(pool, dir, "shutter_v2.wav") { synthesizeMechanicalShutter() }
        focusId = loadWav(pool, dir, "af_lock_v2.wav") { synthesizeFocusLockChirp() }
        dialTickId = loadWav(pool, dir, "dial_tick_v2.wav") { synthesizeDialDetentTick() }
        toggleClickId = loadWav(pool, dir, "toggle_click_v2.wav") { synthesizeToggleClick() }
        timerTickId = loadWav(pool, dir, "timer_tick_v2.wav") { synthesizeTimerPip(1240.0, 0.048) }
        timerFinalId = loadWav(pool, dir, "timer_final_v2.wav") { synthesizeTimerPip(1780.0, 0.075) }
        recStartId = loadWav(pool, dir, "rec_start_v2.wav") { synthesizeRecordChime(ascending = true) }
        recStopId = loadWav(pool, dir, "rec_stop_v2.wav") { synthesizeRecordChime(ascending = false) }
    }

    private fun loadWav(pool: SoundPool, dir: File, name: String, generator: () -> ShortArray): Int {
        val file = File(dir, name)
        if (!file.exists() || file.length() < 44L) {
            writeWav(file, SAMPLE_RATE, generator())
        }
        return pool.load(file.absolutePath, 1)
    }

    private fun canPlaySound(): Boolean {
        val mode = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        return mode == AudioManager.RINGER_MODE_NORMAL
    }

    fun playShutter() {
        if (!canPlaySound()) return
        val pool = soundPool
        if (pool != null && shutterId != 0) {
            pool.play(shutterId, 0.92f, 0.92f, 3, 0, 1.0f)
        } else {
            runCatching { fallbackSound?.play(MediaActionSound.SHUTTER_CLICK) }
        }
    }

    fun playFocusLock() {
        if (!canPlaySound()) return
        val pool = soundPool ?: return
        if (focusId != 0) pool.play(focusId, 0.38f, 0.38f, 2, 0, 1.0f)
    }

    fun playDialTick() {
        if (!canPlaySound()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTickMs < 24L) return
        lastTickMs = now
        val pool = soundPool ?: return
        if (dialTickId != 0) {
            val pitchJitter = 0.97f + (now % 7L) * 0.01f
            pool.play(dialTickId, 0.30f, 0.30f, 1, 0, pitchJitter)
        }
    }

    fun playToggleClick() {
        if (!canPlaySound()) return
        val pool = soundPool ?: return
        if (toggleClickId != 0) pool.play(toggleClickId, 0.42f, 0.42f, 1, 0, 1.0f)
    }

    fun playTimerTick(isFinal: Boolean) {
        if (!canPlaySound()) return
        val pool = soundPool ?: return
        val id = if (isFinal) timerFinalId else timerTickId
        if (id != 0) pool.play(id, 0.48f, 0.48f, 2, 0, 1.0f)
    }

    fun playStartRecord() {
        if (!canPlaySound()) return
        val pool = soundPool ?: return
        if (recStartId != 0) pool.play(recStartId, 0.50f, 0.50f, 2, 0, 1.0f)
    }

    fun playStopRecord() {
        if (!canPlaySound()) return
        val pool = soundPool ?: return
        if (recStopId != 0) pool.play(recStopId, 0.46f, 0.46f, 2, 0, 1.0f)
    }

    fun release() {
        runCatching { soundPool?.release() }
        soundPool = null
        runCatching { fallbackSound?.release() }
    }

    companion object {
        private const val SAMPLE_RATE = 44100

        /** Two-stage SLR / rangefinder mechanical curtain "ka-chak" synthesis. */
        private fun synthesizeMechanicalShutter(): ShortArray {
            val totalSamples = (SAMPLE_RATE * 0.145).toInt()
            val out = ShortArray(totalSamples)
            val rng = Random(42)

            // Filtered noise state for crisp mechanical blade scrape
            var lp1 = 0.0
            var lp2 = 0.0

            for (i in 0 until totalSamples) {
                val t = i.toDouble() / SAMPLE_RATE
                val white = rng.nextDouble() * 2.0 - 1.0
                // Gentle bandpass-like shaping
                lp1 += 0.34 * (white - lp1)
                lp2 += 0.08 * (lp1 - lp2)
                val crispNoise = lp1 - lp2

                var sample = 0.0

                // Stage 1: Front curtain release ("ka") at t = 0..0.032s
                if (t < 0.035) {
                    val envSharp = exp(-t / 0.0028)
                    val envBody = exp(-t / 0.0095)
                    val click = crispNoise * 0.95 * envSharp
                    val metallic = sin(2.0 * PI * 2850.0 * t) * 0.28 * exp(-t / 0.0022) +
                        sin(2.0 * PI * 1120.0 * t) * 0.24 * exp(-t / 0.0045)
                    val bodyThump = sin(2.0 * PI * 128.0 * t) * 0.46 * envBody
                    sample += click + metallic + bodyThump
                }

                // Stage 2: Rear curtain return snap ("chak") at t = 0.048..0.115s
                val t2 = t - 0.048
                if (t2 >= 0.0 && t2 < 0.072) {
                    val envSnap = exp(-t2 / 0.0034)
                    val envTail = exp(-t2 / 0.013)
                    val snapNoise = (white * 0.25 + crispNoise * 0.85) * envSnap
                    val brassRing = sin(2.0 * PI * 2180.0 * t2) * 0.22 * exp(-t2 / 0.0030) +
                        sin(2.0 * PI * 760.0 * t2) * 0.25 * exp(-t2 / 0.0065)
                    val chassis = sin(2.0 * PI * 98.0 * t2) * 0.52 * envTail
                    sample += snapNoise + brassRing + chassis
                }

                // Soft spring settle micro-tick at t = 0.095s
                val t3 = t - 0.095
                if (t3 >= 0.0 && t3 < 0.025) {
                    sample += crispNoise * 0.16 * exp(-t3 / 0.0025)
                }

                // Smooth soft clipper prevents harsh digital distortion
                val limited = sample / (1.0 + kotlin.math.abs(sample) * 0.45)
                out[i] = (limited.coerceIn(-0.98, 0.98) * 32767.0).toInt().toShort()
            }
            return out
        }

        /** Classic gentle dual-chirp AF lock confirmation ("pi-pip"). */
        private fun synthesizeFocusLockChirp(): ShortArray {
            val totalSamples = (SAMPLE_RATE * 0.125).toInt()
            val out = ShortArray(totalSamples)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / SAMPLE_RATE
                var s = 0.0
                if (t in 0.0..0.042) {
                    val env = toneEnvelope(t, 0.042, 0.004, 0.012)
                    s += sin(2.0 * PI * 2093.0 * t) * env
                }
                val t2 = t - 0.062
                if (t2 in 0.0..0.052) {
                    val env = toneEnvelope(t2, 0.052, 0.004, 0.016)
                    s += sin(2.0 * PI * 2637.0 * t2) * env
                }
                out[i] = ((s * 0.55).coerceIn(-0.98, 0.98) * 32767.0).toInt().toShort()
            }
            return out
        }

        /** Ultra-short precision aperture-ring detent tick. */
        private fun synthesizeDialDetentTick(): ShortArray {
            val totalSamples = (SAMPLE_RATE * 0.014).toInt()
            val out = ShortArray(totalSamples)
            val rng = Random(13)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / SAMPLE_RATE
                val noise = (rng.nextDouble() * 2.0 - 1.0) * 0.35 * exp(-t / 0.0014)
                val body = sin(2.0 * PI * 2900.0 * t) * 0.42 * exp(-t / 0.0018) +
                    sin(2.0 * PI * 940.0 * t) * 0.36 * exp(-t / 0.0028)
                out[i] = ((noise + body).coerceIn(-0.95, 0.95) * 32767.0).toInt().toShort()
            }
            return out
        }

        /** Subtle crisp mechanical switch click for zoom / mode changes. */
        private fun synthesizeToggleClick(): ShortArray {
            val totalSamples = (SAMPLE_RATE * 0.022).toInt()
            val out = ShortArray(totalSamples)
            val rng = Random(7)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / SAMPLE_RATE
                val noise = (rng.nextDouble() * 2.0 - 1.0) * 0.25 * exp(-t / 0.002)
                val ping = sin(2.0 * PI * 1650.0 * t) * 0.40 * exp(-t / 0.0045) +
                    sin(2.0 * PI * 520.0 * t) * 0.30 * exp(-t / 0.006)
                out[i] = ((noise + ping).coerceIn(-0.95, 0.95) * 32767.0).toInt().toShort()
            }
            return out
        }

        /** Clean quartz countdown pip. */
        private fun synthesizeTimerPip(freqHz: Double, durSec: Double): ShortArray {
            val totalSamples = (SAMPLE_RATE * durSec).toInt()
            val out = ShortArray(totalSamples)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / SAMPLE_RATE
                val env = toneEnvelope(t, durSec, 0.003, durSec * 0.38)
                val s = (sin(2.0 * PI * freqHz * t) + 0.14 * sin(2.0 * PI * freqHz * 2.0 * t)) * env * 0.62
                out[i] = (s.coerceIn(-0.95, 0.95) * 32767.0).toInt().toShort()
            }
            return out
        }

        /** Warm cinema-camera dual-tone record start / stop chime. */
        private fun synthesizeRecordChime(ascending: Boolean): ShortArray {
            val totalSamples = (SAMPLE_RATE * 0.17).toInt()
            val out = ShortArray(totalSamples)
            val f1 = if (ascending) 660.0 else 990.0
            val f2 = if (ascending) 990.0 else 587.3
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / SAMPLE_RATE
                var s = 0.0
                if (t in 0.0..0.068) {
                    val env = toneEnvelope(t, 0.068, 0.005, 0.022)
                    s += sin(2.0 * PI * f1 * t) * env
                }
                val t2 = t - 0.072
                if (t2 in 0.0..0.092) {
                    val env = toneEnvelope(t2, 0.092, 0.005, 0.042)
                    s += sin(2.0 * PI * f2 * t2) * env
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
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(36 + dataBytes)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM chunk size
                putShort(1) // PCM format
                putShort(1) // mono
                putInt(sampleRate)
                putInt(sampleRate * 2)
                putShort(2) // block align
                putShort(16) // bits per sample
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataBytes)
            }.array()
            val body = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
                for (sample in pcm) putShort(sample)
            }.array()
            FileOutputStream(file).use { fos ->
                fos.write(header)
                fos.write(body)
            }
        }
    }
}
