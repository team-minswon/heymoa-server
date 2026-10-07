package com.heymoa.project.application

import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectConceptSummaryStatus

/**
 * 프로젝트 분석 요청의 상태 전이 기록 포트. 구현(`ProjectAnalysisLifecycleLog`)은 로거를 선언해 제자리에 둔다.
 * 파라미터가 프로젝트 도메인 열거형이라 `shared` 가 아니라 프로젝트가 소유한다.
 */
interface ProjectAnalysisLifecycle {
    fun captured(
        analysisRequestId: String,
        projectId: String,
        purpose: ProjectAnalysisPurpose = ProjectAnalysisPurpose.CONCEPT_SUMMARY,
    )

    fun completed(
        analysisRequestId: String,
        projectId: String,
        runId: String,
        status: ProjectConceptSummaryStatus,
        active: Boolean,
    )

    fun lateCallback(analysisRequestId: String, projectId: String, sweptAsExpired: Boolean)

    fun expired(count: Int)
}
