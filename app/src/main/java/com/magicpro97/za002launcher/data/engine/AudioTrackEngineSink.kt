package com.magicpro97.za002launcher.data.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.magicpro97.za002launcher.domain.engine.EnginePcmSink
import com.magicpro97.za002launcher.domain.engine.EngineSynth

/**
 * Unbound platform adapter. An admitted worker must hold the externally established, current
 * audio-priority grant; constructing this class does not request focus or inspect other apps.
 * The launcher has no qualified grant producer today, so this sink is never created in production.
 */
internal class AudioTrackEngineSink : EnginePcmSink {
    private var track: AudioTrack? = null

    override fun open(): Boolean {
        if (track != null) return false
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(EngineSynth.SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minimum = AudioTrack.getMinBufferSize(
            EngineSynth.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minimum <= 0 || minimum > EngineSynth.MAX_BUFFER_BYTES) return false
        // Native rate mismatch is not silently accepted; route qualification belongs upstream.
        if (AudioTrack.getNativeOutputSampleRate(android.media.AudioManager.STREAM_MUSIC) !=
            EngineSynth.SAMPLE_RATE) return false
        val created = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(EngineSynth.MAX_BUFFER_BYTES)
            .build()
        track = created
        if (created.state != AudioTrack.STATE_INITIALIZED ||
            created.bufferCapacityInFrames > EngineSynth.MAX_BUFFER_BYTES / 2 ||
            created.bufferSizeInFrames > EngineSynth.MAX_BUFFER_BYTES / 2) {
            release()
            return false
        }
        created.play()
        return created.playState == AudioTrack.PLAYSTATE_PLAYING
    }

    override fun write(chunk: ShortArray): Boolean {
        val t = track ?: return false
        if (chunk.size != EngineSynth.CHUNK_SAMPLES) return false
        return t.write(chunk, 0, chunk.size, AudioTrack.WRITE_NON_BLOCKING) == chunk.size
    }

    override fun release() {
        val t = track ?: return
        track = null
        try {
            if (t.state == AudioTrack.STATE_INITIALIZED) {
                t.pause()
                t.flush()
            }
        } finally {
            t.release()
        }
    }
}
