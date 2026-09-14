package com.heymoa.project.application

import com.heymoa.project.domain.ProjectConceptSummaryStatus
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 개념 요약 요청 행을 보관하고 heymoa-ai 로 보냅니다. 확정·설명 수정·할 일 수정의 커밋 뒤 계기가 [request] 를 부릅니다.
 *
 * 요약은 승인 사실의 파생 설명이라 확정 조건이 아닙니다. 전송이 실패하면 요약만 생성 중으로 남고 부른 쪽은 되돌리지 않습니다.
 */
@Component
class RequestProjectSummaryHandler(
    private val projects: ProjectRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val capture: CaptureProjectSummaryRequestService,
    private val dispatch: DispatchProjectAnalysisRequestHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 생성 중인 요약이 있으면 새로 요청하지 않습니다. 요청 행을 만들었으면 그 ID, 아니면 null 입니다. */
    fun request(projectId: String, requestedBy: String): String? {
        val project = projects.findById(projectId) ?: return null
        // ponytail: 잠금 없이 생성 상태를 본다. 두 계기가 같은 순간에 오면 요청이 둘 생기고, 늦게 끝난 쪽 결과는 저장이 버린다.
        if (summaries.findByProjectId(projectId)?.status == ProjectConceptSummaryStatus.GENERATING) return null
        val requestId = TSID.Factory.getTsid().toString()
        capture(
            requestedBy,
            project.workspaceId,
            projectId,
            requestId,
            project.descriptionRevision,
            project.approvalVersion,
        )
        try {
            dispatch(requestId)
        } catch (error: RuntimeException) {
            log.warn(
                "개념 요약 전송 실패: projectId={}, requestId={}, reason={}",
                projectId,
                requestId,
                error.javaClass.simpleName,
            )
        }
        return requestId
    }
}
