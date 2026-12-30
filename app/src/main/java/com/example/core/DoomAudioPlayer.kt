package com.example.core

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.example.R

enum class DoomCue { POWER, INTERRUPT }

/**
 * Plays the original short Doctor Doom HUD sound cues (power.wav / interrupt.wav),
 * mixed independently from assistant speech (ported from gui/doom_audio.py).
 */
class DoomAudioPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val loadedIds = mutableSetOf<Int>()
    private val powerId: Int = soundPool.load(appContext, R.raw.doom_power, 1)
    private val interruptId: Int = soundPool.load(appContext, R.raw.doom_interrupt, 1)
    private var activeStreamId: Int = 0
    @Volatile
    private var pendingCue: DoomCue? = null
    @Volatile
    private var volumePercent: Int = 20

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                loadedIds.add(sampleId)
                val pending = pendingCue
                if (pending != null && idFor(pending) == sampleId && volumePercent > 0) {
                    pendingCue = null
                    playInternal(sampleId)
                }
            }
        }
    }

    private fun idFor(cue: DoomCue): Int = when (cue) {
        DoomCue.POWER -> powerId
        DoomCue.INTERRUPT -> interruptId
    }

    fun setVolume(percent: Int) {
        volumePercent = percent.coerceIn(0, 100)
        if (volumePercent == 0) {
            pendingCue = null
            if (activeStreamId != 0) {
                soundPool.stop(activeStreamId)
            }
        } else if (activeStreamId != 0) {
            val vol = volumePercent / 100f
            soundPool.setVolume(activeStreamId, vol, vol)
        }
    }

    fun play(cue: DoomCue) {
        if (volumePercent <= 0) return
        val id = idFor(cue)
        if (id in loadedIds) {
            pendingCue = null
            playInternal(id)
        } else {
            pendingCue = cue
        }
    }

    private fun playInternal(sampleId: Int) {
        if (activeStreamId != 0) {
            soundPool.stop(activeStreamId)
        }
        val vol = (volumePercent / 100f).coerceIn(0f, 1f)
        activeStreamId = soundPool.play(sampleId, vol, vol, 1, 0, 1f)
    }

    fun release() {
        soundPool.release()
    }
}
