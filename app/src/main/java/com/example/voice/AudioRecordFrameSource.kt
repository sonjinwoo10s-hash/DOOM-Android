package com.example.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-owner 16 kHz mono PCM16 AudioRecord capture source for standby acoustic KWS.
 *
 * Ownership contract:
 * - Strictly refuses to start without granted RECORD_AUDIO permission.
 * - Uses AtomicBoolean to guarantee no duplicate AudioRecord instances can exist simultaneously.
 * - Calls stop() and release() synchronously on [stopAndRelease] so the microphone is fully
 *   freed before SpeechRecognitionEngine acquires it for active listening.
 */
class AudioRecordFrameSource(
    private val context: Context
) : AudioFrameSource {

    private val capturing = AtomicBoolean(false)
    private val lock = Any()
    private var audioRecord: AudioRecord? = null

    override val isCapturing: Boolean
        get() = capturing.get()

    @SuppressLint("MissingPermission")
    override fun start(onPermissionDenied: () -> Unit): Result<Unit> {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            onPermissionDenied()
            return Result.failure(SecurityException("RECORD_AUDIO permission is required for standby capture."))
        }

        synchronized(lock) {
            if (capturing.get() && audioRecord != null) {
                return Result.success(Unit)
            }
            releaseLocked()

            val minBuf = AudioRecord.getMinBufferSize(
                WakeWordAudioConstants.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                return Result.failure(IllegalStateException("Device does not support 16 kHz mono PCM16 AudioRecord (code=$minBuf)."))
            }
            val bufferBytes = maxOf(minBuf * 2, WakeWordAudioConstants.CHUNK_SAMPLES * 2 * 4)

            val record = tryCreateRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferBytes)
                ?: tryCreateRecord(MediaRecorder.AudioSource.MIC, bufferBytes)
                ?: return Result.failure(IllegalStateException("Failed to initialize AudioRecord on this device."))

            return try {
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    runCatching { record.release() }
                    Result.failure(IllegalStateException("AudioRecord did not enter RECORDSTATE_RECORDING."))
                } else {
                    audioRecord = record
                    capturing.set(true)
                    Result.success(Unit)
                }
            } catch (e: SecurityException) {
                runCatching { record.release() }
                onPermissionDenied()
                Result.failure(e)
            } catch (e: Exception) {
                runCatching { record.release() }
                Result.failure(e)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun tryCreateRecord(source: Int, bufferBytes: Int): AudioRecord? {
        return runCatching {
            val r = AudioRecord(
                source,
                WakeWordAudioConstants.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
            if (r.state == AudioRecord.STATE_INITIALIZED) r else {
                r.release()
                null
            }
        }.getOrNull()
    }

    override fun readFrame(outBuffer: ShortArray): Int {
        val rec = synchronized(lock) { audioRecord } ?: return AudioRecord.ERROR_INVALID_OPERATION
        if (!capturing.get()) return 0
        return try {
            rec.read(outBuffer, 0, outBuffer.size, AudioRecord.READ_BLOCKING)
        } catch (_: IllegalStateException) {
            AudioRecord.ERROR_INVALID_OPERATION
        } catch (_: SecurityException) {
            synchronized(lock) { releaseLocked() }
            AudioRecord.ERROR_DEAD_OBJECT
        }
    }

    override fun stopAndRelease() {
        synchronized(lock) {
            releaseLocked()
        }
    }

    private fun releaseLocked() {
        capturing.set(false)
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
    }
}
