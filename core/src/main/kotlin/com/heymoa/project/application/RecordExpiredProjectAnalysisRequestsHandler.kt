package com.heymoa.project.application

import com.heymoa.analysis.application.ProjectAnalysisExpiryRecorder
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 한도를 넘겼는데 종결 콜백이 없는 프로젝트 분석 요청에 `expired_at` 을 적습니다. 규칙은 `RecordExpiredAnalysisRequestsHandler`
 * 의 설명과 같습니다 — 프로젝트마다 트랜잭션을 따로 열고 프로젝트 → 요청 행 순서로 잠가 프로젝트 삭제와 교착하지 않습니다(APP-1397).
 */
@Component
class RecordExpiredProjectAnalysisRequestsHandler(
    private val requests: ProjectAnalysisRequestRepository,
    private val projects: ProjectReader,
    private val properties: AnalysisProperties,
    private val lifecycle: ProjectAnalysisLifecycle,
    private val transactionTemplate: TransactionTemplate,
) : ProjectAnalysisExpiryRecorder {
    override fun record(now: Instant): Int {
        val byProject = requests.findExpiryCandidateIds(now.minus(properties.projectSummaryTimeout))
            .mapNotNull { requests.findById(it) }
            .groupBy({ it.projectId }, { it.id })
        val count = byProject.keys.sorted().sumOf { projectId ->
            transactionTemplate.execute {
                if (projects.findByIdForUpdate(projectId) == null) {
                    0
                } else {
                    byProject.getValue(projectId).count { requests.markExpired(it, now) == 1 }
                }
            } ?: 0
        }
        if (count > 0) lifecycle.expired(count)
        return count
    }
}
