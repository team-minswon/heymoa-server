package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.AnalysisRequestMetrics
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.common.application.reject
import com.heymoa.common.infra.persistence.afterCommit
import com.heymoa.project.application.ProjectKnowledgeRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ReceiveMeetingAnalysisCallbackService(
    private val requests: MeetingAnalysisRequestRepository,
    private val source: MeetingAnalysisSourceMatchHandler,
    private val lifecycle: MeetingAnalysisLifecycleLog,
    private val reviews: CreateMeetingReviewHandler,
    private val knowledge: ProjectKnowledgeRepository,
    private val properties: AnalysisProperties,
    private val metrics: AnalysisRequestMetrics,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(requestId: String, command: ReceiveMeetingAnalysisCommand) {
        val request = requests.findByIdForUpdate(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        val scope = source.match(request, command.receipt)
        val relations = command.results[MeetingAnalysisRegion.RELATIONS] as? MeetingRelationsResult
        val enrichment = command.results[MeetingAnalysisRegion.ITEM_ENRICHMENT] as? MeetingItemEnrichmentResult
        val assigned = relations?.assignments.orEmpty().map { it.proposal } +
            enrichment?.assignments.orEmpty().map { it.proposal }
        val assignees = relations?.assignees.orEmpty() + enrichment?.assignees.orEmpty()
        reject(
            MeetingAnalysisRejectReason.REFERENCE_OUT_OF_SCOPE to
                command.results.values.any { !scope.references.containsAll(it.references) },
            MeetingAnalysisRejectReason.CITATION_OUT_OF_SCOPE to
                command.results.values.any { !scope.segments.containsAll(it.citations) },
            MeetingAnalysisRejectReason.ASSIGNMENT_NOT_TASK to assigned.any { it !in scope.actionItems },
            MeetingAnalysisRejectReason.ASSIGNEE_OUT_OF_SCOPE to assignees.any { !scope.covers(it) },
            MeetingAnalysisRejectReason.TARGET_OUT_OF_SCOPE to
                (relations != null && !targetsInProject(scope.projectId, relations)),
        ) { AiResultInvalidException(requestId, rules = it) }
        request.bindExecution(command.receipt.runId, command.receipt.inputVersion)
        if (request.callbackBody != null) {
            if (!requests.matchesCallback(requestId, command.callbackBody)) {
                throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.CALLBACK_BODY_DIFFERENT)
            }
            return
        }
        // 한도를 넘긴 콜백도 그대로 수락한다 — 기록만 남긴다. 지각 판정은 스윕과 무관하게 여기서 직접 한다.
        if (request.recordLateCallback(properties.requestTimeout, clock.instant())) {
            afterCommit { metrics.lateCallback(AnalysisRequestMetrics.KIND_MEETING) } // 롤백·재시도에 두 번 세지 않게
            lifecycle.lateCallback(requestId, request.noteId, request.expiredAt != null, request.createdAt)
        }
        request.storeCallback(command.callbackBody)
        // 검토 가능해지는 순간 검토본이 있어야 한다. RELATIONS 가 실패한 콜백은 분석 실패라 만들지 않고,
        // 재요청 뒤 늦게 온 옛 요청의 콜백은 흐름 상태가 보지 않으므로 이력으로만 남긴다
        val latest =
            requests.findLatestByNoteIdRequesting(request.noteId, MeetingAnalysisRegion.RELATIONS)?.id == requestId
        if (command.receipt.relationsSucceeded && latest) {
            reviews.ensure(request.noteId, relations?.assignments.orEmpty())
        }
        lifecycle.completed(
            requestId,
            request.noteId,
            command.receipt.runId,
            command.receipt.regions.count { it.status == MeetingRegionStatus.SUCCEEDED },
            command.receipt.regions.count { it.status == MeetingRegionStatus.FAILED },
            request.createdAt,
        )
    }

    /**
     * 프로젝트 관계의 도착은 이 프로젝트의 노드나 할 일이고, 끝내자는 제안이면 노드여야 합니다. 할 일은 끝나지 않습니다.
     * 할 일 변경의 대상은 이 프로젝트의 할 일이어야 합니다.
     */
    private fun targetsInProject(projectId: String, relations: MeetingRelationsResult) =
        relations.projectRelations.all {
            knowledge.findNode(projectId, it.target.itemId) != null ||
                (!it.endsTarget && knowledge.findTask(projectId, it.target.itemId) != null)
        } && relations.taskChanges.all { knowledge.findTask(projectId, it.target.itemId) != null }
}
