package com.livecaption.app

import android.content.Context
import android.media.*
import android.media.projection.MediaProjection
import kotlinx.coroutines.*
import kotlin.math.sqrt

class AudioCaptureManager(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val onAudioChunkReady: (ByteArray) -> Unit,
    private val onAudioStreamEnd: () -> Unit = {}
) {
    companion object {
        private const val SAMPLE_RATE = 16000
        private const val STREAM_CHUNK_MS = 40 // 40ms per stream chunk untuk low latency
        private const val SILENCE_THRESHOLD = 30.0
        private const val SILENCE_TAIL_MS = 1500
        private const val SILENCE_TAIL_CHUNKS = SILENCE_TAIL_MS / STREAM_CHUNK_MS
    }

    private var audioRecord: AudioRecord? = null
    private var isRecording = false
    private var job: Job? = null

    fun startCapture(scope: CoroutineScope) {
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val chunkBytes = SAMPLE_RATE * STREAM_CHUNK_MS / 1000 * 2 // 1280 bytes per 40ms

        audioRecord = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(captureConfig)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(maxOf(minBuffer * 2, chunkBytes * 4))
            .build()

        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            android.util.Log.e("AudioCaptureManager", "AudioRecord failed to initialize")
            return
        }

        isRecording = true
        audioRecord?.startRecording()
        android.util.Log.i("AudioCaptureManager", "AudioRecord recording started successfully!")

        job = scope.launch(Dispatchers.IO) {
            val chunkBuf = ByteArray(chunkBytes)
            var offset = 0
            var isStreamingActive = false
            var silentChunks = 0

            while (isRecording && isActive) {
                val bytesRead = audioRecord?.read(chunkBuf, offset, chunkBytes - offset) ?: break
                if (bytesRead < 0) {
                    break
                }
                if (bytesRead == 0) {
                    continue
                }

                offset += bytesRead
                if (offset >= chunkBytes) {
                    val pcm = chunkBuf.copyOf()
                    offset = 0

                    if (calculateRMS(pcm) > SILENCE_THRESHOLD) {
                        isStreamingActive = true
                        silentChunks = 0
                        onAudioChunkReady(pcm)
                    } else if (isStreamingActive) {
                        silentChunks++
                        if (silentChunks <= SILENCE_TAIL_CHUNKS) {
                            onAudioChunkReady(pcm)
                        } else {
                            isStreamingActive = false
                            silentChunks = 0
                            android.util.Log.d(
                                "AudioCaptureManager",
                                "Extended silence detected, signaling audioStreamEnd"
                            )
                            onAudioStreamEnd()
                        }
                    }
                }
            }
        }
    }

    fun stopCapture() {
        isRecording = false
        job?.cancel()
        audioRecord?.stop()
        audioRecord?.release()
        audioRecord = null
    }

    private fun calculateRMS(pcm: ByteArray): Double {
        var sum = 0.0
        var i = 0
        while (i < pcm.size - 1) {
            val sample = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
            sum += sample.toDouble() * sample
            i += 2
        }
        return sqrt(sum / (pcm.size / 2))
    }
}
