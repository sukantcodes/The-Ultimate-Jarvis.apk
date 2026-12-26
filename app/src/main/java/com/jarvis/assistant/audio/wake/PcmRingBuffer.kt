package com.jarvis.assistant.audio.wake

import java.util.ArrayDeque

/**
 * Pure-JVM RAM-only circular PCM buffer (16 kHz mono 16-bit PCM).
 *
 * Audio rotates strictly in volatile memory (default 3 seconds = 96,000 bytes).
 * Older bytes are continuously overwritten and discarded forever — never written to disk
 * and never uploaded. On a wake hit, [snapshotLastMs] extracts only the pre-wake window
 * (e.g. 1.5s) so the user's opening words and immediate pre-wake sentence arrive intact.
 */
class PcmRingBuffer(
    val sampleRateHz: Int = SAMPLE_RATE_HZ,
    val capacityMs: Long = MAX_DURATION_MS
) {
    private val bytesPerMs: Int = (sampleRateHz * BYTES_PER_SAMPLE) / 1000
    private val capacityBytes: Int = (capacityMs * bytesPerMs).toInt().coerceAtLeast(bytesPerMs)
    private val buffer = ByteArray(capacityBytes)
    private var writePos = 0
    private var totalWritten = 0L

    @Synchronized
    fun write(chunk: ByteArray, length: Int = chunk.size) {
        if (length <= 0) return
        val safeLen = length.coerceAtMost(chunk.size)
        var srcOffset = 0
        var remaining = safeLen
        if (remaining >= capacityBytes) {
            // Keep only the trailing capacityBytes window
            srcOffset = remaining - capacityBytes
            remaining = capacityBytes
            System.arraycopy(chunk, srcOffset, buffer, 0, capacityBytes)
            writePos = 0
            totalWritten += safeLen
            return
        }
        val firstPart = minOf(remaining, capacityBytes - writePos)
        System.arraycopy(chunk, srcOffset, buffer, writePos, firstPart)
        writePos = (writePos + firstPart) % capacityBytes
        val secondPart = remaining - firstPart
        if (secondPart > 0) {
            System.arraycopy(chunk, srcOffset + firstPart, buffer, 0, secondPart)
            writePos = secondPart
        }
        totalWritten += safeLen
    }

    /** Copies up to the last [durationMs] of PCM bytes in chronological order. */
    @Synchronized
    fun snapshotLastMs(durationMs: Long): ByteArray {
        val available = minOf(totalWritten, capacityBytes.toLong()).toInt()
        if (available == 0 || durationMs <= 0L) return ByteArray(0)
        val wanted = (durationMs * bytesPerMs).toInt().coerceAtLeast(0)
        // Align to 2-byte PCM16 sample boundary
        val count = minOf(available, wanted) and 1.inv()
        if (count <= 0) return ByteArray(0)
        val out = ByteArray(count)
        var start = writePos - count
        if (start < 0) start += capacityBytes
        val firstPart = minOf(count, capacityBytes - start)
        System.arraycopy(buffer, start, out, 0, firstPart)
        val secondPart = count - firstPart
        if (secondPart > 0) {
            System.arraycopy(buffer, 0, out, firstPart, secondPart)
        }
        return out
    }

    @Synchronized
    fun snapshotAll(): ByteArray = snapshotLastMs(capacityMs)

    @Synchronized
    fun bufferedBytes(): Int = minOf(totalWritten, capacityBytes.toLong()).toInt()

    @Synchronized
    fun bufferedMs(): Long = bufferedBytes().toLong() / bytesPerMs.toLong()

    @Synchronized
    fun clear() {
        buffer.fill(0)
        writePos = 0
        totalWritten = 0L
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val BYTES_PER_SAMPLE = 2
        const val MAX_DURATION_MS = 3_000L
        const val CHUNK_BYTES_20MS = 640
    }
}

/**
 * Holds a full spoken utterance (up to 20 seconds = 640 KB in RAM) while the
 * ASR/Gemini WebSocket connects, replacing the old 1.2s cap so zero words are lost.
 */
class UtterancePreConnectQueue(
    private val maxBytes: Int = DEFAULT_MAX_BYTES
) {
    private val chunks = ArrayDeque<ByteArray>()
    private var totalBytes = 0

    @Synchronized
    fun enqueue(pcmChunk: ByteArray) {
        if (pcmChunk.isEmpty()) return
        val copy = pcmChunk.copyOf()
        chunks.addLast(copy)
        totalBytes += copy.size
        while (totalBytes > maxBytes && chunks.isNotEmpty()) {
            totalBytes -= chunks.removeFirst().size
        }
    }

    @Synchronized
    fun drainAll(): List<ByteArray> {
        if (chunks.isEmpty()) return emptyList()
        val out = ArrayList<ByteArray>(chunks.size)
        while (chunks.isNotEmpty()) {
            out.add(chunks.removeFirst())
        }
        totalBytes = 0
        return out
    }

    @Synchronized
    fun drainMerged(): ByteArray {
        if (totalBytes <= 0) return ByteArray(0)
        val out = ByteArray(totalBytes)
        var offset = 0
        while (chunks.isNotEmpty()) {
            val chunk = chunks.removeFirst()
            System.arraycopy(chunk, 0, out, offset, chunk.size)
            offset += chunk.size
        }
        totalBytes = 0
        return out
    }

    @Synchronized
    fun sizeBytes(): Int = totalBytes

    @Synchronized
    fun isEmpty(): Boolean = chunks.isEmpty()

    @Synchronized
    fun clear() {
        chunks.clear()
        totalBytes = 0
    }

    companion object {
        // 20 seconds of 16 kHz mono 16-bit PCM = 640,000 bytes (~625 KB RAM)
        const val DEFAULT_MAX_BYTES = 16_000 * 2 * 20
    }
}
