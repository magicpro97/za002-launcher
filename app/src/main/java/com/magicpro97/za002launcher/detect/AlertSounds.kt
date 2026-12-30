package com.magicpro97.za002launcher.detect

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.domain.adas.AdasAlertKind
import com.magicpro97.za002launcher.domain.adas.SoundOutcome
import com.magicpro97.za002launcher.domain.engine.EngineWarningVeto
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The notification stream as always, unless the unit has it at zero: then a stream that can be heard. */
internal fun audibleStream(volumeOf: (Int) -> Int): Int =
    listOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM)
        .firstOrNull { volumeOf(it) > 0 } ?: AudioManager.STREAM_NOTIFICATION

/** Counts beeps and the reasons for silence, so ten seconds of alerts make one line. */
internal class SoundTally {
    private val counts = LinkedHashMap<String, Int>()
    private var detail = ""

    val isEmpty get() = counts.isEmpty()

    fun note(what: String, outcome: String, detail: String = "") {
        counts.merge("$what.$outcome", 1, Int::plus)
        if (detail.isNotEmpty()) this.detail = " $detail"
    }

    fun drain(): String = (counts.entries.joinToString(" ") { "${it.key}=${it.value}" } + detail).also {
        counts.clear()
        detail = ""
    }
}

/** Every sound the launcher makes for the driver. It never changes a volume. Main thread only. */
@Singleton
internal class AlertSounds @Inject constructor(
    @ApplicationContext context: Context,
    private val appLog: AppLog,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val tally = SoundTally()
    internal val engineWarningVeto = EngineWarningVeto()
    private var tone: ToneGenerator? = null

    /** Music is only turned down while a tone sounds. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
    ).build()
    private fun releaseTone() {
        tone?.release()
        tone = null
        audio?.abandonAudioFocusRequest(focus)
    }
    private val finish = Runnable {
        releaseTone()
        engineWarningVeto.finish()
    }
    private val flush = Runnable { if (!tally.isEmpty) appLog.writeProbe("alert sound ${tally.drain()} ${volumes()}") }

    fun alert(kind: AdasAlertKind) = play(
        kind.name,
        when {
            kind.isCritical -> ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD
            kind == AdasAlertKind.LANE_DEPARTURE -> ToneGenerator.TONE_PROP_BEEP
            else -> ToneGenerator.TONE_PROP_BEEP2
        },
        if (kind.isCritical) 240 else 160,
    )

    /** Softer and lower than any danger. */
    fun leadLeft() = play("LEAD", ToneGenerator.TONE_PROP_ACK, 200, volume = 60)

    fun test() {
        play("TEST", ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600)
        main.removeCallbacks(flush)
        flush.run()
    }

    fun silent(what: String, outcome: SoundOutcome, detail: String = "") = note(what, outcome.name, detail)

    private fun play(what: String, type: Int, durationMs: Int, volume: Int = 85) {
        engineWarningVeto.begin() // in-memory only, before any warning platform operation
        val stream = audibleStream(::volume)
        val outcome = runCatching {
            releaseTone()
            audio?.requestAudioFocus(focus)
            val generator = ToneGenerator(stream, volume).also { tone = it }
            check(generator.startTone(type, durationMs)) { "startTone" }
            if (volume(stream) > 0) "PLAY" else "PLAY_VOL0"
        }.getOrElse { "ERROR_${it.message?.take(40)?.replace(' ', '_')}" }
        main.removeCallbacks(finish)
        main.postDelayed(finish, durationMs + 250L)
        note(what, outcome, "stream=$stream")
    }

    private fun note(what: String, outcome: String, detail: String) {
        if (tally.isEmpty) main.postDelayed(flush, LOG_MS)
        tally.note(what, outcome, detail)
    }

    private fun volume(stream: Int): Int = runCatching { audio?.getStreamVolume(stream) }.getOrNull() ?: 0

    private fun volumes(): String = listOf(
        "notif" to AudioManager.STREAM_NOTIFICATION, "music" to AudioManager.STREAM_MUSIC, "alarm" to AudioManager.STREAM_ALARM,
    ).joinToString(" ") { (name, stream) ->
        "$name=${volume(stream)}/${runCatching { audio?.getStreamMaxVolume(stream) }.getOrNull()}"
    } + " musicOn=${audio?.isMusicActive}"

    private companion object {
        const val LOG_MS = 10_000L
    }
}
