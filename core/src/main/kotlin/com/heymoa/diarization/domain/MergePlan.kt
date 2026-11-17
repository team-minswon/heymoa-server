package com.heymoa.diarization.domain

import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis

class MergePlan private constructor(val parts: List<Part>) {
    val expectedBytes: Long = parts.sumOf { it.audioSamples } * CaptureContract.BYTES_PER_SAMPLE

    private val totalSamples: Long = parts.sumOf { it.audioSamples }

    fun toMeetingMs(mergedSamples: Long): Long {
        require(mergedSamples >= 0) { "합본 위치는 음수일 수 없습니다." }
        require(mergedSamples < totalSamples) { "합본 밖을 가리킵니다: $mergedSamples / $totalSamples" }

        var remaining = mergedSamples
        for (part in parts) {
            if (remaining < part.audioSamples) return part.toMeetingMs(remaining)
            remaining -= part.audioSamples
        }
        error("합본 위치를 세션으로 되짚지 못했습니다: $mergedSamples")
    }

    fun exclusiveEndToMeetingMs(mergedSamples: Long): Long = toMeetingMs(mergedSamples.coerceAtMost(totalSamples - 1))

    class Part(
        val transcriptionSessionId: String,
        val noteOffsetMs: Long,
        pieces: List<Piece>,
        captureOriginSamples: Long? = null,
    ) {
        val pieces: List<Piece> = pieces.sortedBy { it.captureStartSamples }

        val audioSamples: Long = pieces.sumOf { it.samples }

        // 브라우저 `currentFrame` 은 0 에서 시작하지 않습니다. 세션에 적힌 원점을 먼저 씁니다.
        private val captureOrigin: Long =
            captureOriginSamples ?: this.pieces.firstOrNull()?.captureStartSamples ?: 0

        fun toMeetingMs(sampleInPart: Long): Long {
            var remaining = sampleInPart
            for (piece in pieces) {
                if (remaining < piece.samples) {
                    val capture = (piece.captureStartSamples + remaining - captureOrigin).coerceAtLeast(0)
                    return MeetingAxis.toMeetingMs(capture, CaptureContract.SAMPLE_RATE, noteOffsetMs)
                }
                remaining -= piece.samples
            }
            error("세션 안 위치를 조각으로 되짚지 못했습니다: $sampleInPart")
        }
    }

    data class Piece(
        val s3Key: String,
        val captureStartSamples: Long,
        val samples: Long,
        val offsetSamples: Long = 0,
        val objectSamples: Long = samples,
    )

    companion object {
        fun of(parts: List<Part>): MergePlan {
            val sounded = parts.filter { it.audioSamples > 0 }
            require(sounded.isNotEmpty()) { "조립할 소리가 없습니다." }
            return MergePlan(sounded)
        }
    }
}
