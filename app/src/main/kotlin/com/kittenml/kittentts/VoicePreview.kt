package com.kittenml.kittentts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.kittenml.kittentts.core.DecodedAudio

/** Plays a short clip once, for auditioning voices. A new clip stops the previous one. */
object VoicePreview {
    private var track: AudioTrack? = null

    @Synchronized
    fun play(audio: DecodedAudio) {
        stop()
        if (audio.samples.isEmpty()) return
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(audio.sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(audio.samples.size * 4)
            .build()
        t.write(audio.samples, 0, audio.samples.size, AudioTrack.WRITE_BLOCKING)
        t.play()
        track = t
    }

    @Synchronized
    fun stop() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }
}
