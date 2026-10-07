package com.heymoa.project.application

import com.heymoa.analysis.application.ProjectAnalysisExpiryRecorder
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * 한도를 넘겼는데 종결 콜백이 없는 프로젝트 분석 요청에 `expired_at` 을 적습니다. 회의 몫과 같은 트랜잭션에서
 * 불립니다 — 규칙은 `RecordExpiredAnalysisRequestsHandler` 의 설명과 같습니다.
 */
@Component
class RecordExpiredProjectAnalysisRequestsHandler(
    private val requests: ProjectAnalysisRequestRepository,
    private val properties: AnalysisProperties,
    private val lifecycle: ProjectAnalysisLifecycle,
) : ProjectAnalysisExpiryRecorder {
    override fun record(now: Instant): Int {
        val count = requests.findExpiryCandidateIds(now.minus(properties.projectSummaryTimeout))
            .count { requests.markExpired(it, now) == 1 }
        if (count > 0) lifecycle.expired(count)
        return count
    }
}
