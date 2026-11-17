package com.heymoa.transcription.domain

import java.time.Instant
import java.util.TreeMap

class AudioObject private constructor(
    val id: String?,
    val transcriptionSessionId: String,
    val objectSeq: Int,
    val s3Key: String,
    val bytes: Long,
    val checksum: String,
    val firstChunkSeq: Int,
    val lastChunkSeq: Int,
    val captureStartSamples: Long,
    val epoch: Int,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    val captureEndSamples: Long
        get() = captureStartSamples + bytes / CaptureContract.BYTES_PER_SAMPLE

    data class Retained(val source: AudioObject, val captureStartSamples: Long, val captureEndSamples: Long) {
        val samples: Long get() = captureEndSamples - captureStartSamples

        val offsetSamples: Long get() = captureStartSamples - source.captureStartSamples
    }

    companion object {
        fun create(
            transcriptionSessionId: String,
            objectSeq: Int,
            s3Key: String,
            bytes: Long,
            checksum: String,
            firstChunkSeq: Int,
            lastChunkSeq: Int,
            captureStartSamples: Long,
            epoch: Int = 0,
        ): AudioObject {
            require(objectSeq >= 0) { "오브젝트 순번은 음수일 수 없습니다." }
            require(s3Key.isNotBlank()) { "S3 키는 비어 있을 수 없습니다." }
            require(bytes > 0) { "오브젝트는 비어 있을 수 없습니다." }
            require(bytes % CaptureContract.BYTES_PER_SAMPLE == 0L) { "오브젝트 크기는 짝수 byte여야 합니다." }
            require(checksum.isNotBlank()) { "체크섬은 비어 있을 수 없습니다." }
            require(firstChunkSeq >= 0) { "첫 조각 번호는 음수일 수 없습니다." }
            require(lastChunkSeq >= firstChunkSeq) { "마지막 조각 번호는 첫 조각 번호보다 작을 수 없습니다." }
            require(captureStartSamples >= 0) { "캡처 시작 위치는 음수일 수 없습니다." }
            return AudioObject(
                null,
                transcriptionSessionId,
                objectSeq,
                s3Key,
                bytes,
                checksum,
                firstChunkSeq,
                lastChunkSeq,
                captureStartSamples,
                epoch,
                null,
                null,
            )
        }

        fun restore(
            id: String,
            transcriptionSessionId: String,
            objectSeq: Int,
            s3Key: String,
            bytes: Long,
            checksum: String,
            firstChunkSeq: Int,
            lastChunkSeq: Int,
            captureStartSamples: Long,
            epoch: Int,
            createdAt: Instant,
            updatedAt: Instant,
        ): AudioObject = AudioObject(
            id,
            transcriptionSessionId,
            objectSeq,
            s3Key,
            bytes,
            checksum,
            firstChunkSeq,
            lastChunkSeq,
            captureStartSamples,
            epoch,
            createdAt,
            updatedAt,
        )

        fun retain(objects: List<AudioObject>): List<Retained> =
            objects.groupBy { it.transcriptionSessionId }.values.flatMap(::retainSession)

        fun measure(objects: List<AudioObject>, captureOriginSamples: Long? = null): Pair<Long, Long> {
            val samples = retain(objects).sumOf { it.samples }
            if (objects.isEmpty()) return samples to 0
            val origin = captureOriginSamples ?: objects.minOf { it.captureStartSamples }
            return samples to (objects.maxOf { it.captureEndSamples } - origin).coerceAtLeast(0)
        }

        fun missingSamples(
            objects: List<AudioObject>,
            captureOriginSamples: Long?,
            receivedSpanSamples: Long,
            storedThroughSeq: Int = -1,
        ): Long {
            val sorted = objects.sortedBy { it.firstChunkSeq }
            val origin = captureOriginSamples ?: sorted.firstOrNull()?.captureStartSamples ?: return receivedSpanSamples
            var throughSeq = -1
            var endSamples = origin
            var missing = 0L
            for (candidate in sorted) {
                if (candidate.lastChunkSeq <= throughSeq) continue
                val lastMissingSeq = candidate.firstChunkSeq - 1
                if (lastMissingSeq > throughSeq && lastMissingSeq > storedThroughSeq) {
                    val bound = (lastMissingSeq - throughSeq) * MAX_CHUNK_SAMPLES
                    missing += (candidate.captureStartSamples - endSamples).coerceIn(0, bound)
                }
                throughSeq = candidate.lastChunkSeq
                endSamples = maxOf(endSamples, candidate.captureEndSamples)
            }
            return missing + (origin + receivedSpanSamples - endSamples).coerceAtLeast(0)
        }

        private const val MAX_CHUNK_SAMPLES =
            CaptureContract.MAX_FRAME_BYTES / CaptureContract.BYTES_PER_SAMPLE.toLong()

        private fun retainSession(objects: List<AudioObject>): List<Retained> {
            val taken = TreeMap<Long, Long>()
            val retained = mutableListOf<Retained>()
            for (candidate in objects.sortedByDescending { it.epoch }) {
                val end = candidate.captureEndSamples
                var cursor = candidate.captureStartSamples
                val kept = mutableListOf<Retained>()
                for ((start, takenEnd) in taken.subMap(taken.floorKey(cursor) ?: cursor, true, end, false)) {
                    if (start > cursor) kept += Retained(candidate, cursor, start)
                    cursor = maxOf(cursor, takenEnd)
                }
                if (cursor < end) kept += Retained(candidate, cursor, end)
                kept.forEach { taken[it.captureStartSamples] = it.captureEndSamples }
                retained += kept
            }
            return retained.sortedBy { it.captureStartSamples }
        }
    }
}
