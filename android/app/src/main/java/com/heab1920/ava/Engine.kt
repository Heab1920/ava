package com.heab1920.ava
import android.content.Context
import android.media.*
import android.net.Uri
import org.json.JSONArray
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

object Engine {
    @Volatile var cancelled = false
    private fun ensureModels(ctx: Context): Triple<File, File, File> {
        val dir = File(ctx.filesDir, "models").apply { mkdirs() }
        fun copy(name: String): File {
            val f = File(dir, name)
            if (!f.exists() || f.length() == 0L) ctx.assets.open("models/$name").use { i -> f.outputStream().use { i.copyTo(it) } }
            return f
        }
        return Triple(copy("en-fa.tzf"), copy("silero_vad.onnx"), copy("tinypar.tpar"))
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
    /** Decodes via MediaCodec, resamples to 16k mono, streams words. onProgress(fractionOfFileDecoded) */
    fun transcribe(ctx: Context, uri: Uri, lang: String, keywords: String, beam: Int,
                   onWords: (List<Word>) -> Unit, onProgress: (Float) -> Unit): List<Word> {
        cancelled = false
        val (asr, vad, para) = ensureModels(ctx)
        val err = TinyAsr.nativeLoad(asr.absolutePath, vad.absolutePath, para.absolutePath)
        require(err.isEmpty()) { "Model load failed: $err" }
        val err2 = TinyAsr.nativeNewFile(lang, keywords, beam.coerceIn(1, 8))
        require(err2.isEmpty()) { err2 }
        val all = mutableListOf<Word>()
        fun drain() {
            while (true) {
                val json = TinyAsr.nativeNext() ?: break
                val arr = JSONArray(json); val ws = mutableListOf<Word>()
                for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); ws += Word(o.optString("text"), o.optDouble("start"), o.optDouble("end")) }
                if (ws.isNotEmpty()) { all += ws; onWords(ws) }
            }
        }
        val extractor = MediaExtractor()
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
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0); codec.start()
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            val totalUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val info = MediaCodec.BufferInfo()
            var inputDone = false; var outputDone = false; var lastProgress = -1f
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
                while (end - start >= 16000 * 10) {
                    TinyAsr.nativePushRange(buf, start, 16000 * 10); start += 16000 * 10
                    if (start == end) { start = 0; end = 0 }
                    drain()
                }
            }
            while (!outputDone && !cancelled) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(1000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) { codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            if (totalUs > 0) { val pr = min(1f, extractor.sampleTime.toFloat() / totalUs); if (pr - lastProgress > 0.002f) { lastProgress = pr; onProgress(pr) } }
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 1000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val buf = codec.getOutputBuffer(outIdx)!!
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val isFloat = codec.outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                codec.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            val frameCount: Int
                            if (isFloat) {
                                val fb = buf.order(ByteOrder.nativeOrder()).asFloatBuffer()
                                if (scratchF.size < fb.remaining()) scratchF = FloatArray(fb.remaining())
                                val n = fb.remaining(); fb.get(scratchF, 0, n)
                                frameCount = n / channels
                                if (framesBuf.size < frameCount) framesBuf = FloatArray(frameCount)
                                for (fr in 0 until frameCount) { var sm = 0f; for (c in 0 until channels) sm += scratchF[fr * channels + c]; framesBuf[fr] = sm / channels }
                            } else {
                                val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                if (scratchS.size < sb.remaining()) scratchS = ShortArray(sb.remaining())
                                val n = sb.remaining(); sb.get(scratchS, 0, n)
                                frameCount = n / channels
                                if (framesBuf.size < frameCount) framesBuf = FloatArray(frameCount)
                                val inv = 1f / (32768f * channels)
                                for (fr in 0 until frameCount) { var sm = 0f; for (c in 0 until channels) sm += scratchS[fr * channels + c]; framesBuf[fr] = sm * inv }
                            }
                            feedMono(framesBuf, frameCount, sampleRate)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            codec.stop(); codec.release()
            if (!cancelled) {
                if (end > start) TinyAsr.nativePushRange(buf, start, end - start)
                TinyAsr.nativeFinish(); drain(); onProgress(1f)
            }
        } finally {
            extractor.release(); TinyAsr.nativeFreeFile()
        }
        if (cancelled) throw InterruptedException("Cancelled")
        return all
    }
}
