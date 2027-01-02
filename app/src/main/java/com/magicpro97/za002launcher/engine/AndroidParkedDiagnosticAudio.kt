package com.magicpro97.za002launcher.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioDeviceCallback
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.magicpro97.za002launcher.domain.engine.EngineSynth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** No routing writes, system volume changes or alternate focus fallback. Created only per admitted tap.
 * Android public playback metadata is anonymous; this tests observed single isolated output, not OEM priority. */
internal class AndroidParkedDiagnosticAudio(context: Context) : DiagnosticAudio {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val main = Handler(Looper.getMainLooper())
    private val contextMainExecutor = context.mainExecutor
    private val fence = DiagnosticAudioFence()
    private val _invalidated = MutableStateFlow<AudioDiagnosticResult?>(null)
    val invalidated = _invalidated.asStateFlow()
    private fun revoke(reason: AudioDiagnosticResult) {
        if (fence.revoke(reason)) _invalidated.compareAndSet(null, reason)
    }
    private val openingOwn = AtomicBoolean(false)
    private val matchedConfig = AtomicReference<AudioPlaybackConfiguration?>(null)
    @Volatile private var candidateId: Int? = null
    private var track: AudioTrack? = null
    private var request: AudioFocusRequest? = null
    private var callbackRegistered = false
    private var deviceRegistered = false
    private var modeRegistered = false
    private var routeRegistered = false
    private var quiet = false
    private val zero = ShortArray(EngineSynth.CHUNK_SAMPLES)
    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            val matched = matchedConfig.get()
            if (fence.cleaning()) {
                // Own pause/release is expected to remove the diagnostic configuration.
                // A publicly observed extra/changed active configuration remains an unexpected loss.
                if (configs.size > 1 || configs.any { !expectedAttributes(it) } ||
                    (matched != null && configs.singleOrNull()?.let { it != matched } == true))
                    revoke(AudioDiagnosticResult.AUDIO_BUSY)
            } else if (!openingOwn.get()) {
                if (configs.isNotEmpty()) revoke(AudioDiagnosticResult.AUDIO_BUSY)
            } else if (matched != null) {
                if (configs.size != 1 || configs[0] != matched) revoke(AudioDiagnosticResult.AUDIO_BUSY)
            } else if (configs.size > 1 || configs.any { !expectedAttributes(it) }) revoke(AudioDiagnosticResult.AUDIO_BUSY)
        }
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            // Registration may first deliver the same existing candidate. Other output is ambiguous.
            if (addedDevices.any { it.isSink && (it.id != candidateId || it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) })
                revoke(AudioDiagnosticResult.ROUTE_UNVERIFIED)
        }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            if (removedDevices.any { it.isSink }) revoke(AudioDiagnosticResult.ROUTE_UNVERIFIED)
        }
    }
    // API31+ listener is created only when supported (ordinary read-only mode callback).
    private var modeListener: Any? = null

    private val routingCallback = AudioRouting.OnRoutingChangedListener {
        // Callback only invalidates atomically; never blocks a warning/main thread with AudioTrack IO.
        if (matchedConfig.get() != null) revoke(AudioDiagnosticResult.ROUTE_UNVERIFIED)
    }

    private fun expectedAttributes(c: AudioPlaybackConfiguration): Boolean =
        c.audioAttributes.usage == attributes.usage && c.audioAttributes.contentType == attributes.contentType

    private fun uniqueSpeaker(manager: AudioManager): AudioDeviceInfo? {
        val device = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).singleOrNull()
            ?.takeIf { it.isSink && it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: return null
        if (Build.VERSION.SDK_INT >= 33) {
            val anticipated = manager.getAudioDevicesForAttributes(attributes).singleOrNull() ?: return null
            if (anticipated.id != device.id) return null
        }
        return device
    }

    private fun actualRoutes(t: AudioTrack): List<AudioDeviceInfo> =
        if (Build.VERSION.SDK_INT >= 36) t.routedDevices else listOfNotNull(t.routedDevice)

    private fun idle(manager: AudioManager) = manager.mode == AudioManager.MODE_NORMAL &&
        !manager.isMusicActive && manager.activePlaybackConfigurations.isEmpty()

    override fun preflight(): AudioDiagnosticResult {
        val m = audio ?: return AudioDiagnosticResult.OBSERVATION_FAILED
        if (fence.denied()) return fence.reason() ?: AudioDiagnosticResult.REVOKED
        if (!idle(m)) return AudioDiagnosticResult.AUDIO_BUSY
        val id = uniqueSpeaker(m)?.id ?: return AudioDiagnosticResult.ROUTE_UNVERIFIED
        if (candidateId != null && id != candidateId) return AudioDiagnosticResult.ROUTE_UNVERIFIED
        candidateId = id
        return AudioDiagnosticResult.READY
    }

    /** On-demand read-only observation while the parked card is prepared. No focus or track.
     * Any observable change permanently revokes this candidate. No polling or retry. */
    fun prepareObserved(): AudioDiagnosticResult {
        val m = audio ?: return AudioDiagnosticResult.OBSERVATION_FAILED
        val before = preflight()
        if (before != AudioDiagnosticResult.READY) return before
        callbackRegistered = true
        m.registerAudioPlaybackCallback(playbackCallback, main)
        deviceRegistered = true
        m.registerAudioDeviceCallback(devices, main)
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = AudioManager.OnModeChangedListener { mode ->
                if (mode != AudioManager.MODE_NORMAL) revoke(AudioDiagnosticResult.AUDIO_BUSY)
            }
            modeListener = listener
            modeRegistered = true
            m.addOnModeChangedListener(contextMainExecutor, listener)
        }
        return preflight()
    }

    override fun requestFocus(consent: DiagnosticFocusConsent, admit: () -> Boolean): Boolean {
        // V4.1 permits this particular transient request despite possible interruption
        // of an unseen audio owner. Public idle is only an observation, never proof.
        if (consent != DiagnosticFocusConsent.DISCLOSED_ONE_PARKED_TEST) return false
        val m = audio ?: return false
        if (fence.denied() || !idle(m) || uniqueSpeaker(m)?.id != candidateId) return false
        if (!admit()) return false
        if (!callbackRegistered) {
            callbackRegistered = true
            m.registerAudioPlaybackCallback(playbackCallback, main)
        }
        if (fence.denied() || !idle(m)) return false
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes).setAcceptsDelayedFocusGain(false).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (change != AudioManager.AUDIOFOCUS_GAIN) revoke(AudioDiagnosticResult.FOCUS_DENIED)
            }, main).build()
        if (fence.denied() || !idle(m) || !admit()) return false
        request = focus // release even if the framework fails/throws after a partial request
        return m.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED && !fence.denied()
    }

    override fun openMuted(admit: () -> Boolean): Boolean {
        val m = audio ?: return false
        if (fence.denied() || !idle(m) || uniqueSpeaker(m)?.id != candidateId) return false
        val min = AudioTrack.getMinBufferSize(EngineSynth.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min !in 1..EngineSynth.MAX_BUFFER_BYTES ||
            AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC) != EngineSynth.SAMPLE_RATE) return false
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(EngineSynth.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        if (!admit()) return false
        val created = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(EngineSynth.MAX_BUFFER_BYTES).build()
        track = created
        if (created.state != AudioTrack.STATE_INITIALIZED ||
            created.bufferCapacityInFrames !in 1..EngineSynth.MAX_BUFFER_BYTES / 2 ||
            created.bufferSizeInFrames !in 1..EngineSynth.MAX_BUFFER_BYTES / 2 ||
            created.setVolume(0f) != AudioTrack.SUCCESS) return false
        routeRegistered = true
        created.addOnRoutingChangedListener(routingCallback, main)
        if (fence.denied() || !idle(m) || !admit()) return false
        openingOwn.set(true)
        created.play()
        return created.playState == AudioTrack.PLAYSTATE_PLAYING && !fence.denied()
    }

    override fun writeSilence(): Boolean {
        val t = track ?: return false
        return !quiet && !fence.denied() &&
            t.write(zero, 0, zero.size, AudioTrack.WRITE_NON_BLOCKING) == zero.size && !fence.denied()
    }

    override fun observedRouteAndIsolation(): DiagnosticRouteObservation {
        val m = audio ?: return DiagnosticRouteObservation.REJECTED
        val t = track ?: return DiagnosticRouteObservation.REJECTED
        if (fence.denied() || m.mode != AudioManager.MODE_NORMAL || uniqueSpeaker(m)?.id != candidateId ||
            t.playState != AudioTrack.PLAYSTATE_PLAYING) return DiagnosticRouteObservation.REJECTED
        val routes = actualRoutes(t)
        if (routes.size > 1) return DiagnosticRouteObservation.REJECTED
        val routed = routes.singleOrNull()
        if (routed != null && (routed.id != candidateId || routed.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
            return DiagnosticRouteObservation.REJECTED
        val configs = m.activePlaybackConfigurations
        if (configs.size > 1 || configs.any { !expectedAttributes(it) }) return DiagnosticRouteObservation.REJECTED
        val observed = configs.singleOrNull()
        if (routed == null || observed == null) return if (matchedConfig.get() == null && !quiet)
            DiagnosticRouteObservation.WAITING_MUTED else DiagnosticRouteObservation.REJECTED
        val first = matchedConfig.get()
        if (first == null) matchedConfig.compareAndSet(null, observed)
        if (matchedConfig.get() != observed || fence.denied()) return DiagnosticRouteObservation.REJECTED
        return DiagnosticRouteObservation.MATCHED
    }

    override fun unmuteQuiet(admit: () -> Boolean): Boolean {
        val t = track ?: return false
        if (quiet || observedRouteAndIsolation() != DiagnosticRouteObservation.MATCHED || !admit()) return false
        // Track-local gain only, combined with synthetic 20% feature gain and existing digital ceiling.
        quiet = t.setVolume(0.25f) == AudioTrack.SUCCESS
        return quiet && !fence.denied()
    }

    override fun writeAudible(pcm: ShortArray, admit: () -> Boolean): Boolean {
        val t = track ?: return false
        if (!quiet || matchedConfig.get() == null || pcm.size != EngineSynth.CHUNK_SAMPLES) return false
        return writeIfIsolated(::observedRouteAndIsolation, admit, { !fence.denied() }) {
            t.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING) == pcm.size
        }
    }

    override fun unexpectedInvalidation(): Boolean = fence.unexpectedlyRevoked()

    override fun release() {
        fence.beginCleanup()
        try { releasePlatform() } finally {
            fence.endCleanup()
            matchedConfig.set(null)
        }
    }

    private fun releasePlatform() {
        val t = track.also { track = null }
        val m = audio
        try {
            if (t != null) {
                try {
                    if (routeRegistered) t.removeOnRoutingChangedListener(routingCallback)
                } finally {
                    try {
                        if (t.state == AudioTrack.STATE_INITIALIZED) {
                            try { t.setVolume(0f) } finally { try { t.pause() } finally { t.flush() } }
                        }
                    } finally { t.release() }
                }
            }
        } finally {
            try {
                try {
                    if (callbackRegistered) m?.unregisterAudioPlaybackCallback(playbackCallback)
                } finally {
                    try { if (deviceRegistered) m?.unregisterAudioDeviceCallback(devices) }
                    finally {
                        if (Build.VERSION.SDK_INT >= 31 && modeRegistered)
                            (modeListener as? AudioManager.OnModeChangedListener)?.let { m?.removeOnModeChangedListener(it) }
                    }
                }
            } finally {
                request?.let { m?.abandonAudioFocusRequest(it) }
                request = null
                callbackRegistered = false
                deviceRegistered = false
                modeRegistered = false
                modeListener = null
                routeRegistered = false
                quiet = false
            }
        }
    }
}
