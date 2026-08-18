package com.heymoa.transcription.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * S3 에 올라간 30초 조각 하나 (APP-416).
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
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 16, nullable = false)
    val state: String = STATE_COMMITTED

    init {
        require(transcriptionSessionId.length == 13) { "전사 세션 ID는 13자리여야 합니다." }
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
        ): AudioObject = AudioObject(
            transcriptionSessionId,
            objectSeq,
            s3Key,
            bytes,
            checksum,
            firstChunkSeq,
            lastChunkSeq,
            captureStartSamples,
        )
    }
}
