package com.heymoa.diarization.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 업체가 「이 구간은 이 사람」이라고 답한 것 하나 (APP-419).
 *
 * **회의 축으로 변환해서 저장한다.** 합본 좌표 그대로 두고 조인마다 변환하면, 한 번
 * 빠뜨렸을 때 **조용히 틀린다** — 값이 있고 그럴듯해서 아무도 못 알아챈다.
 */
@Entity
@Table(name = "diarization_turns")
class DiarizationTurn private constructor(
    @Column(length = 13, nullable = false)
    val diarizationJobId: String,
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(length = 8, nullable = false)
    val speakerLabel: String,
    @Column(nullable = false)
    val startedAtMs: Long,
    @Column(nullable = false)
    val endedAtMs: Long,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    init {
        require(speakerLabel.isNotBlank()) { "화자 라벨은 비어 있을 수 없습니다." }
        require(startedAtMs >= 0) { "turn 시작은 음수일 수 없습니다." }
        require(endedAtMs >= startedAtMs) { "turn 끝은 시작보다 앞설 수 없습니다." }
    }

    companion object {
        fun create(
            diarizationJobId: String,
            noteId: String,
            speakerLabel: String,
            startedAtMs: Long,
            endedAtMs: Long,
        ): DiarizationTurn = DiarizationTurn(diarizationJobId, noteId, speakerLabel, startedAtMs, endedAtMs)
    }
}
