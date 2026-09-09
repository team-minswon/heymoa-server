package com.heymoa.project.infra

import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

@Component
class ProjectAnalysisLifecycleLog {
    private val log = LoggerFactory.getLogger(javaClass)

    fun captured(
        analysisRequestId: String,
        projectId: String,
        purpose: ProjectAnalysisPurpose = ProjectAnalysisPurpose.CONCEPT_SUMMARY,
    ) = afterCommit {
        log.info(
            "프로젝트 분석 요청 저장 완료: analysisRequestId={}, projectId={}, purpose={}",
            analysisRequestId,
            projectId,
            purpose,
        )
    }

    fun bound(analysisRequestId: String, projectId: String, runId: String) = afterCommit {
        log.info("프로젝트 분석 실행 연결 완료: analysisRequestId={}, projectId={}, runId={}", analysisRequestId, projectId, runId)
    }

    fun completed(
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

    fun comparisonCompleted(analysisRequestId: String, projectId: String, runId: String, succeeded: Boolean) =
        afterCommit {
            log.info(
                "프로젝트 비교 종결 저장 완료: analysisRequestId={}, projectId={}, runId={}, succeeded={}",
                analysisRequestId,
                projectId,
                runId,
                succeeded,
            )
        }

    private fun afterCommit(write: () -> Unit) {
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() = write()
        })
    }
}
