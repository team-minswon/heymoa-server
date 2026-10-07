package com.heymoa.transcription.domain

import java.time.Instant
import java.util.TreeMap

/**
 * S3 에 올라간 소리 조각 하나.
 *
 * 어디서 잘라도 유효한 PCM 이고 안쪽에 공백을 품지 않는다 — `bytes ÷ 2` 가 곧 길이다([SessionAudioBuffer]).
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-954). 만든 뒤 바뀌는 값이 없다. [id] 와 감사 시각은 저장 전에는 null 이고
 * `save` 가 돌려준 인스턴스에 채워진다.
 */
class AudioObject private constructor(
    val id: String?,
    val transcriptionSessionId: String,
    val objectSeq: Int,
    val s3Key: String,
    val bytes: Long,
    val checksum: String,
    val firstChunkSeq: Int,
    val lastChunkSeq: Int,
    /** 캡처 축에서 이 오브젝트가 시작한 자리. 오브젝트 사이의 빈칸이 공백이다. */
    val captureStartSamples: Long,
    /** 이 오브젝트를 쓴 부착의 에포크. 조각 번호 범위가 겹치면 큰 쪽이 이긴다. */
    val epoch: Int,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    /** 이 오브젝트가 끝나는 캡처 위치. 다음 오브젝트가 여기서 안 시작하면 그 사이가 공백이다. */
    val captureEndSamples: Long
        get() = captureStartSamples + bytes / CaptureContract.BYTES_PER_SAMPLE

    /** 오브젝트 하나에서 합본이 쓰는 캡처 구간 `[captureStartSamples, captureEndSamples)`. */
    data class Retained(val source: AudioObject, val captureStartSamples: Long, val captureEndSamples: Long) {
        val samples: Long get() = captureEndSamples - captureStartSamples

        /** 오브젝트 바이트에서 이 구간이 시작하는 샘플. */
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
            // 홀수 바이트는 잘린 샘플이다. 여기서 막지 않으면 바이트 ÷ 2 가 반 샘플을 만든다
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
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

        /**
         * 합본이 쓸 구간. 두 부착이 같은 조각을 올렸으면 그 조각만 큰 에포크에서 쓰고, 옛 오브젝트의 나머지 앞·뒤는
         * 남긴다. 세션은 들어온 순서, 세션 안은 캡처 순서다.
         *
         * 적재가 DB 로 주인을 확인하지 않으므로 밀려난 부착도 S3 에 쓴다. 겹침을 캡처 구간으로 가르는 것은 같은 조각이
         * 어느 부착으로 와도 브라우저가 찍은 같은 `captureSamples` 를 달고 오기 때문이다 — 조각 번호로 가르는 것과 같고,
         * 오브젝트 안에서 조각이 어디서 시작하는지 몰라도 된다.
         */
        fun retain(objects: List<AudioObject>): List<Retained> =
            objects.groupBy { it.transcriptionSessionId }.values.flatMap(::retainSession)

        /**
         * 봉인이 세는 두 길이. 소리가 있는 샘플(겹침은 한 번)과 원점부터 끝 오브젝트 끝까지의 캡처 폭. 원점은 세션에 적힌
         * [captureOriginSamples] 이고, 없으면(원점을 적기 전 세션) 첫 오브젝트 시작이다. 첫 조각이 S3 에 안 남아도 전사는
         * 적힌 원점에서 셌으므로 폭도 거기서 재야 다음 세션이 이 세션의 발화와 안 겹친다.
         */
        fun measure(objects: List<AudioObject>, captureOriginSamples: Long? = null): Pair<Long, Long> {
            val samples = retain(objects).sumOf { it.samples }
            if (objects.isEmpty()) return samples to 0
            val origin = captureOriginSamples ?: objects.minOf { it.captureStartSamples }
            return samples to (objects.maxOf { it.captureEndSamples } - origin).coerceAtLeast(0)
        }

        /**
         * 서버가 받았는데 S3 에 없는 소리. 빈 번호 자리는 양옆 오브젝트의 캡처 위치로 재되 빈 조각 수만큼의 최대 길이를 안 넘고,
         * [storedThroughSeq] 까지는 S3 가 확인했으니(ACK 뒤 행이 아직 없는 것) 안 센다. 저장된 끝 뒤로 [receivedSpanSamples]
         * (원점부터)까지 받은 것이 있으면 그 꼬리를 센다. 번호가 이어지는데 캡처가 뛴 자리는 브라우저가 못 잡은 시간이라 안 센다.
         */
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
