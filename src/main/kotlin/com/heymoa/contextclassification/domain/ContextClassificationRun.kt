package com.heymoa.contextclassification.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

enum class ContextClassificationRunStatus {
    IN_PROGRESS,
    APPLIED,
    PARTIAL_RECORDED,
    REJECTED_OUTPUT,
    REJECTED_STALE,
    REJECTED_INVALID,
}

@Entity
@Table(name = "context_classification_runs")
class ContextClassificationRun private constructor() : AuditableEntity() {
    @Id
    @Column(length = 13, nullable = false, updatable = false)
    lateinit var id: String
        protected set

    @Column(length = 64, nullable = false, updatable = false)
    lateinit var runKey: String
        protected set

    @Column(length = 13, nullable = false, updatable = false)
    lateinit var noteId: String
        protected set

    @Column(length = 64, nullable = false, updatable = false)
    lateinit var payloadHash: String
        protected set

    @Column(length = 64)
    var snapshotKey: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    lateinit var status: ContextClassificationRunStatus
        protected set

    var appliedCount: Int? = null
        protected set

    var appliedSemanticUnitCount: Int? = null
        protected set

    var appliedAt: Instant? = null
        protected set

    var dropCount: Int? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var candidateIdsJson: String? = null
        protected set

    var terminalHttpStatus: Int? = null
        protected set

    @Column(length = 64)
    var terminalErrorCode: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var terminalBody: String? = null
        protected set

    /** 거절 사유 식별자(APP-507). 응답에는 안 싣고 로그·이 컬럼에만 남는다. */
    @Column(length = 64)
    var rejectionReason: String? = null
        protected set

    fun complete(
        status: ContextClassificationRunStatus,
        snapshotKey: String,
        appliedCount: Int,
        appliedSemanticUnitCount: Int,
        appliedAt: Instant,
        dropCount: Int,
        candidateIdsJson: String,
        terminalBody: String,
    ) {
        check(this.status == ContextClassificationRunStatus.IN_PROGRESS)
        this.status = status
        this.snapshotKey = snapshotKey
        this.appliedCount = appliedCount
        this.appliedSemanticUnitCount = appliedSemanticUnitCount
        this.appliedAt = appliedAt
        this.dropCount = dropCount
        this.candidateIdsJson = candidateIdsJson
        terminalHttpStatus = 200
        this.terminalBody = terminalBody
    }

    fun reject(
        status: ContextClassificationRunStatus,
        httpStatus: Int,
        errorCode: String,
        terminalBody: String,
        rejectionReason: String?,
    ) {
        check(this.status == ContextClassificationRunStatus.IN_PROGRESS)
        this.status = status
        terminalHttpStatus = httpStatus
        terminalErrorCode = errorCode
        this.terminalBody = terminalBody
        this.rejectionReason = rejectionReason
        appliedCount = 0
        appliedSemanticUnitCount = 0
        appliedAt = null
        dropCount = 0
        candidateIdsJson = "[]"
    }
}
