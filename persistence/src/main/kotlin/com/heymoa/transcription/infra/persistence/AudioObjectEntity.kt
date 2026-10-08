package com.heymoa.transcription.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.transcription.domain.AudioObject
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * S3 오디오 오브젝트의 JPA 매핑이다. 만든 뒤 바뀌는 값이 없어 `reflect` 가 없다. 규칙은 도메인 모델 [AudioObject] 이 갖는다.
 */
@Entity
@Table(name = "audio_objects")
class AudioObjectEntity private constructor(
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
    @Column(nullable = false)
    val captureStartSamples: Long,
    @Column(nullable = false)
    val epoch: Int,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    /**
     * 상태를 셋(`PENDING`·`UPLOADED`·`COMMITTED`)으로 열어 뒀지만 지금 쓰는 것은 하나다.
     * S3 쓰기가 끝난 뒤에만 행을 만들기 때문에 중간 상태로 있는 순간이 없다. 코드가 읽지 않아 도메인 모델에는 없다.
     */
    @Column(length = 16, nullable = false)
    val state: String = STATE_COMMITTED

    fun toDomain(): AudioObject = AudioObject.restore(
        id = requireNotNull(id) { "저장되지 않은 오디오 오브젝트 엔티티는 도메인 모델로 옮길 수 없습니다" },
        transcriptionSessionId = transcriptionSessionId,
        objectSeq = objectSeq,
        s3Key = s3Key,
        bytes = bytes,
        checksum = checksum,
        firstChunkSeq = firstChunkSeq,
        lastChunkSeq = lastChunkSeq,
        captureStartSamples = captureStartSamples,
        epoch = epoch,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        const val STATE_COMMITTED = "COMMITTED"

        fun from(audioObject: AudioObject): AudioObjectEntity = AudioObjectEntity(
            audioObject.transcriptionSessionId,
            audioObject.objectSeq,
            audioObject.s3Key,
            audioObject.bytes,
            audioObject.checksum,
            audioObject.firstChunkSeq,
            audioObject.lastChunkSeq,
            audioObject.captureStartSamples,
            audioObject.epoch,
        )
    }
}
