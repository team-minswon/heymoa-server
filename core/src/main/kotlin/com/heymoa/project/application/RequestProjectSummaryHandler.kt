package com.heymoa.project.application

import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.shared.infra.AnalysisProperties
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 개념 요약 요청 행을 보관합니다. 생성은 멈췄습니다(APP-925) — 부르던 계기를 지웠고 이 코드는 server ② 에서 지웁니다.
 * heymoa-ai 로 보내는 것은 같은 트랜잭션에 쓴 아웃박스 행입니다.
 *
 * 요약은 승인 사실의 파생 설명이라 확정 조건이 아닙니다. 보관이 실패하면 부른 쪽은 되돌리지 않습니다.
 */
@Component
class RequestProjectSummaryHandler(
    private val projects: ProjectRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val capture: CaptureProjectSummaryRequestService,
    private val clock: Clock,
    private val properties: AnalysisProperties,
) {
    /** 이미 이 판으로 요청했으면 요청하지 않습니다. 요청 행을 만들었으면 그 ID, 아니면 null 입니다. */
    fun request(projectId: String, requestedBy: String): String? {
        val project = projects.findById(projectId) ?: return null
        val current = project.descriptionRevision to project.approvalVersion
        // 생성 중인지로 거르지 않습니다. 그러면 생성 중에 들어온 변경이 버려집니다. 결과가 안 와 생성 중으로 굳은 것은
        // 읽기 시점 시한이 지난 뒤부터 같은 판이어도 다시 요청해 풉니다.
        //
        // ponytail: 잠금 없이 본다. 두 계기가 같은 판으로 같은 순간에 오면 요청이 둘 생기고, 저장은 나중에 접수된
        // 쪽만 인정한다 — 먼저 접수된 쪽이 성공해도 그 결과는 버려진다.
        val stored = summaries.findByProjectId(projectId)
        val previous = stored?.generationRequestId?.let { requests.findById(it) }
        val expired = stored?.status == ProjectConceptSummaryStatus.GENERATING && previous != null &&
            properties.projectSummaryExpired(previous.createdAt, clock.instant())
        val requested = previous?.let { it.descriptionRevision to it.approvalVersion }
        if (requested == current && !expired) return null
        val requestId = TSID.Factory.getTsid().toString()
        capture(
            requestedBy,
            project.workspaceId,
            projectId,
            requestId,
            project.descriptionRevision,
            project.approvalVersion,
        )
        return requestId
    }
}
