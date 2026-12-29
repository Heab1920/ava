package com.heab1920.ava

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.*

/**
 * Small audio player for the file that is being transcribed right now, so the user can listen along
 * while the text is being made. Playback and scrubbing are limited to the part the engine has already
 * transcribed ([limitMs]): reaching that point pauses and waits, then continues by itself as more text arrives.
 */
@Stable
class ClipPlayer(private val ctx: Context, val uri: String?) {
    var player by mutableStateOf<MediaPlayer?>(null); private set
    var playing by mutableStateOf(false); private set
    var posMs by mutableLongStateOf(0L)
    var durMs by mutableLongStateOf(0L); private set
    /** How far playback may go: the audio already decoded into text. */
    var limitMs by mutableLongStateOf(0L); private set
    /** Paused at the edge of the transcribed part, waiting for the engine to catch up. */
    var waiting by mutableStateOf(false); private set
    var speed by mutableFloatStateOf(1f); private set

    private fun ensure(): MediaPlayer? {
        if (player == null) {
            val u = uri ?: return null
            try {
                player = MediaPlayer().apply {
                    setDataSource(ctx, Uri.parse(u)); prepare()
                    if (duration > 0) durMs = duration.toLong()
                    setOnCompletionListener { playing = false; waiting = false; posMs = durMs }
                }
            } catch (e: Exception) {
                player = null
                Toast.makeText(ctx, L.audioMissing, Toast.LENGTH_SHORT).show()
            }
        }
        return player
    }

    private fun applySpeed(p: MediaPlayer) {
        // Only touch playbackParams while playing: setting speed on a paused MediaPlayer resumes playback.
        if (p.isPlaying) try { p.playbackParams = p.playbackParams.setSpeed(speed) } catch (e: Exception) {}
    }

    private fun endMs(): Long = if (durMs > 0) minOf(limitMs, durMs) else limitMs

    /** Called as the engine decodes more of the file. Resumes automatically if playback was waiting here. */
    fun updateLimit(ms: Long) {
        val newLimit = if (ms < 0) 0 else ms
        if (newLimit == limitMs) return
        limitMs = newLimit
        if (waiting && !playing && limitMs > posMs) {
            val p = ensure() ?: return
            waiting = false
            p.seekTo(posMs.toInt()); p.start(); applySpeed(p); playing = true
        }
    }

    /** Polled while playing: keeps the position fresh and stops at the transcribed edge. */
    fun tick() {
        val p = player ?: return
        if (!playing) return
        val now = try { p.currentPosition.toLong() } catch (e: Exception) { return }
        posMs = now
        if (durMs > 0 && limitMs < durMs && now >= limitMs) {
            // The next words are not transcribed yet: hold here instead of playing untranscribed audio.
            runCatching { p.pause() }
            runCatching { p.seekTo(limitMs.toInt()) }
            posMs = limitMs
            playing = false
            waiting = true
        }
    }

    fun toggle() {
        val p = ensure() ?: return
        if (p.isPlaying) { p.pause(); playing = false; waiting = false; posMs = p.currentPosition.toLong() }
        else play()
    }

    /** Starts playback from the current position; if that is the transcribed edge, waits for more text instead. */
    fun play() {
        val p = ensure() ?: return
        if (limitMs <= 0) return // nothing transcribed yet
        if (posMs >= endMs()) {
            if (durMs > 0 && limitMs < durMs) waiting = true
            return
        }
        waiting = false
        p.seekTo(posMs.toInt()); p.start(); applySpeed(p); playing = true
    }

    /** Scrubbing never goes past the transcribed part. */
    fun seekTo(ms: Long) {
        val p = ensure() ?: return
        val target = ms.coerceIn(0, endMs())
        p.seekTo(target.toInt()); posMs = target
        waiting = false
        if (!p.isPlaying && playing) { p.start(); applySpeed(p) }
    }

    /** Plays from the given moment (tapping a word), never past the transcribed part. */
    fun playFrom(ms: Long) {
        if (limitMs <= 0) return
        posMs = ms.coerceIn(0, endMs())
        play()
    }

    fun cycleSpeed() {
        speed = when (speed) { 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; 2f -> 0.75f; else -> 1f }
        player?.let { applySpeed(it) }
    }

    fun release() { runCatching { player?.release() }; player = null; playing = false; waiting = false }
}
