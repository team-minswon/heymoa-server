package com.heymoa.project.infra

import com.heymoa.common.infra.persistence.afterCommit
import com.heymoa.project.application.ProjectAnalysisLifecycle
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class ProjectAnalysisLifecycleLog : ProjectAnalysisLifecycle {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun captured(analysisRequestId: String, projectId: String, purpose: ProjectAnalysisPurpose) = afterCommit {
        log.info(
            "프로젝트 분석 요청 저장 완료: analysisRequestId={}, projectId={}, purpose={}",
            analysisRequestId,
            projectId,
            purpose,
        )
    }

    override fun completed(
        analysisRequestId: String,
        projectId: String,
        runId: String,
        status: ProjectConceptSummaryStatus,
        active: Boolean,
    ) = afterCommit {
        log.info(
            "프로젝트 요약 종결 저장 완료: analysisRequestId={}, projectId={}, runId={}, summaryStatus={}, activeGeneration={}",
            analysisRequestId,
            projectId,
            runId,
            status,
            active,
        )
    }

    /** 한도를 넘긴 뒤 수락한 콜백. `sweptAsExpired` 는 스윕이 먼저 `expired_at` 을 적었는지다. */
    override fun lateCallback(analysisRequestId: String, projectId: String, sweptAsExpired: Boolean) = afterCommit {
        log.info(
            "프로젝트 분석 늦은 콜백 기록 완료: analysisRequestId={}, projectId={}, sweptAsExpired={}",
            analysisRequestId,
            projectId,
            sweptAsExpired,
        )
    }

    /** 1분 스윕이 이번 주기에 `expired_at` 을 새로 적은 행 수. 0 이면 부르지 않는다. */
    override fun expired(count: Int) = afterCommit { log.info("프로젝트 분석 요청 만료 기록 완료: count={}", count) }
}
