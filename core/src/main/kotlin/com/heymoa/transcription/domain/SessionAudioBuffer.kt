package com.heymoa.transcription.domain

import java.time.Duration
import java.time.Instant

class SessionAudioBuffer(private val flushBytes: Long, private val flushInterval: Duration) {
    data class PendingObject(
        val captureStartSamples: Long,
        val firstChunkSeq: Int,
        val lastChunkSeq: Int,
        val audio: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is PendingObject) return false
            return captureStartSamples == other.captureStartSamples &&
                firstChunkSeq == other.firstChunkSeq &&
                lastChunkSeq == other.lastChunkSeq &&
                audio.contentEquals(other.audio)
        }

        override fun hashCode(): Int {
            var result = captureStartSamples.hashCode()
            result = 31 * result + firstChunkSeq
            result = 31 * result + lastChunkSeq
            result = 31 * result + audio.contentHashCode()
            return result
        }
    }

    data class AppendResult(val ready: PendingObject?)

    private class Chunk(val chunkSeq: Int, val captureSamples: Long, val audio: ByteArray)

    private val chunks = ArrayDeque<Chunk>()
    private var pendingBytes = 0L
    private var openedAt: Instant? = null

    val isEmpty: Boolean get() = chunks.isEmpty()

    fun append(chunkSeq: Int, captureSamples: Long, audio: ByteArray, now: Instant): AppendResult {
        require(audio.isNotEmpty()) { "빈 조각은 버퍼에 넣지 않습니다." }

        val jumped = chunks.isNotEmpty() &&
            (captureSamples != expectedNextCaptureSamples() || chunkSeq != chunks.last().chunkSeq + 1)
        if (jumped) {
            val ready = take()
            open(chunkSeq, captureSamples, audio, now)
            return AppendResult(ready)
        }

        if (chunks.isEmpty()) {
            open(chunkSeq, captureSamples, audio, now)
        } else {
            chunks.addLast(Chunk(chunkSeq, captureSamples, audio))
            pendingBytes += audio.size
        }

        val due = pendingBytes >= flushBytes || Duration.between(requireNotNull(openedAt), now) >= flushInterval
        return AppendResult(if (due) take() else null)
    }

    fun takeIfDue(now: Instant): PendingObject? {
        val opened = openedAt ?: return null
        return if (Duration.between(opened, now) >= flushInterval) take() else null
    }

    fun drain(): PendingObject? = if (chunks.isEmpty()) null else take()

    private fun expectedNextCaptureSamples(): Long {
        val last = chunks.last()
        return last.captureSamples + MeetingAxis.samplesOf(last.audio.size.toLong())
    }

    private fun open(chunkSeq: Int, captureSamples: Long, audio: ByteArray, now: Instant) {
        chunks.addLast(Chunk(chunkSeq, captureSamples, audio))
        pendingBytes = audio.size.toLong()
        openedAt = now
    }

    private fun take(): PendingObject {
        val first = chunks.first()
        val last = chunks.last()
        val audio = ByteArray(pendingBytes.toInt())
        var offset = 0
        for (chunk in chunks) {
            chunk.audio.copyInto(audio, offset)
            offset += chunk.audio.size
        }
        chunks.clear()
        pendingBytes = 0
        openedAt = null
        return PendingObject(first.captureSamples, first.chunkSeq, last.chunkSeq, audio)
    }
}
