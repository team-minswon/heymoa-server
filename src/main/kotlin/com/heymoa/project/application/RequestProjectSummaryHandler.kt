package com.heymoa.project.application

import com.heymoa.common.domain.BaseException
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
    private val requests: ProjectAnalysisRequestRepository,
    private val capture: CaptureProjectSummaryRequestService,
    private val dispatch: DispatchProjectAnalysisRequestHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 이미 이 판으로 요청했으면 요청하지 않습니다. 요청 행을 만들었으면 그 ID, 아니면 null 입니다. */
    fun request(projectId: String, requestedBy: String): String? {
        val project = projects.findById(projectId) ?: return null
        val current = project.descriptionRevision to project.approvalVersion
        // 생성 중인지로 거르지 않습니다. 그러면 생성 중에 들어온 변경이 버려지고, 전송이 실패해 생성 중으로 굳으면
        // 그 프로젝트가 영영 막힙니다 — 되돌릴 스위퍼도 읽기 시점 시한도 없습니다.
        //
        // ponytail: 잠금 없이 본다. 두 계기가 같은 판으로 같은 순간에 오면 요청이 둘 생기고, 저장은 나중에 접수된
        // 쪽만 인정한다 — 먼저 접수된 쪽이 성공해도 그 결과는 버려진다.
        val requested = summaries.findByProjectId(projectId)?.generationRequestId
            ?.let { requests.findById(it) }
            ?.let { it.descriptionRevision to it.approvalVersion }
        if (requested == current) return null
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
        } catch (error: BaseException) {
            // 외부 실패만 여기서 접습니다. 나머지는 계기가 스택과 함께 ERROR 로 남깁니다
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
