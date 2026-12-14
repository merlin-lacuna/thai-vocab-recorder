package app.thaivocab.practice.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper

/**
 * Plays PCM clips (mono, 16 kHz, range -1..1). One sound at a time: a new call stops the
 * current sound. Call all functions on the main thread; `onDone` runs on the main thread.
 * [onError] runs on the main thread with [FAILED] when the audio output cannot be made or
 * started for a clip; the `onDone` of that clip runs too, as after its last sample.
 */
class Player(private val onError: (String) -> Unit = {}) {
    private val main = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null

    /** The second sound of [playTogether]. */
    private var second: AudioTrack? = null

    /** Number of the current play call. A callback of an older call does nothing. */
    private var generation = 0

    /**
     * Plays [clip] at [speed] (1 = normal) without a change of pitch. [onDone] runs after
     * the last sample. It does not run when [stop] or a new play call ends the sound first.
     */
    fun play(clip: FloatArray, speed: Float = 1f, onDone: () -> Unit = {}) {
        stop()
        start(clip, speed, generation, onDone)
    }

    /**
     * Plays the parts in order (clip and speed for each part) with [gapMs] of silence
     * between two parts. [onPart] runs with the number of a part (from 0) at the moment
     * when that part starts. [onDone] runs after the last part.
     */
    fun playSequence(
        parts: List<Pair<FloatArray, Float>>, gapMs: Long = SEQUENCE_GAP_MS,
        onPart: (Int) -> Unit = {}, onDone: () -> Unit = {},
    ) {
        stop()
        val gen = generation
        fun next(i: Int) {
            if (gen != generation) return
            if (i >= parts.size) { onDone(); return }
            onPart(i)
            start(parts[i].first, parts[i].second, gen) {
                if (i + 1 < parts.size) main.postDelayed({ next(i + 1) }, gapMs) else next(i + 1)
            }
        }
        next(0)
    }

    /**
     * Plays [a] and [b] at the same moment, each at its own speed without a change of pitch
     * and at a lower volume. [onDone] runs after the last sample of the clip that ends last.
     */
    fun playTogether(a: FloatArray, speedA: Float, b: FloatArray, speedB: Float, onDone: () -> Unit = {}) {
        stop()
        if (a.isEmpty() || b.isEmpty()) { start(if (a.isEmpty()) b else a, if (a.isEmpty()) speedB else speedA, generation, onDone); return }
        val gen = generation
        try {
            val first = build(a, speedA).also { track = it }
            val other = build(b, speedB).also { second = it }
            first.setVolume(TOGETHER_VOLUME)
            other.setVolume(TOGETHER_VOLUME)
            first.play()
            other.play()
            val ms = maxOf(a.size * 1000L / RATE / speedA, b.size * 1000L / RATE / speedB).toLong()
            main.postDelayed({
                if (gen == generation) { releaseTrack(); onDone() }
            }, ms + 150)
        } catch (e: RuntimeException) {
            releaseTrack()
            main.post { if (gen == generation) { onError(FAILED); onDone() } }
        }
    }

    /** Stops the sound. The `onDone` of the stopped call does not run. */
    fun stop() {
        generation++
        main.removeCallbacksAndMessages(null)
        releaseTrack()
    }

    /** Stops the sound and frees the audio output. The player can be used again after this. */
    fun release() = stop()

    private fun releaseTrack() {
        for (t in listOfNotNull(track, second)) {
            runCatching { t.pause(); t.flush() }
            t.release()
        }
        track = null
        second = null
    }

    private fun start(clip: FloatArray, speed: Float, gen: Int, onDone: () -> Unit) {
        if (clip.isEmpty()) { onDone(); return }
        releaseTrack()
        var finished = false
        val finish = Runnable {
            if (!finished && gen == generation) {
                finished = true
                releaseTrack()
                onDone()
            }
        }
        try {
            val t = build(clip, speed)
            track = t
            t.setNotificationMarkerPosition(clip.size)
            t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(track: AudioTrack?) = finish.run()
                override fun onPeriodicNotification(track: AudioTrack?) {}
            }, main)
            t.play()
            // Some devices do not report a marker at the last sample of a static track.
            // From the calculated end on, this check reads the play position every 100 ms and
            // runs `finish` when the position is at the last sample, or 5 seconds after the
            // calculated end at the latest. `finish` runs once.
            val expectedMs = (clip.size * 1000L / RATE / speed).toLong()
            val startedAt = System.currentTimeMillis()
            val check = object : Runnable {
                override fun run() {
                    if (finished || gen != generation) return
                    val atEnd = runCatching { t.playbackHeadPosition >= clip.size }.getOrDefault(true)
                    if (atEnd || System.currentTimeMillis() - startedAt > expectedMs + 5_000) finish.run()
                    else main.postDelayed(this, 100)
                }
            }
            main.postDelayed(check, expectedMs + 100)
        } catch (e: RuntimeException) {
            // The audio output refused the clip or the speed (IllegalArgumentException,
            // IllegalStateException, UnsupportedOperationException): report it, then continue
            // as after the last sample.
            main.post { if (gen == generation) onError(FAILED) }
            main.post(finish)
        }
    }

    /**
     * Makes the audio output for [clip] with the samples written and the speed set; `play()`
     * starts it. Throws a RuntimeException when the audio output refuses the clip or the speed.
     */
    private fun build(clip: FloatArray, speed: Float): AudioTrack {
        // A float sample has 4 bytes. A long clip is played as 16-bit samples: half the memory.
        val pcm16 = if (clip.size > LONG_CLIP_SECONDS * RATE) toPcm16(clip) else null
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(if (pcm16 != null) AudioFormat.ENCODING_PCM_16BIT else AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(clip.size * (if (pcm16 != null) Short.SIZE_BYTES else Float.SIZE_BYTES))
            .build()
        try {
            val written = if (pcm16 != null) t.write(pcm16, 0, pcm16.size, AudioTrack.WRITE_BLOCKING)
            else t.write(clip, 0, clip.size, AudioTrack.WRITE_BLOCKING)
            // A negative number is an error code of AudioTrack.
            if (written < 0) throw IllegalStateException("AudioTrack.write returned $written")
            t.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
        } catch (e: RuntimeException) {
            t.release()
            throw e
        }
        return t
    }

    companion object {
        /** The volume of each clip in [playTogether]. */
        const val TOGETHER_VOLUME = 0.8f
        /** The text for [onError]. */
        const val FAILED = "Playback failed."
        /** Clips longer than this are played as 16-bit samples. */
        const val LONG_CLIP_SECONDS = 30
    }
}
