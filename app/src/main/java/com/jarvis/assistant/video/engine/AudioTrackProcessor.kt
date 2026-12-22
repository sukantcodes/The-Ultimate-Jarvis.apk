package com.jarvis.assistant.video.engine

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Decodes, validates, resamples, duration-fits, and AAC-encodes audio streams for [Mp4VideoRenderer].
 *
 * All PCM / WAV math functions have zero Android framework imports so they execute deterministically on the JVM.
 */
object AudioTrackProcessor {

    data class DecodedPcm(
        val pcm16Mono: ByteArray,
        val sampleRate: Int,
        val durationMs: Long
    )

    data class WavHeaderInfo(
        val audioFormat: Int,
        val channels: Int,
        val sampleRate: Int,
        val bitsPerSample: Int,
        val dataOffset: Int,
        val dataLength: Int
    )

    /** Parses a RIFF/WAVE header and validates that non-empty PCM16 audio samples exist. */
    fun parseWavBytes(bytes: ByteArray): DecodedPcm {
        val info = inspectWavHeader(bytes)
        require(info.audioFormat == 1) {
            "Unsupported WAV encoding (format=${info.audioFormat}); only uncompressed PCM WAV is supported."
        }
        require(info.bitsPerSample == 16) {
            "Unsupported WAV bit depth (${info.bitsPerSample}-bit); expected 16-bit PCM."
        }
        require(info.channels in 1..8) { "Invalid WAV channel count: ${info.channels}." }
        require(info.sampleRate in 8_000..192_000) { "Invalid WAV sample rate: ${info.sampleRate}." }

        val end = (info.dataOffset + info.dataLength).coerceAtMost(bytes.size)
        val usableLen = (end - info.dataOffset).coerceAtLeast(0) and 1.inv()
        require(usableLen >= 2) { "Voice/audio file has no playable PCM sample data." }

        val rawData = bytes.copyOfRange(info.dataOffset, info.dataOffset + usableLen)
        val mono = resampleAndMixToMono16(
            src = rawData,
            srcSampleRate = info.sampleRate,
            srcChannels = info.channels,
            dstSampleRate = info.sampleRate
        )
        val durationMs = pcmDurationMs(mono.size, info.sampleRate)
        require(durationMs > 0L) { "Audio file duration is zero." }
        return DecodedPcm(mono, info.sampleRate, durationMs)
    }

    internal fun inspectWavHeader(bytes: ByteArray): WavHeaderInfo {
        require(bytes.size >= 44) { "Audio file is too small or corrupted to be a valid WAV file." }
        require(
            bytes[0] == 'R'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() &&
                bytes[9] == 'A'.code.toByte() &&
                bytes[10] == 'V'.code.toByte() &&
                bytes[11] == 'E'.code.toByte()
        ) {
            "Invalid WAV RIFF/WAVE signature."
        }

        var pos = 12
        var fmtFound = false
        var audioFormat = 0
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataLength = 0

        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = readInt32Le(bytes, pos + 4)
            require(chunkSize >= 0) { "Corrupted WAV chunk size at offset $pos." }
            val payloadStart = pos + 8
            if (id == "fmt " && payloadStart + 16 <= bytes.size) {
                audioFormat = readUInt16Le(bytes, payloadStart)
                channels = readUInt16Le(bytes, payloadStart + 2)
                sampleRate = readInt32Le(bytes, payloadStart + 4)
                bitsPerSample = readUInt16Le(bytes, payloadStart + 14)
                fmtFound = true
            } else if (id == "data") {
                dataOffset = payloadStart
                dataLength = chunkSize.coerceAtMost((bytes.size - payloadStart).coerceAtLeast(0))
                break
            }
            val paddedSize = chunkSize + (chunkSize and 1)
            val next = payloadStart.toLong() + paddedSize.toLong()
            if (next > Int.MAX_VALUE || next <= pos) break
            pos = next.toInt()
        }

