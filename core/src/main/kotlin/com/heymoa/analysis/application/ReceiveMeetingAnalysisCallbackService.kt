package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingAnalysisRelationsFailedEvent
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.NoteAgendasHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.note.application.exception.InvalidNoteAgendasException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Agenda
import com.heymoa.note.domain.AgendaSettlement
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.exception.AiResultInvalidException
import com.heymoa.shared.application.reject
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.shared.infra.AnalysisRequestMetrics
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ReceiveMeetingAnalysisCallbackService(
    private val requests: MeetingAnalysisRequestRepository,
    private val source: MeetingAnalysisSourceMatchHandler,
    private val lifecycle: MeetingAnalysisLifecycle,
    private val reviews: CreateMeetingReviewHandler,
    private val enrichReview: ApplyItemEnrichmentToReviewHandler,
    private val knowledge: ProjectKnowledgeReader,
    private val properties: AnalysisProperties,
    private val metrics: AnalysisRequestMetrics,
    private val responses: MeetingAnalysisResponseReadPort,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val notes: NoteRepository,
    private val agendas: NoteAgendasHandler,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    private val productEvent: RecordNoteProductEventHandler,
) {
    @Transactional
    operator fun invoke(requestId: String, command: ReceiveMeetingAnalysisCommand) {
        if (!requests.lockSourceForUpdate(requestId)) throw MeetingAnalysisRequestNotFoundException()
        val request = requests.findByIdForUpdate(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        if (request.kind != MeetingAnalysisRequestKind.ANALYSIS) throw MeetingAnalysisRequestNotFoundException()
        if (request.inputInvalidated) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.INPUT_INVALIDATED)
        }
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
            requests.save(request) // 처음 묶인 실행 정보는 본문이 늦게 온 콜백이어도 남는다
            return
        }
        // 한도는 종결 콜백 기준입니다. 한도를 넘긴 종결도 그대로 받고 기록만 남깁니다. 지각 판정은 스윕과 무관하게 여기서 합니다.
        if (terminal && request.recordLateCallback(properties.requestTimeout, clock.instant())) {
            afterCommit { metrics.lateCallback(AnalysisRequestMetrics.KIND_MEETING) } // 롤백·재시도에 두 번 세지 않게
            lifecycle.lateCallback(requestId, request.noteId, request.expiredAt != null, request.createdAt)
        }
        // 아래 최신 요청 조회와 흐름 알림이 방금 바꾼 요청 행을 읽으므로 그 앞에 저장한다
        requests.save(request)
        val summary = command.results[MeetingAnalysisRegion.SUMMARY] as? MeetingAgendaSummaryResult
        // 사람의 검토 수정과 같은 노트 → 검토본 순서입니다. 구형 요청은 두 결과가 한 콜백에 올 수 있습니다.
        val summaryNote = summary?.let { notes.findByIdForUpdate(request.noteId) ?: throw NoteNotFoundException() }
        // 요약이 검토 항목 ID 를 가리키므로, 처음 저장된 콜백 때 원장 명제로 검토본을 만듭니다(이미 있으면 그대로 둡니다).
        // 재요청 뒤 늦게 온 옛 요청의 콜백은 흐름 상태가 보지 않으므로 이력으로만 남깁니다
        val primary = requests.findLatestPrimaryByNoteId(request.noteId)
        val currentCycle = primary == null || request.isNotOlderThan(primary)
        val latest = currentCycle && request.requestedRegions.any {
            requests.findLatestByNoteIdRequesting(request.noteId, it)?.id == requestId
        }
        // 담당·기한은 ITEM_ENRICHMENT 가 내므로, 그 결과가 처음 저장될 때 사람이 손대지 않은 항목에 반영합니다. 검토본이 이미 있어도 갑니다
        if (latest) {
            val fromRelations = relations?.assignments.orEmpty()
            if (enrichment != null &&
                requests.findLatestByNoteIdRequesting(request.noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)?.id ==
                requestId
            ) {
                enrichReview(request.noteId, fromRelations, enrichment)
            } else {
                reviews.ensure(request.noteId, fromRelations)
            }
        }
        if (summary != null) applySummary(requestId, checkNotNull(summaryNote), summary)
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
            // 요청 단계마다 한 번씩 난다. 「분석 결과가 생성된 회의」는 요약을 요청한 것(summary=true)만 센다(APP-1071)
            productEvent(
                ProductEventName.MEETING_ANALYSIS_COMPLETED,
                request.noteId,
                request.requestedBy,
                mapOf(
                    "summary" to (MeetingAnalysisRegion.SUMMARY in request.requestedRegions),
                    "succeeded_regions" to succeeded,
                    "failed_regions" to failed,
                ),
            )
        } else {
            lifecycle.progressed(requestId, request.noteId, command.receipt.runId, succeeded, failed)
        }
    }

    /**
     * 잠근 노트에서 최신 SUMMARY의 빈 제목과 안건을 반영합니다. 새 요청도 노트를 잠그고 만들어지므로,
     * 잠금을 잡은 뒤 최신인지 확인해야 늦게 온 옛 요청이 새 요청의 안건을 덮지 않습니다.
     */
    private fun applySummary(requestId: String, note: Note, summary: MeetingAgendaSummaryResult) {
        val noteId = requireNotNull(note.id)
        if (requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.SUMMARY)?.id != requestId) return
        summary.headline?.let(::singleLine)?.takeIf { it.isNotEmpty() && note.title.isBlank() }?.let { headline ->
            note.updateTitle(headline.take(Note.MAX_TITLE_LENGTH))
            notes.save(note)
        }
        if (summary.settled) settleAgendas(requestId, noteId, summary)
    }

    /**
     * 회의 뒤 안건 확정 결과로 노트의 안건 목록을 통째로 바꿉니다. 같은 요청의 누적 callback 은 같은 ref 를 같은 안건으로 풀어
     * 여러 번 와도 안건 id 가 그대로입니다. 호출자가 노트를 잠그고 최신 SUMMARY인지 확인한 뒤 부릅니다. 규칙을 어기면 callback 전체를
     * 거절하고, 그 거절은 이 트랜잭션과 함께 저장된 원문도 되돌립니다.
     */
    private fun settleAgendas(requestId: String, noteId: String, summary: MeetingAgendaSummaryResult) {
        val drafts = summary.sections.map { section ->
            fun List<MeetingAgendaSummaryResult.Sentence>.ids() =
                map { sentence -> Agenda.Sentence(sentence.text, sentence.proposals.map { it.proposalId }) }
            AgendaSettlement.Draft(
                section.agendaId,
                section.ref,
                section.title,
                section.completed,
                checkNotNull(section.proposalIds) { "확정 결과 섹션에 소속 명제가 없습니다" },
                section.description.ids(),
                section.conclusions.ids(),
                section.openItems.ids(),
                section.summary,
            )
        }
        try {
            agendas.replace(noteId, drafts, summary.asOfSequence, AgendaSettlement.Writer.Analysis(requestId))
        } catch (rejected: InvalidNoteAgendasException) {
            throw AiResultInvalidException(requestId, rules = rejected.rules)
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
            knowledge.hasNode(projectId, it.target.itemId) ||
                (!it.endsTarget && knowledge.hasTask(projectId, it.target.itemId))
        } && relations.taskChanges.all { knowledge.hasTask(projectId, it.target.itemId) }
}
