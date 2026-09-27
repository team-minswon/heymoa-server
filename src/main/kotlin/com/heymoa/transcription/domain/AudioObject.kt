package com.heymoa.transcription.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.util.TreeMap

/**
 * S3 에 올라간 소리 조각 하나 (APP-416).
 *
 * **어디서 잘라도 유효한 PCM 이다.** 오브젝트 하나를 그대로 들으면 소리가 나야 하고, 그래서
 * 캡처가 끊긴 자리에서는 오브젝트도 끊는다 — 안쪽에 공백을 품으면 `bytes ÷ 2` 가 그 오브젝트의
 * 길이라는 전제가 깨지고, 공백 유도가 통째로 어긋난다.
 */
@Entity
@Table(name = "audio_objects")
class AudioObject private constructor(
    @Column(length = 13, nullable = false)
    val transcriptionSessionId: String,
    @Column(nullable = false)
    val objectSeq: Int,
    // 카멜케이스 뒤 숫자를 스네이크 전략이 안 갈라 s3key 가 된다. 이름을 박는다
    @Column(name = "s3_key", nullable = false, columnDefinition = "TEXT")
    val s3Key: String,
    @Column(nullable = false)
    val bytes: Long,
    @Column(nullable = false, columnDefinition = "TEXT")
    val checksum: String,
    @Column(nullable = false)
    val firstChunkSeq: Int,
    @Column(nullable = false)
    val lastChunkSeq: Int,
    /** 캡처 축에서 이 오브젝트가 시작한 자리. 오브젝트 **사이의 빈칸**이 공백이다. */
    @Column(nullable = false)
    val captureStartSamples: Long,
    /** 이 오브젝트를 쓴 부착의 에포크. 조각 번호 범위가 겹치면 큰 쪽이 이긴다. */
    @Column(nullable = false)
    val epoch: Int,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 16, nullable = false)
    val state: String = STATE_COMMITTED

    init {
        require(objectSeq >= 0) { "오브젝트 순번은 음수일 수 없습니다." }
        require(s3Key.isNotBlank()) { "S3 키는 비어 있을 수 없습니다." }
        require(bytes > 0) { "오브젝트는 비어 있을 수 없습니다." }
        // 홀수 바이트는 잘린 샘플이다. 여기서 막지 않으면 바이트 ÷ 2 가 반 샘플을 만든다
        require(bytes % CaptureContract.BYTES_PER_SAMPLE == 0L) { "오브젝트 크기는 짝수 byte여야 합니다." }
        require(checksum.isNotBlank()) { "체크섬은 비어 있을 수 없습니다." }
        require(firstChunkSeq >= 0) { "첫 조각 번호는 음수일 수 없습니다." }
        require(lastChunkSeq >= firstChunkSeq) { "마지막 조각 번호는 첫 조각 번호보다 작을 수 없습니다." }
        require(captureStartSamples >= 0) { "캡처 시작 위치는 음수일 수 없습니다." }
    }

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
        /**
         * 상태를 셋(`PENDING`·`UPLOADED`·`COMMITTED`)으로 열어 뒀지만 지금 쓰는 것은 하나다.
         * S3 쓰기가 끝난 뒤에만 행을 만들기 때문에 중간 상태로 있는 순간이 없다.
         */
        const val STATE_COMMITTED = "COMMITTED"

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
        ): AudioObject = AudioObject(
            transcriptionSessionId,
            objectSeq,
            s3Key,
            bytes,
            checksum,
            firstChunkSeq,
            lastChunkSeq,
            captureStartSamples,
            epoch,
        )

        /**
         * 합본이 쓸 구간. 두 부착이 같은 조각을 올렸으면 **그 조각만** 큰 에포크에서 쓰고, 옛 오브젝트의 나머지 앞·뒤는
         * 남긴다. 세션은 들어온 순서, 세션 안은 캡처 순서다.
         *
         * 적재가 DB 로 주인을 확인하지 않으므로 밀려난 부착도 S3 에 쓴다. 겹침을 캡처 구간으로 가르는 것은 같은 조각이
         * 어느 부착으로 와도 브라우저가 찍은 같은 `captureSamples` 를 달고 오기 때문이다 — 조각 번호로 가르는 것과 같고,
         * 오브젝트 안에서 조각이 어디서 시작하는지 몰라도 된다.
         */
        fun retain(objects: List<AudioObject>): List<Retained> =
            objects.groupBy { it.transcriptionSessionId }.values.flatMap(::retainSession)

        /**
         * [fromSamples] 부터 [throughSeq] 까지의 소리를 합본과 같은 규칙([retain])으로 고른다. [fromSamples] 에 걸친 구간은 거기서
         * 자른다. 드레인이 자른 뒤를 새 부착이 다시 전사할 때 쓴다(APP-728).
         */
        fun tail(objects: List<AudioObject>, fromSamples: Long, throughSeq: Int): List<Retained> =
            retain(objects.filter { it.firstChunkSeq <= throughSeq })
                .filter { it.captureEndSamples > fromSamples }
                .map { if (it.captureStartSamples < fromSamples) it.copy(captureStartSamples = fromSamples) else it }

        /**
         * 봉인이 세는 두 길이. 소리가 있는 샘플(겹침은 한 번)과 원점부터 끝 오브젝트 끝까지의 캡처 폭. 원점은 세션에 적힌
         * [captureOriginSamples] 이고, 없으면(APP-693 전 세션) 첫 오브젝트 시작이다. 첫 조각이 S3 에 안 남아도 전사는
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
