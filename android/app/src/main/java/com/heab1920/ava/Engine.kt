package com.heab1920.ava
import android.content.Context
import android.media.*
import android.net.Uri
import org.json.JSONArray
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.min

/**
 * The TinyASR engine keeps one native file session, so only one transcription may touch it at a time.
 * [lock] serializes every call, and each run carries its own [CancelToken]: cancelling one run and starting the
 * next at once can no longer make two runs share the native state (the next waits until the first has freed it).
 */
class CancelToken { private val flag = AtomicBoolean(false); fun cancel() = flag.set(true); val isCancelled get() = flag.get() }

object Engine {
    private val lock = ReentrantLock()
    /** Bump when the bundled models change, so a phone recopies them. */
    private const val MODELS_VERSION = 1
    private val MODEL_FILES = listOf("en-fa.tzf", "silero_vad.onnx", "tinypar.tpar")

    /**
     * Copies the bundled models out of the APK once. Each file is written to a .part file and renamed only when
     * complete, and a marker is written last: a copy cut short (app killed, phone full) is redone on the next run
     * instead of loading a broken model forever.
     */
    private fun ensureModels(ctx: Context): Triple<File, File, File> {
        val dir = File(ctx.filesDir, "models").apply { mkdirs() }
        val marker = File(dir, ".ok-v$MODELS_VERSION")
        val ok = marker.exists() && MODEL_FILES.all { File(dir, it).length() > 0L }
        if (!ok) {
            marker.delete()
            for (name in MODEL_FILES) {
                val dst = File(dir, name); val part = File(dir, "$name.part")
                part.delete()
                ctx.assets.open("models/$name").use { i -> part.outputStream().use { o -> i.copyTo(o, 1 shl 16); o.fd.sync() } }
                if (part.length() == 0L) throw IllegalStateException("Model copy failed: $name")
                dst.delete()
                if (!part.renameTo(dst)) throw IllegalStateException("Model copy failed: $name")
            }
            marker.writeText(MODEL_FILES.joinToString("\n") { "$it ${File(dir, it).length()}" })
        }
        return Triple(File(dir, MODEL_FILES[0]), File(dir, MODEL_FILES[1]), File(dir, MODEL_FILES[2]))
    }

