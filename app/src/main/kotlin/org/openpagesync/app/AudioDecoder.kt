package org.openpagesync.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Streams one audio file as mono 16-bit pcm, one codec buffer at a time; the file is never held in memory. */
object AudioDecoder {
    class Info(val sampleRate: Int, val startMs: Long)

    /**
     * Decodes [uri] starting at [startMs]. [onChunk] receives mono samples (valid up to count) and the pcm sample
     * rate. [onStart] is called once, with the real start time of the decoded audio (seek lands on a sync frame).
     * Returns normally at end of stream or when [shouldStop] turns true.
     */
    fun decode(
        context: Context,
        uri: Uri,
        startMs: Long,
        shouldStop: () -> Boolean,
        onStart: (Info) -> Unit,
        onChunk: (ShortArray, Int, Int) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("no audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            if (startMs > 0) extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val actualStartMs = maxOf(0L, extractor.sampleTime) / 1000

            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            onStart(Info(rate, if (startMs > 0) actualStartMs else 0L))

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var mono = ShortArray(8192)
            while (!shouldStop()) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        else AudioFormat.ENCODING_PCM_16BIT
                    }
                    o >= 0 -> {
                        if (info.size > 0) {
                            val out = codec.getOutputBuffer(o)!!
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            val frames = framesIn(info.size, channels, encoding)
                            if (mono.size < frames) mono = ShortArray(frames)
                            toMono(out, channels, encoding, frames, mono)
                            if (frames > 0) onChunk(mono, frames, rate)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            codec?.release()
            extractor.release()
        }
    }

    private fun bytesPerSample(encoding: Int) = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2

    private fun framesIn(bytes: Int, channels: Int, encoding: Int) = bytes / (bytesPerSample(encoding) * maxOf(1, channels))

    /** Averages all channels into [dst]; handles 16-bit and float pcm. */
    private fun toMono(src: ByteBuffer, channels: Int, encoding: Int, frames: Int, dst: ShortArray) {
        val ch = maxOf(1, channels)
        src.order(ByteOrder.nativeOrder())
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val f = src.asFloatBuffer()
            for (i in 0 until frames) {
                var sum = 0f
                for (c in 0 until ch) sum += f.get()
                dst[i] = (sum / ch * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
            }
        } else {
            val s = src.asShortBuffer()
            for (i in 0 until frames) {
                var sum = 0
                for (c in 0 until ch) sum += s.get()
                dst[i] = (sum / ch).toShort()
            }
        }
    }
}