        require(fmtFound && dataOffset >= 0) { "WAV file is missing fmt or data chunks." }
        return WavHeaderInfo(audioFormat, channels, sampleRate, bitsPerSample, dataOffset, dataLength)
    }

    /**
     * Mixes [srcChannels] interleaved PCM16 little-endian audio down to mono and linearly resamples
     * from [srcSampleRate] to [dstSampleRate]. Pure JVM.
     */
    fun resampleAndMixToMono16(
        src: ByteArray,
        srcSampleRate: Int,
        srcChannels: Int,
        dstSampleRate: Int
    ): ByteArray {
        require(srcSampleRate > 0 && dstSampleRate > 0) { "Sample rates must be positive." }
        require(srcChannels >= 1) { "Channel count must be >= 1." }
        val bytesPerFrame = srcChannels * 2
        val srcFrames = src.size / bytesPerFrame
        if (srcFrames <= 0) return ByteArray(0)

        val monoSrc = if (srcChannels == 1) {
            ShortArray(srcFrames) { i -> readSampleLe(src, i * 2) }
        } else {
            ShortArray(srcFrames) { frame ->
                var sum = 0L
                val base = frame * bytesPerFrame
                for (ch in 0 until srcChannels) {
                    sum += readSampleLe(src, base + ch * 2).toLong()
                }
                (sum / srcChannels).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        if (srcSampleRate == dstSampleRate) {
            val out = ByteArray(monoSrc.size * 2)
            for (i in monoSrc.indices) {
                writeSampleLe(out, i * 2, monoSrc[i].toInt())
            }
            return out
        }

        val dstFrames = ((srcFrames.toLong() * dstSampleRate.toDouble()) / srcSampleRate.toDouble())
            .roundToInt()
            .coerceAtLeast(1)
        val out = ByteArray(dstFrames * 2)
        val ratio = srcSampleRate.toDouble() / dstSampleRate.toDouble()
        for (i in 0 until dstFrames) {
            val pos = i * ratio
            val idx0 = pos.toInt().coerceIn(0, srcFrames - 1)
            val idx1 = (idx0 + 1).coerceIn(0, srcFrames - 1)
            val frac = pos - idx0
            val s0 = monoSrc[idx0].toDouble()
            val s1 = monoSrc[idx1].toDouble()
            val interpolated = (s0 + (s1 - s0) * frac)
                .roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            writeSampleLe(out, i * 2, interpolated)
        }
        return out
    }

    /** Pads with trailing silence or trims (with a short 15ms fade-out) so PCM fits [targetDurationMs]. */
    fun fitAudioDuration(
        pcm16Mono: ByteArray,
        sampleRate: Int,
        targetDurationMs: Long
    ): ByteArray {
        require(sampleRate > 0) { "Sample rate must be positive." }
        if (targetDurationMs <= 0L) return ByteArray(0)
        val targetSamples = ((targetDurationMs * sampleRate.toDouble()) / 1000.0).roundToInt().coerceAtLeast(1)
        val targetBytes = targetSamples * 2
        val currentBytes = pcm16Mono.size and 1.inv()

        if (currentBytes == targetBytes) return pcm16Mono.copyOf(targetBytes)
        if (currentBytes < targetBytes) {
            val out = ByteArray(targetBytes)
            pcm16Mono.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = currentBytes)
            return out
        }

        val out = pcm16Mono.copyOf(targetBytes)
        val fadeSamples = minOf(targetSamples, (sampleRate * 15) / 1000)
        val startFadeSample = targetSamples - fadeSamples
        for (i in 0 until fadeSamples) {
            val sampleIdx = startFadeSample + i
            val factor = 1.0 - (i.toDouble() / fadeSamples.toDouble())
            val orig = readSampleLe(out, sampleIdx * 2)
            val faded = (orig * factor).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            writeSampleLe(out, sampleIdx * 2, faded)
        }
        return out
    }

    fun pcmDurationMs(byteCount: Int, sampleRate: Int): Long {
        if (byteCount < 2 || sampleRate <= 0) return 0L
        val samples = byteCount / 2
        return ((samples.toLong() * 1000L) / sampleRate.toLong()).coerceAtLeast(1L)
    }

    /** Generates a clean PCM16 mono tone (used for unit tests and audio/video sync test fixtures). */
    fun generateTonePcm16Mono(
        durationMs: Long,
        sampleRate: Int = VideoSpec.AUDIO_SAMPLE_RATE,
        frequencyHz: Double = 440.0,
        amplitude: Double = 0.25
    ): ByteArray {
        val sampleCount = ((durationMs * sampleRate.toDouble()) / 1000.0).roundToInt().coerceAtLeast(1)
        val out = ByteArray(sampleCount * 2)
        val fadeSamples = minOf(sampleCount / 4, (sampleRate * 25) / 1000).coerceAtLeast(1)
        for (i in 0 until sampleCount) {
            val env = when {
                i < fadeSamples -> i.toDouble() / fadeSamples
                i > sampleCount - fadeSamples -> (sampleCount - i).toDouble() / fadeSamples
                else -> 1.0
            }
            val value = sin(2.0 * PI * frequencyHz * i / sampleRate) * amplitude * env
            val s = (value * Short.MAX_VALUE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            writeSampleLe(out, i * 2, s)
        }
        return out
    }

    /**
     * Resolves any [AudioInputSource] to mono PCM16 at [VideoSpec.AUDIO_SAMPLE_RATE] (`44100 Hz`),
     * or returns `null` when [AudioInputSource.None] is supplied.
     */
    fun prepareMono44k(source: AudioInputSource): DecodedPcm? {
        return when (source) {
            AudioInputSource.None -> null
            is AudioInputSource.Pcm16 -> {
                val evenLen = source.pcmBytes.size and 1.inv()
                require(evenLen >= 2) { "Audio PCM buffer is empty." }
                val mono = resampleAndMixToMono16(
                    src = if (evenLen == source.pcmBytes.size) source.pcmBytes else source.pcmBytes.copyOf(evenLen),
                    srcSampleRate = source.sampleRate,
                    srcChannels = source.channels,
                    dstSampleRate = VideoSpec.AUDIO_SAMPLE_RATE
                )
                require(mono.size >= 2) { "Resampled PCM buffer is empty." }
                DecodedPcm(mono, VideoSpec.AUDIO_SAMPLE_RATE, pcmDurationMs(mono.size, VideoSpec.AUDIO_SAMPLE_RATE))
            }
            is AudioInputSource.AudioFile -> {
                val file = File(source.filePath)
                require(file.isFile && file.canRead() && file.length() > 0L) {
                    "Voice/audio file is missing or empty (${file.name}). Please record or attach a valid audio file."
                }
                val decoded = if (looksLikeWavFile(file)) {
                    parseWavBytes(file.readBytes())
                } else {
                    decodeCompressedAudioFile(file)
                }
                val mono44k = resampleAndMixToMono16(
                    src = decoded.pcm16Mono,
                    srcSampleRate = decoded.sampleRate,
                    srcChannels = 1,
                    dstSampleRate = VideoSpec.AUDIO_SAMPLE_RATE
                )
                require(mono44k.size >= 2) { "Decoded audio file contains zero playable samples." }
                DecodedPcm(mono44k, VideoSpec.AUDIO_SAMPLE_RATE, pcmDurationMs(mono44k.size, VideoSpec.AUDIO_SAMPLE_RATE))
            }
        }
    }

    private fun looksLikeWavFile(file: File): Boolean {
        if (file.name.lowercase().endsWith(".wav")) return true
        if (file.length() < 12) return false
        return runCatching {
            file.inputStream().use { ins ->
                val head = ByteArray(12)
                if (ins.read(head) < 12) return@use false
                head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() &&
                    head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte() &&
                    head[8] == 'W'.code.toByte() && head[9] == 'A'.code.toByte() &&
                    head[10] == 'V'.code.toByte() && head[11] == 'E'.code.toByte()
            }
        }.getOrDefault(false)
    }

    /** Decodes compressed audio (MP3, M4A, AAC, OGG, FLAC, etc.) via Android [MediaExtractor] + [MediaCodec]. */
    private fun decodeCompressedAudioFile(file: File): DecodedPcm {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = fmt
                    break
                }
            }
            require(trackIndex >= 0 && trackFormat != null) {
                "No audio track found in ${file.name}."
            }
            val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            var sampleRate = if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else VideoSpec.AUDIO_SAMPLE_RATE
            var channelCount = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1

            extractor.selectTrack(trackIndex)
            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(trackFormat, null, null, 0)
                start()
            }

            val pcmOut = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var emptyPolls = 0

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = decoder.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        emptyPolls++
                        if (inputDone && emptyPolls > 500) break
                    }
                    outIdx >= 0 -> {
                        emptyPolls = 0
                        val outBuf = decoder.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            outBuf.get(chunk)
                            pcmOut.write(chunk)
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            val rawBytes = pcmOut.toByteArray()
            require(rawBytes.size >= 2) { "Audio file ${file.name} decoded to zero audio samples." }
            val mono = resampleAndMixToMono16(
                src = rawBytes,
                srcSampleRate = sampleRate.coerceIn(8_000, 192_000),
                srcChannels = channelCount.coerceIn(1, 8),
                dstSampleRate = VideoSpec.AUDIO_SAMPLE_RATE
            )
            return DecodedPcm(
                pcm16Mono = mono,
                sampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
                durationMs = pcmDurationMs(mono.size, VideoSpec.AUDIO_SAMPLE_RATE)
            )
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    /** Creates and starts a standard 44.1kHz mono AAC-LC [MediaCodec] encoder. */
    internal fun createAacEncoder(
        sampleRate: Int = VideoSpec.AUDIO_SAMPLE_RATE,
        channels: Int = VideoSpec.AUDIO_CHANNEL_COUNT,
        bitrate: Int = VideoSpec.AUDIO_BITRATE
    ): MediaCodec {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
    }

    private fun readInt32Le(buf: ByteArray, offset: Int): Int {
        if (offset + 3 >= buf.size) return 0
        return (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun readUInt16Le(buf: ByteArray, offset: Int): Int {
        if (offset + 1 >= buf.size) return 0
        return (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun readSampleLe(buf: ByteArray, offset: Int): Short {
        val lo = buf[offset].toInt() and 0xFF
        val hi = buf[offset + 1].toInt() shl 8
        return (hi or lo).toShort()
    }

    private fun writeSampleLe(buf: ByteArray, offset: Int, sample: Int) {
        buf[offset] = (sample and 0xFF).toByte()
        buf[offset + 1] = ((sample shr 8) and 0xFF).toByte()
    }
}
