package com.heymoa.transcription.domain

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import java.time.Duration
import java.time.Instant

object MeetingAxis {
    fun toMeetingMs(captureSamples: Long, sampleRate: Int, noteOffsetMs: Long): Long {
        require(captureSamples >= 0) { "캡처 샘플은 음수일 수 없습니다." }
        require(sampleRate > 0) { "샘플레이트는 양수여야 합니다." }
        require(noteOffsetMs >= 0) { "회의 축 원점은 음수일 수 없습니다." }
        return noteOffsetMs + Math.floorDiv(captureSamples * 1_000L, sampleRate.toLong())
    }

    fun sessionLengthMs(
        startedAt: Instant,
        endedAt: Instant,
        captureSpanSamples: Long?,
        sampleRate: Int?,
        abandonedUntil: Instant? = null,
    ): Long {
        val captured = if (captureSpanSamples != null && captureSpanSamples > 0) {
            Math.floorDiv(captureSpanSamples * 1_000L, (sampleRate ?: CaptureContract.SAMPLE_RATE).toLong())
        } else {
            Duration.between(startedAt, endedAt).toMillis().coerceAtLeast(0)
        }
        abandonedUntil ?: return captured
        return maxOf(captured, Duration.between(startedAt, abandonedUntil).toMillis())
    }

    data class SessionSpan(
        val noteOffsetMs: Long,
        val startedAt: Instant,
        val endedAt: Instant?,
        val captureSpanSamples: Long?,
        val sampleRate: Int?,
        val endReason: TranscriptionSessionEndReason?,
        val leaseUntil: Instant?,
    ) {
        fun endMs(now: Instant?): Long {
            val ended = endedAt
                ?: return noteOffsetMs + (now?.let { Duration.between(startedAt, it).toMillis().coerceAtLeast(0) } ?: 0)
            return noteOffsetMs +
                sessionLengthMs(
                    startedAt,
                    ended,
                    captureSpanSamples,
                    sampleRate,
                    abandonedUntil(endReason, ended, leaseUntil),
                )
        }
    }

    fun lengthMs(spans: Iterable<SessionSpan>, now: Instant? = null): Long = spans.maxOfOrNull { it.endMs(now) } ?: 0

    fun abandonedUntil(endReason: TranscriptionSessionEndReason?, endedAt: Instant?, leaseUntil: Instant?): Instant? {
        if (endReason != TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT || endedAt == null) return null
        return leaseUntil?.let { minOf(it, endedAt) } ?: endedAt
    }

    fun samplesOf(bytes: Long): Long {
        require(bytes >= 0) { "바이트 수는 음수일 수 없습니다." }
        require(bytes % 2 == 0L) { "PCM16 은 짝수 바이트여야 합니다 — 홀수는 잘린 샘플입니다." }
        return bytes / 2
    }

    fun msOf(samples: Long): Long = samples * 1_000 / CaptureContract.SAMPLE_RATE
}
