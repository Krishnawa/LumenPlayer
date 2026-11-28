package com.lumen.player

import android.content.Context
import android.media.*
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/** Decodes one track on its own thread and writes it to an AudioTrack. */
class AudioEngine(
    private val context: Context,
    private val uri: Uri,
    private val bitPerfect: Boolean,
    startMs: Long,
    startPaused: Boolean,
    private val onStatus: (String) -> Unit,
    private val onEnd: (error: String?) -> Unit
) {
    @Volatile var positionMs = startMs; private set
    @Volatile var paused = startPaused
    @Volatile private var stopped = false
    @Volatile private var seekMs = if (startMs > 0) startMs else -1L

    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private val thread = Thread({ run() }, "lumen-audio").apply { start() }

    fun seek(ms: Long) { seekMs = ms; positionMs = ms }
    fun stop() { stopped = true; thread.join(1500) }

    private fun usbDevice() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
        it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
    }

    private fun bytesPer(encoding: Int) = when (encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> 1
        AudioFormat.ENCODING_PCM_16BIT -> 2
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        else -> 4
    }

    private fun intBits(encoding: Int) = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> 16
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
        AudioFormat.ENCODING_PCM_32BIT -> 32
        else -> 0
    }

    private inner class Output(val rate: Int, val channels: Int, decodedEncoding: Int, sourceBits: Int) {
        private var usb: AudioDeviceInfo? = null
        private var encoding = AudioFormat.ENCODING_PCM_FLOAT
        private val eq = if (bitPerfect) null else Equalizer(rate, channels)
        val track: AudioTrack
        val frameBytes: Int

        init {
            val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            var status = "EQ mode (processed, not bit-perfect)"
            if (bitPerfect) status = requestBitPerfect(mask, decodedEncoding, sourceBits)
            val format = AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(encoding).build()
            frameBytes = bytesPer(encoding) * channels
            val min = AudioTrack.getMinBufferSize(rate, mask, encoding)
            val size = maxOf(min * 2, rate / 4 * frameBytes) / frameBytes * frameBytes
            track = try {
                AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
                    .setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build()
            } catch (e: Exception) { release(); throw e }
            usb?.let { track.setPreferredDevice(it) }
            onStatus("${if (sourceBits > 0) "$sourceBits-bit " else ""}${rate / 1000.0} kHz  •  $status")
        }

        private fun requestBitPerfect(mask: Int, decoded: Int, sourceBits: Int): String {
            if (Build.VERSION.SDK_INT < 34) return "Not bit-perfect: needs Android 14"
            val device = usbDevice() ?: return "Not bit-perfect: no USB DAC found"
            if (sourceBits == 0) return "Not bit-perfect: unknown source bit depth"
            // The decoder must not have thrown away bits. Float holds up to 24 bits exactly.
            val kept = if (decoded == AudioFormat.ENCODING_PCM_FLOAT) 24 else intBits(decoded)
            if (kept < sourceBits) return "Not bit-perfect: phone decoder reduced bit depth"
            val choice = audio.getSupportedMixerAttributes(device)
                .filter {
                    it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                        it.format.sampleRate == rate && it.format.channelMask == mask &&
                        intBits(it.format.encoding) >= sourceBits
                }
                .minByOrNull { intBits(it.format.encoding) }
                ?: return "Not bit-perfect: phone/DAC offers no matching mode"
            if (!audio.setPreferredMixerAttributes(attributes, device, choice))
                return "Not bit-perfect: Android refused the request"
            usb = device
            encoding = choice.format.encoding
            return "Bit-perfect requested, ${intBits(encoding)}-bit USB"
        }

        /** Converts decoder bytes to the output encoding, applying EQ if enabled. */
        fun convert(input: ByteBuffer, inEncoding: Int): ByteBuffer {
            input.order(ByteOrder.LITTLE_ENDIAN)
            val count = input.remaining() / bytesPer(inEncoding)
            val s = DoubleArray(count)
            for (i in 0 until count) s[i] = when (inEncoding) {
                AudioFormat.ENCODING_PCM_8BIT -> ((input.get().toInt() and 0xff) - 128) / 128.0
                AudioFormat.ENCODING_PCM_16BIT -> input.short / 32768.0
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                    val a = input.get().toInt() and 0xff
                    val b = input.get().toInt() and 0xff
                    val c = input.get().toInt()
                    ((c shl 16) or (b shl 8) or a) / 8388608.0
                }
                AudioFormat.ENCODING_PCM_32BIT -> input.int / 2147483648.0
                else -> input.float.toDouble()
            }
            eq?.process(s, count)
            val out = ByteBuffer.allocateDirect(count * bytesPer(encoding)).order(ByteOrder.LITTLE_ENDIAN)
            val bits = intBits(encoding)
            for (v in s) {
                if (bits == 0) { out.putFloat(v.toFloat()); continue }
                val full = 1L shl (bits - 1)
                val n = (v * full).roundToLong().coerceIn(-full, full - 1).toInt()
                when (bits) {
                    16 -> out.putShort(n.toShort())
                    24 -> { out.put(n.toByte()); out.put((n shr 8).toByte()); out.put((n shr 16).toByte()) }
                    else -> out.putInt(n)
                }
            }
            out.flip()
            return out
        }

        fun release() {
            if (Build.VERSION.SDK_INT >= 34) usb?.let { audio.clearPreferredMixerAttributes(attributes, it) }
        }
        fun close() { track.release(); release() }
    }

    private fun run() {
        val wake = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumen:audio")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var output: Output? = null
        var error: String? = null
        try {
            wake.acquire(3 * 60 * 60 * 1000L)
            val sourceBits = context.contentResolver.openInputStream(uri)?.use { readBitDepth(it) } ?: 0
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            extractor.selectTrack(index)
            var format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val raw = mime == "audio/raw"   // WAV: samples need no decoder
            if (!raw) {
                val request = MediaFormat(format)
                if (sourceBits > 16) request.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
                codec = MediaCodec.createDecoderByType(mime).apply { configure(request, null, null, 0); start() }
            }

            val info = MediaCodec.BufferInfo()
            val rawBuffer = ByteBuffer.allocateDirect(1 shl 20)
            var inputDone = false
            var baseUs = -1L
            var written = 0L

            fun encodingOf(f: MediaFormat) =
                if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                else AudioFormat.ENCODING_PCM_16BIT

            fun updatePosition(o: Output) {
                if (baseUs >= 0 && seekMs < 0) {
                    val head = o.track.playbackHeadPosition.toLong() and 0xffffffffL
                    positionMs = baseUs / 1000 + head * 1000 / o.rate
                }
            }

            fun write(data: ByteBuffer, ptsUs: Long) {
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                require(channels <= 2) { "Only mono and stereo files are supported" }
                val o = output ?: Output(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), channels,
                    encodingOf(format), sourceBits).also { output = it }
                if (baseUs < 0) baseUs = ptsUs
                val pcm = o.convert(data, encodingOf(format))
                while (pcm.hasRemaining() && !stopped && seekMs < 0) {
                    if (paused) {
                        if (o.track.playState == AudioTrack.PLAYSTATE_PLAYING) o.track.pause()
                        Thread.sleep(20); continue
                    }
                    if (o.track.playState != AudioTrack.PLAYSTATE_PLAYING) o.track.play()
                    val n = o.track.write(pcm, pcm.remaining(), AudioTrack.WRITE_NON_BLOCKING)
                    check(n >= 0) { "Audio output error $n" }
                    written += n / o.frameBytes
                    updatePosition(o)
                    if (n == 0) Thread.sleep(5)
                }
            }

            var finished = false
            while (!stopped && !finished) {
                val target = seekMs
                if (target >= 0) {
                    seekMs = -1
                    extractor.seekTo(target * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    codec?.flush()
                    output?.track?.let { it.pause(); it.flush() }
                    inputDone = false; baseUs = -1; written = 0
                }
                if (paused) {
                    output?.track?.let { if (it.playState == AudioTrack.PLAYSTATE_PLAYING) it.pause() }
                    Thread.sleep(20); continue
                }
                val c = codec
                if (c == null) {
                    rawBuffer.clear()
                    val n = extractor.readSampleData(rawBuffer, 0)
                    if (n < 0) finished = true
                    else {
                        rawBuffer.position(0); rawBuffer.limit(n)
                        write(rawBuffer, extractor.sampleTime)
                        extractor.advance()
                    }
                    continue
                }
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = c.outputFormat
                else if (o >= 0) {
                    if (info.size > 0) {
                        val b = c.getOutputBuffer(o)!!
                        b.position(info.offset); b.limit(info.offset + info.size)
                        write(b, info.presentationTimeUs)
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) finished = true
                }
            }

            // Let the buffered tail play out.
            output?.let { out ->
                if (!stopped) {
                    out.track.stop()
                    var waited = 0
                    while (!stopped && waited < 1000 &&
                        (out.track.playbackHeadPosition.toLong() and 0xffffffffL) < written) {
                        Thread.sleep(10); waited += 10
                    }
                }
            }
        } catch (e: Exception) {
            error = e.message ?: "Cannot play this file"
        } finally {
            try { codec?.release() } catch (_: Exception) {}
            try { output?.close() } catch (_: Exception) {}
            extractor.release()
            if (wake.isHeld) wake.release()
            if (!stopped) onEnd(error)
        }
    }
}