    fun duration(ctx: Context, uri: Uri): Double {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(ctx, uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true && f.containsKey(MediaFormat.KEY_DURATION))
                    return f.getLong(MediaFormat.KEY_DURATION) / 1e6
            }
            0.0
        } catch (e: Exception) { 0.0 } finally { ex.release() }
    }

    /**
     * Decodes via MediaCodec, resamples to 16k mono, streams words.
     * onProgress gets the share of the recording the engine has actually decoded into text (not just read from disk).
     */
    fun transcribe(ctx: Context, uri: Uri, lang: String, keywords: String, beam: Int, token: CancelToken,
                   onWords: (List<Word>) -> Unit, onProgress: (Float) -> Unit): List<Word> = lock.withLock {
        if (token.isCancelled) throw InterruptedException("Cancelled")
        val (asr, vad, para) = ensureModels(ctx)
        val err = TinyAsr.nativeLoad(asr.absolutePath, vad.absolutePath, para.absolutePath)
        require(err.isEmpty()) { "Model load failed: $err" }
        val err2 = TinyAsr.nativeNewFile(lang, keywords, beam.coerceIn(1, 8))
        require(err2.isEmpty()) { err2 }
        val all = mutableListOf<Word>()
        var totalSec = 0.0
        var lastProgress = -1f
        fun report(force: Boolean = false) {
            if (totalSec <= 0) return
            val pos = TinyAsr.nativePosition()
            if (pos < 0) return
            val p = min(0.99f, (pos / totalSec).toFloat())
            if (force || p - lastProgress > 0.002f) { lastProgress = p; onProgress(p) }
        }
        fun drain() {
            while (true) {
                val json = TinyAsr.nativeNext() ?: break
                val arr = JSONArray(json); val ws = mutableListOf<Word>()
                for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); ws += Word(o.optString("text"), o.optDouble("start"), o.optDouble("end")) }
                if (ws.isNotEmpty()) { all += ws; onWords(ws) }
            }
            report()
        }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(ctx, uri, null)
            var track = -1; var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; format = f; break }
            }
            require(track >= 0 && format != null) { "No audio track found" }
            extractor.selectTrack(track)
            val mime = format!!.getString(MediaFormat.KEY_MIME)!!
            val c = MediaCodec.createDecoderByType(mime); codec = c
            c.configure(format, null, null, 0); c.start()
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            val totalUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            totalSec = totalUs / 1e6
            val info = MediaCodec.BufferInfo()
            var inputDone = false; var outputDone = false
            // Primitive growable buffer with head index: O(n), no boxing, no removeAt(0)
            var buf = FloatArray(16000 * 20); var start = 0; var end = 0
            fun ensure(extra: Int) {
                if (end + extra <= buf.size) return
                val used = end - start
                if (used + extra <= buf.size) { System.arraycopy(buf, start, buf, 0, used) }
                else { val nb = FloatArray(maxOf(buf.size * 2, used + extra)); System.arraycopy(buf, start, nb, 0, used); buf = nb }
                start = 0; end = used
            }
            var resamplePos = 0.0
            var scratchF = FloatArray(0); var scratchS = ShortArray(0); var framesBuf = FloatArray(0)
            fun feedMono(samples: FloatArray, len: Int, rate: Int) {
                if (rate == 16000) { ensure(len); System.arraycopy(samples, 0, buf, end, len); end += len }
                else {
                    val step = rate.toDouble() / 16000.0
                    ensure((len / step).toInt() + 2)
                    var i = resamplePos
                    while (i < len - 1) {
                        val idx = i.toInt(); val frac = (i - idx).toFloat()
                        buf[end++] = samples[idx] * (1 - frac) + samples[idx + 1] * frac
                        i += step
                    }
                    resamplePos = i - (len - 1)
                }
                while (end - start >= 16000 * 10 && !token.isCancelled) {
                    TinyAsr.nativePushRange(buf, start, 16000 * 10); start += 16000 * 10
                    if (start == end) { start = 0; end = 0 }
                    drain()
                }
            }
            while (!outputDone && !token.isCancelled) {
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(1000)
                    if (inIdx >= 0) {
                        val ib = c.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(ib, 0)
                        if (size < 0) { c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { c.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0); extractor.advance() }
                    }
                }
                val outIdx = c.dequeueOutputBuffer(info, 1000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = c.outputFormat
                        if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val ob = c.getOutputBuffer(outIdx)!!
                            ob.position(info.offset); ob.limit(info.offset + info.size)
                            val isFloat = c.outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                c.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            val frameCount: Int
                            if (isFloat) {
                                val fb = ob.order(ByteOrder.nativeOrder()).asFloatBuffer()
                                if (scratchF.size < fb.remaining()) scratchF = FloatArray(fb.remaining())
                                val n = fb.remaining(); fb.get(scratchF, 0, n)
                                frameCount = n / channels
                                if (framesBuf.size < frameCount) framesBuf = FloatArray(frameCount)
                                for (fr in 0 until frameCount) { var sm = 0f; for (ch in 0 until channels) sm += scratchF[fr * channels + ch]; framesBuf[fr] = sm / channels }
                            } else {
                                val sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                if (scratchS.size < sb.remaining()) scratchS = ShortArray(sb.remaining())
                                val n = sb.remaining(); sb.get(scratchS, 0, n)
                                frameCount = n / channels
                                if (framesBuf.size < frameCount) framesBuf = FloatArray(frameCount)
                                val inv = 1f / (32768f * channels)
                                for (fr in 0 until frameCount) { var sm = 0f; for (ch in 0 until channels) sm += scratchS[fr * channels + ch]; framesBuf[fr] = sm * inv }
                            }
                            feedMono(framesBuf, frameCount, sampleRate)
                        }
                        c.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (!token.isCancelled) {
                if (end > start) TinyAsr.nativePushRange(buf, start, end - start)
                TinyAsr.nativeFinish(); drain(); onProgress(1f)
            }
        } finally {
            // Always hand the decoder and the native session back, even when decoding failed half-way.
            codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
            runCatching { extractor.release() }
            TinyAsr.nativeFreeFile()
        }
        if (token.isCancelled) throw InterruptedException("Cancelled")
        all
    }
}
