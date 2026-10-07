package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 구형 분석 잡. 새로 만들지 않고 구형 노트의 결과 표시와 대상 아님 판정만 읽는다. 코드가 쓰는 곳이 없어 도메인 모델 없이
 * 매핑만 영속 모듈에 둔다(APP-983) — 만드는 것은 테스트 준비 코드뿐이다.
 */
@Entity
@Table(name = "analysis_jobs")
class AnalysisJobEntity private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: AnalysisJobStatus = AnalysisJobStatus.PENDING
        protected set

    @Column(name = "error_code", length = 50)
    var errorCode: String? = null
        protected set

    @Column(name = "error_message", columnDefinition = "TEXT")
    var errorMessage: String? = null
        protected set

    fun markRunning() {
        status = AnalysisJobStatus.RUNNING
    }

    fun markSucceeded() {
        status = AnalysisJobStatus.SUCCEEDED
    }

    fun markFailed(code: String, message: String) {
        errorCode = code
        errorMessage = message
        status = AnalysisJobStatus.FAILED
    }

    companion object {
        fun create(noteId: String): AnalysisJobEntity = AnalysisJobEntity(noteId)
    }
}
