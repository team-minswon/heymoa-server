package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisRelationsFailedEvent
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.NoteAgendasHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.NoteWriteHandler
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
    private val noteWriter: NoteWriteHandler,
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
        rejectOutOfScope(requestId, command, scope, relations, enrichment)
        request.bindExecution(command.receipt.runId, command.receipt.inputVersion)
        if (request.rejectedAt != null) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.REJECTED)
        }
        val terminal = command.receipt.status == MeetingAnalysisStatus.TERMINAL
        if (!storeCallbackIfGrown(request, command.callbackBody, terminal)) {
            requests.save(request)
            return
        }
        if (terminal && request.recordLateCallback(properties.requestTimeout, clock.instant())) {
            afterCommit { metrics.lateCallback(AnalysisRequestMetrics.KIND_MEETING) }
            lifecycle.lateCallback(requestId, request.noteId, request.expiredAt != null, request.createdAt)
        }
        requests.save(request)
        val summary = command.results[MeetingAnalysisRegion.SUMMARY] as? MeetingAgendaSummaryResult
        val summaryNote = summary?.let { notes.findByIdForUpdate(request.noteId) ?: throw NoteNotFoundException() }
        if (isLatestOfCurrentCycle(request)) refreshReview(request, relations, enrichment)
        if (summary != null) applySummary(requestId, checkNotNull(summaryNote), summary)
        changed(request.noteId)
        reportProgress(request, command, terminal)
    }

    private fun rejectOutOfScope(
        requestId: String,
        command: ReceiveMeetingAnalysisCommand,
        scope: MeetingAnalysisInputScope,
        relations: MeetingRelationsResult?,
        enrichment: MeetingItemEnrichmentResult?,
    ) {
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
    }

    private fun storeCallbackIfGrown(request: MeetingAnalysisRequest, body: String, terminal: Boolean): Boolean {
        val stored = request.callbackBody
        val settledAt = clock.instant().takeIf { terminal }
        when {
            stored == null -> request.storeCallback(body, settledAt)
            grows(stored, body) -> request.replaceCallback(body, settledAt)
            else -> return false
        }
        return true
    }

    private fun isLatestOfCurrentCycle(request: MeetingAnalysisRequest): Boolean {
        val primary = requests.findLatestPrimaryByNoteId(request.noteId)
        val currentCycle = primary == null || request.isNotOlderThan(primary)
        return currentCycle && request.requestedRegions.any {
            requests.findLatestByNoteIdRequesting(request.noteId, it)?.id == request.id
        }
    }

    private fun refreshReview(
        request: MeetingAnalysisRequest,
        relations: MeetingRelationsResult?,
        enrichment: MeetingItemEnrichmentResult?,
    ) {
        val fromRelations = relations?.assignments.orEmpty()
        if (enrichment != null &&
            requests.findLatestByNoteIdRequesting(request.noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)?.id ==
            request.id
        ) {
            enrichReview(request.noteId, fromRelations, enrichment)
        } else {
            reviews.ensure(request.noteId, fromRelations)
        }
    }

    private fun reportProgress(
        request: MeetingAnalysisRequest,
        command: ReceiveMeetingAnalysisCommand,
        terminal: Boolean,
    ) {
        val requestId = request.id
        val succeeded = command.receipt.regions.count { it.status == MeetingRegionStatus.SUCCEEDED }
        val failed = command.receipt.regions.count { it.status == MeetingRegionStatus.FAILED }
        val relationsFailed = command.receipt.regions.any {
            it.region == MeetingAnalysisRegion.RELATIONS && it.status == MeetingRegionStatus.FAILED
        }
        if (terminal && relationsFailed && command.receipt.schemaVersion != null) {
            events.publishEvent(MeetingAnalysisRelationsFailedEvent(request.noteId))
        }
        if (terminal) {
            lifecycle.completed(requestId, request.noteId, command.receipt.runId, succeeded, failed, request.createdAt)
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

    private fun applySummary(requestId: String, note: Note, summary: MeetingAgendaSummaryResult) {
        val noteId = requireNotNull(note.id)
        if (requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.SUMMARY)?.id != requestId) return
        summary.headline?.let(::singleLine)?.takeIf { it.isNotEmpty() && note.title.isBlank() }?.let { headline ->
            note.updateTitle(headline.take(Note.MAX_TITLE_LENGTH))
            noteWriter.save(note)
        }
        if (summary.settled) settleAgendas(requestId, noteId, summary)
    }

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

    private fun targetsInProject(projectId: String, relations: MeetingRelationsResult) =
        relations.projectRelations.all {
            knowledge.hasNode(projectId, it.target.itemId) ||
                (!it.endsTarget && knowledge.hasTask(projectId, it.target.itemId))
        } && relations.taskChanges.all { knowledge.hasTask(projectId, it.target.itemId) }
}
