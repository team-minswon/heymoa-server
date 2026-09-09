package com.heymoa.analysis.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.tsid.TSID
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "analysis_jobs")
class AnalysisJob private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
) : AuditableEntity() {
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

    @Column(name = "retried_by_watchdog", nullable = false)
    var retriedByWatchdog: Boolean = false
        protected set

    init {
        require(TSID.isValid(noteId)) { "노트 ID는 13자리여야 합니다." }
    }

    // 멱등: 종료(SUCCEEDED/FAILED) 상태면 no-op(콜백이 이미 완결). 그 외에는 RUNNING.
    // 워치독↔유저/콜백 재디스패치 경합에서 markRunning이 완결된 잡을 되돌리지 않게 한다.
    fun markRunning() {
        if (!isTerminal()) status = AnalysisJobStatus.RUNNING
    }

    fun markWatchdogRetried() {
        retriedByWatchdog = true
    }

    /**
     * **멱등 가드가 여기 없다.** 분석 결과는 이제 `meeting_items`에 들어가는데 그 INSERT는
     * 리포지토리 일이라 엔티티가 못 지킨다. 가드가 엔티티에만 있으면 중복 SUCCEEDED 콜백에서
     * 상태 전이만 no-op이 되고 항목 INSERT는 그대로 나가 `UNIQUE (analysis_id, kind, position)`에
     * 부딪힌다 — 500이고, heymoa-ai는 그것을 실패로 보고 삼킨다.
     *
     * 그래서 `PersistAnalysisResultService`가 `findByIdForUpdate`로 잡은 **같은 트랜잭션 안에서**
     * [isTerminal]을 확인한 뒤 항목 INSERT와 이 호출을 함께 건너뛴다.
     */
    fun markSucceeded() {
        status = AnalysisJobStatus.SUCCEEDED
    }

    fun markFailed(code: String, message: String) {
        if (isTerminal()) return
        errorCode = code
        errorMessage = message
        status = AnalysisJobStatus.FAILED
    }

    fun isTerminal(): Boolean = status == AnalysisJobStatus.SUCCEEDED || status == AnalysisJobStatus.FAILED

    companion object {
        fun create(noteId: String): AnalysisJob = AnalysisJob(noteId)
    }
}
