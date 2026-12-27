package com.example.camera

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated 1080p 30fps H.264 + optional AAC MP4 recorder driven directly
 * by an OpenGL EGLSurface (zero CPU pixel readback for smooth Exynos 850 encoding).
 */
class VideoRecorder(private val context: Context) {

    var inputSurface: Surface? = null
        private set

    var activeUri: Uri? = null
        private set

    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var tempFile: File? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var expectAudio = false
    private var startTimeMs = 0L

    private val isRunning = AtomicBoolean(false)
    private val muxerLock = Any()

    private var videoDrainThread: Thread? = null
    private var audioThread: Thread? = null

    private var firstVideoPtsUs = -1L
    private var firstAudioPtsUs = -1L
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L

    fun start(
        width: Int,
        height: Int,
        bitrateMbps: Int,
        fps: Int = 30,
        recordAudio: Boolean,
        orientationHint: Int = 0
    ): Boolean {
        if (isRunning.get()) return false
        return try {
            val uri = MediaStoreSaver.createPendingVideoUri(context)
                ?: throw IllegalStateException("Cannot create MediaStore video entry")
            activeUri = uri

            val muxerInstance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val descriptor = context.contentResolver.openFileDescriptor(uri, "rw")
                    ?: throw IllegalStateException("Cannot open video file descriptor")
                pfd = descriptor
                MediaMuxer(descriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            } else {
                val f = File.createTempFile("cubecam_", ".mp4", context.cacheDir)
                tempFile = f
                MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }
            muxerInstance.setOrientationHint(((orientationHint % 360) + 360) % 360)
            muxer = muxerInstance

            // Configure H.264 hardware encoder
            val vFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateMbps.coerceIn(6, 40) * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val vEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            inputSurface = vEnc.createInputSurface()
            vEnc.start()
            videoEncoder = vEnc

            // Optional AAC audio track
            expectAudio = false
            if (recordAudio) {
                setupAudioEncoder()
            }

            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            firstVideoPtsUs = -1L
            firstAudioPtsUs = -1L
            lastVideoPtsUs = -1L
            lastAudioPtsUs = -1L
            startTimeMs = System.currentTimeMillis()
            isRunning.set(true)

            videoDrainThread = Thread({ drainVideoLoop() }, "CubeCamVidEnc").apply { start() }
            if (expectAudio) {
                audioThread = Thread({ recordAndDrainAudioLoop() }, "CubeCamAudEnc").apply { start() }
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start video recorder", t)
            cleanupOnFailure()
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun setupAudioEncoder() {
        try {
            val sampleRate = 48000
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return

            val aRec = AudioRecord(
                MediaRecorder.AudioSource.CAMCORDER,
                sampleRate,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (aRec.state != AudioRecord.STATE_INITIALIZED) {
                aRec.release()
                return
            }

            val aFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
            }
            val aEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            aRec.startRecording()
            audioRecord = aRec
            audioEncoder = aEnc
            expectAudio = true
        } catch (t: Throwable) {
            Log.w(TAG, "Audio setup skipped: ${t.message}")
            expectAudio = false
        }
    }

    fun stop(): Pair<Uri?, Boolean> {
        if (!isRunning.compareAndSet(true, false)) return activeUri to false
        val durationMs = System.currentTimeMillis() - startTimeMs

        runCatching { videoEncoder?.signalEndOfInputStream() }
        runCatching { videoDrainThread?.join(2500L) }
        runCatching { audioThread?.join(2000L) }

        val savedOk = muxerStarted && durationMs >= 200L
        releaseResources(copyLegacyTemp = savedOk)

        val uri = activeUri
        if (uri != null) {
            MediaStoreSaver.finalizeVideoUri(context, uri, durationMs, savedOk)
        }
        return uri to savedOk
    }

    private fun drainVideoLoop() {
        val enc = videoEncoder ?: return
        val info = MediaCodec.BufferInfo()
        var eosSeen = false

        while (!eosSeen) {
            val outIdx = try {
                enc.dequeueOutputBuffer(info, 10_000L)
            } catch (_: Throwable) {
                break
            }
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        val m = muxer ?: return
                        if (!muxerStarted) {
                            videoTrackIndex = m.addTrack(enc.outputFormat)
                            tryStartMuxerLocked()
                        }
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = enc.getOutputBuffer(outIdx)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        info.size = 0
                    }
                    if (outBuf != null && info.size > 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted) {
                                if (firstVideoPtsUs < 0L) firstVideoPtsUs = info.presentationTimeUs
                                var pts = (info.presentationTimeUs - firstVideoPtsUs).coerceAtLeast(0L)
                                if (pts <= lastVideoPtsUs) pts = lastVideoPtsUs + 1L
                                lastVideoPtsUs = pts
                                info.presentationTimeUs = pts
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                runCatching { muxer?.writeSampleData(videoTrackIndex, outBuf, info) }
                            }
                        }
                    }
                    enc.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        eosSeen = true
                    }
                }
                !isRunning.get() && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    eosSeen = true
                }
            }
        }
    }

    private fun recordAndDrainAudioLoop() {
        val rec = audioRecord ?: return
        val enc = audioEncoder ?: return
        val pcmBuf = ByteArray(4096)
        val info = MediaCodec.BufferInfo()
        var eosQueued = false

        while (true) {
            if (!eosQueued) {
                val inIdx = try {
                    enc.dequeueInputBuffer(5_000L)
                } catch (_: Throwable) {
                    -1
                }
                if (inIdx >= 0) {
                    val inBuf = enc.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        if (!isRunning.get()) {
                            enc.queueInputBuffer(
                                inIdx, 0, 0,
                                System.nanoTime() / 1000L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            eosQueued = true
                        } else {
                            val read = rec.read(pcmBuf, 0, minOf(pcmBuf.size, inBuf.remaining()))
                            if (read > 0) {
                                inBuf.put(pcmBuf, 0, read)
                                val pts = System.nanoTime() / 1000L
                                enc.queueInputBuffer(inIdx, 0, read, pts, 0)
                            } else {
                                // Release buffer cleanly without busy-spinning on empty reads
                                enc.queueInputBuffer(inIdx, 0, 0, System.nanoTime() / 1000L, 0)
                                Thread.sleep(2L)
                            }
                        }
                    }
                }
            }

            val outIdx = try {
                enc.dequeueOutputBuffer(info, 5_000L)
            } catch (_: Throwable) {
                break
            }
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        val m = muxer ?: return
                        if (!muxerStarted) {
                            audioTrackIndex = m.addTrack(enc.outputFormat)
                            tryStartMuxerLocked()
                        }
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = enc.getOutputBuffer(outIdx)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        info.size = 0
                    }
                    if (outBuf != null && info.size > 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted) {
                                if (firstAudioPtsUs < 0L) firstAudioPtsUs = info.presentationTimeUs
                                var pts = (info.presentationTimeUs - firstAudioPtsUs).coerceAtLeast(0L)
                                if (pts <= lastAudioPtsUs) pts = lastAudioPtsUs + 1L
                                lastAudioPtsUs = pts
                                info.presentationTimeUs = pts
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                runCatching { muxer?.writeSampleData(audioTrackIndex, outBuf, info) }
                            }
                        }
                    }
                    enc.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        break
                    }
                }
                eosQueued && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
            }
        }
    }

    private fun tryStartMuxerLocked() {
        val videoReady = videoTrackIndex >= 0
        val audioReady = !expectAudio || audioTrackIndex >= 0
        if (videoReady && audioReady && !muxerStarted) {
            muxer?.start()
            muxerStarted = true
        }
    }

    private fun releaseResources(copyLegacyTemp: Boolean) {
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null

        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        audioEncoder = null

        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null

        runCatching { inputSurface?.release() }
        inputSurface = null

        synchronized(muxerLock) {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
        }

        runCatching { pfd?.close() }
        pfd = null

        tempFile?.let { f ->
            if (copyLegacyTemp && f.exists()) {
                activeUri?.let { uri ->
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            f.inputStream().use { inp -> inp.copyTo(out) }
                        }
                    }
                }
            }
            runCatching { f.delete() }
        }
        tempFile = null
    }

    private fun cleanupOnFailure() {
        isRunning.set(false)
        releaseResources(copyLegacyTemp = false)
        activeUri?.let { MediaStoreSaver.finalizeVideoUri(context, it, 0L, false) }
        activeUri = null
    }

    companion object {
        private const val TAG = "VideoRecorder"
    }
}
