// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.voice

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import org.froggerpro.voice.core.VoiceVault
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Microphone and speaker. Audio stays in memory; nothing unencrypted is written to the storage. */
object AudioIo {
    const val RATE = 16_000
    const val MAX_SECONDS = 600

    /**
     * Records until [stop] is set or [MAX_SECONDS] have passed, and returns the WAV file. [onLevel]
     * gets the recorded seconds and the loudest value (0..1) of the last moment. Blocks.
     */
    @SuppressLint("MissingPermission") // the screen asks before it starts this
    fun record(stop: AtomicBoolean, onLevel: (Float, Float) -> Unit): ByteArray {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw IOException("This microphone cannot record at $RATE Hz")
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE),
        )
        try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone is not available")
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("Another app is using the microphone")
            val pcm = ByteArrayOutputStream(RATE * 2 * 30)
            val block = ByteArray(RATE / 10 * 2)
            var emptyReads = 0
            while (!stop.get() && pcm.size() < MAX_SECONDS * RATE * 2) {
                val n = recorder.read(block, 0, block.size)
                if (n < 0) throw IOException("The microphone stopped (code $n)")
                if (n == 0) {
                    if (++emptyReads > 50) throw IOException("The microphone stopped returning audio")
                    continue
                }
                emptyReads = 0
                pcm.write(block, 0, n)
                onLevel(pcm.size() / (RATE * 2f), VoiceVault.loudest(block, n))
            }
            recorder.stop()
            if (pcm.size() == 0) throw IOException("Nothing was recorded")
            return VoiceVault.wavFromPcm(pcm.toByteArray(), RATE)
        } finally {
            recorder.release()
        }
    }

    /** Plays a 16-bit PCM WAV file until it ends or [stop] is set. Blocks. */
    fun play(wav: ByteArray, stop: AtomicBoolean) {
        val (start, size) = VoiceVault.dataChunk(wav)
        val stats = VoiceVault.analyzeWav(wav, 1)
        if (stats.channels !in 1..2 || stats.sampleRate <= 0) {
            throw IOException("Unsupported WAV format (${stats.sampleRate} Hz, ${stats.channels}ch)")
        }
        val mask = if (stats.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val min = AudioTrack.getMinBufferSize(stats.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw IOException("This phone cannot play ${stats.sampleRate} Hz")
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(stats.sampleRate).setChannelMask(mask).build(),
            )
            .setBufferSizeInBytes(maxOf(min, stats.sampleRate / 2))
            .build()
        try {
            track.play()
            var done = 0
            while (done < size && !stop.get()) {
                val n = track.write(wav, start + done, minOf(4096, size - done))
                if (n <= 0) throw IOException("Playback stopped (code $n)")
                done += n
            }
            if (!stop.get()) {
                track.stop() // plays what is still buffered
                val frames = done / (2 * stats.channels)
                val end = System.currentTimeMillis() + 2_000
                while (track.playbackHeadPosition < frames && !stop.get() && System.currentTimeMillis() < end) Thread.sleep(20)
            }
        } finally {
            track.release()
        }
    }
}
