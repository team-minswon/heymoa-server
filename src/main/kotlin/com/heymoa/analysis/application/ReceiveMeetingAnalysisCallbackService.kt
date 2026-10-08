package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisRelationsFailedEvent
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.AnalysisRequestMetrics
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.common.application.reject
import com.heymoa.common.infra.persistence.afterCommit
import com.heymoa.project.application.ProjectKnowledgeRepository
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ReceiveMeetingAnalysisCallbackService(
    private val requests: MeetingAnalysisRequestRepository,
    private val source: MeetingAnalysisSourceMatchHandler,
    private val lifecycle: MeetingAnalysisLifecycleLog,
    private val reviews: CreateMeetingReviewHandler,
    private val enrichReview: ApplyItemEnrichmentToReviewHandler,
    private val knowledge: ProjectKnowledgeRepository,
    private val properties: AnalysisProperties,
    private val metrics: AnalysisRequestMetrics,
    private val responses: MeetingAnalysisResponseReader,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val events: ApplicationEventPublisher,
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
        if (request.rejectedAt != null) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.REJECTED)
        }
        val terminal = command.receipt.status == MeetingAnalysisStatus.TERMINAL
        val stored = request.callbackBody
        val settledAt = clock.instant().takeIf { terminal }
        if (stored == null) {
            request.storeCallback(command.callbackBody, settledAt)
        } else if (grows(stored, command.callbackBody)) {
            request.replaceCallback(command.callbackBody, settledAt)
        } else {
            return
        }
        // 한도는 종결 콜백 기준입니다. 한도를 넘긴 종결도 그대로 받고 기록만 남깁니다. 지각 판정은 스윕과 무관하게 여기서 합니다.
        if (terminal && request.recordLateCallback(properties.requestTimeout, clock.instant())) {
            afterCommit { metrics.lateCallback(AnalysisRequestMetrics.KIND_MEETING) } // 롤백·재시도에 두 번 세지 않게
            lifecycle.lateCallback(requestId, request.noteId, request.expiredAt != null, request.createdAt)
        }
        // 요약이 검토 항목 ID 를 가리키므로, 처음 저장된 콜백 때 원장 명제로 검토본을 만듭니다(이미 있으면 그대로 둡니다).
        // 재요청 뒤 늦게 온 옛 요청의 콜백은 흐름 상태가 보지 않으므로 이력으로만 남깁니다
        val latest = request.requestedRegions.all {
            requests.findLatestByNoteIdRequesting(request.noteId, it)?.id == requestId
        }
        // 담당·기한은 ITEM_ENRICHMENT 가 내므로, 그 결과가 처음 저장될 때 사람이 손대지 않은 항목에 반영합니다. 검토본이 이미 있어도 갑니다
        if (latest) {
            val fromRelations = relations?.assignments.orEmpty()
            if (enrichment != null) {
                enrichReview(request.noteId, fromRelations, enrichment)
            } else {
                reviews.ensure(request.noteId, fromRelations)
            }
        }
        changed(request.noteId)
        val succeeded = command.receipt.regions.count { it.status == MeetingRegionStatus.SUCCEEDED }
        val failed = command.receipt.regions.count { it.status == MeetingRegionStatus.FAILED }
        val relationsFailed = command.receipt.regions.any {
            it.region == MeetingAnalysisRegion.RELATIONS && it.status == MeetingRegionStatus.FAILED
        }
        // 실시간 관계처럼 프로젝트 대비도 실패하면 다시 해 봅니다. 다시 요청할지와 상한은 계기 쪽이 잠금 안에서 정합니다
        if (terminal && relationsFailed && command.receipt.schemaVersion != null) {
            events.publishEvent(MeetingAnalysisRelationsFailedEvent(request.noteId))
        }
        if (terminal) {
            lifecycle.completed(requestId, request.noteId, command.receipt.runId, succeeded, failed, request.createdAt)
        } else {
            lifecycle.progressed(requestId, request.noteId, command.receipt.runId, succeeded, failed)
        }
    }

    /**
     * 누적 콜백이 저장된 것보다 앞섰는지 봅니다. 양쪽에서 정해진 영역은 내용이 같아야 하고(다르면 409), 정해진 영역이 늘었거나
     * 같은 영역에서 중간이 종결로 바뀌었으면 앞선 것입니다. 같거나 줄었거나 종결 뒤의 중간 콜백이면 늦게 온 것이라 아무것도
     * 바꾸지 않습니다. 두 원문을 같은 리더로 읽어 영역 본문을 같은 노드 타입으로 비교합니다.
     */
    private fun grows(stored: String, incoming: String): Boolean {
        val before = responses.stored(stored)
        val after = responses.stored(incoming)
        val settledBefore = before.regions.associateBy { it.region }
        val settledAfter = after.regions.associateBy { it.region }
        if (settledBefore.any { (region, body) -> settledAfter[region]?.let { it != body } == true }) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.CALLBACK_BODY_DIFFERENT)
        }
        if (!settledAfter.keys.containsAll(settledBefore.keys)) return false
        return settledAfter.size > settledBefore.size ||
            (before.status != MeetingAnalysisStatus.TERMINAL && after.status == MeetingAnalysisStatus.TERMINAL)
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
