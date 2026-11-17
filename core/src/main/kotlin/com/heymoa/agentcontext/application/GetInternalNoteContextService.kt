package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalNoteContextResult
import com.heymoa.analysis.application.AnalysisCandidateLedgerSnapshotFactory
import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.MeetingSummaryReader
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.MeetingApprovalResultQueryDao
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.proposal.application.AnalysisCandidateLedgerQueryDao
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetInternalNoteContextService(
    private val internalAgentContextQueryDao: InternalAgentContextQueryDao,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val analysisJobQueryDao: AnalysisJobQueryDao,
    private val reviews: MeetingReviewRepository,
    private val requests: MeetingAnalysisRequestRepository,
    private val summaries: MeetingSummaryReader,
    private val approvals: MeetingApprovalResultQueryDao,
    private val knowledge: ProjectKnowledgeRepository,
    private val candidateLedgerQueryDao: AnalysisCandidateLedgerQueryDao,
    private val candidateLedgerSnapshotFactory: AnalysisCandidateLedgerSnapshotFactory,
    private val assignees: AssigneeHandler,
    private val speakerAssignments: SpeakerAssignmentRepository,
    private val participants: NoteParticipantRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(noteId: String): InternalNoteContextResult {
        val note = internalAgentContextQueryDao.findNoteHeaderById(noteId) ?: throw NoteNotFoundException()
        val segments = transcriptQueryDao.findAllByNoteId(noteId)
        val speakerOf = speakerNames(noteId, segments)
        val transcript = segments.map {
            val speaker = speakerOf(it)
            InternalNoteContextResult.TranscriptLine(
                text = it.text,
                startMs = it.startedAtMs,
                speaker = speaker.name,
                speakerAssigned = speaker.assigned,
            )
        }
        val analysis = analysisJobQueryDao.findLatestSucceededResultByNoteId(noteId)?.let { legacyJobSummary(it) }
            ?: reviewSummary(note.projectId, noteId)
        val candidateLedger = runCatching {
            candidateLedgerSnapshotFactory(noteId, candidateLedgerQueryDao.findCurrentByNoteId(noteId))
        }.onFailure { e ->
            log.warn("챗 컨텍스트 후보 원장 조회 실패: noteId={}, exception={}", noteId, e.javaClass.simpleName)
        }.getOrNull()
        return InternalNoteContextResult(
            noteId = noteId,
            title = note.title,
            meetingStatus = note.meetingStatus,
            transcript = transcript,
            analysis = analysis,
            candidateLedger = candidateLedger,
        )
    }

    private fun legacyJobSummary(view: AnalysisResultView) = InternalNoteContextResult.AnalysisSummary(
        overview = view.renderMarkdown(MeetingItemKind.OVERVIEW),
        actionItems = view.renderMarkdown(MeetingItemKind.ACTION_ITEM),
        decisions = view.renderMarkdown(MeetingItemKind.DECISION),
    )

    private fun reviewSummary(projectId: String, noteId: String): InternalNoteContextResult.AnalysisSummary? {
        val review = reviews.findByNoteId(noteId) ?: return null
        val included = review.items.filter { it.included }
        val approvalId = review.approvalId
        val promoted = approvalId?.let(approvals::find)?.items.orEmpty()
            .associate { it.review.itemId to it.approved.itemId }
        val lines = included.filter { it.kind == ProposalKind.ACTION_ITEM }.map { item ->
            val task = promoted[item.itemId]?.let { knowledge.findTask(projectId, it) }
            if (task == null) {
                TaskLine(item.content, item.assignee, item.due?.toString(), null)
            } else {
                TaskLine(task.content, task.assignee, task.due?.toString(), task.taskStatus.label())
            }
        }
        return InternalNoteContextResult.AnalysisSummary(
            overview = requests.findLatestByNoteIdRequesting(
                noteId,
                MeetingAnalysisRegion.SUMMARY,
            )?.callbackBody?.let(summaries::overview).orEmpty(),
            actionItems = renderTaskLines(noteId, lines),
            decisions = included.filter { it.kind == ProposalKind.DECISION }.joinToString("\n") { "- ${it.content}" },
            pendingApproval = approvalId == null,
        )
    }

    private fun renderTaskLines(noteId: String, lines: List<TaskLine>): String {
        val resolved = assignees.resolveOnNote(noteId, lines.mapNotNull { it.assignee })
        return lines.joinToString("\n") { line ->
            val details = listOfNotNull(
                line.assignee?.let { resolved[it] }?.let { "담당 ${it.displayName()}" },
                line.due?.let { "기한 $it" },
                line.status,
            )
            if (details.isEmpty()) "- ${line.content}" else "- ${line.content} (${details.joinToString(", ")})"
        }
    }

    private data class TaskLine(val content: String, val assignee: Assignee?, val due: String?, val status: String?)

    private fun ResolvedAssignee.displayName() = when (this) {
        is ResolvedAssignee.Person -> name
        is ResolvedAssignee.SpeakerLabel -> "화자 $label"
    }

    private data class Speaker(val name: String?, val assigned: Boolean)

    private fun speakerNames(
        noteId: String,
        segments: List<TranscriptSegmentProjection>,
    ): (TranscriptSegmentProjection) -> Speaker {
        val byLabel = speakerAssignments.findAssignedByNoteId(noteId).associate { it.speakerLabel to it.participantId }
        val participantIds = (segments.mapNotNull { it.assignedParticipantId } + byLabel.values.filterNotNull()).toSet()
        val people = if (participantIds.isEmpty()) {
            emptyMap()
        } else {
            participants.findAllByIdIn(participantIds).mapNotNull { p ->
                val person = p.userId?.let(Assignee::user) ?: p.guestId?.let(Assignee::guest)
                person?.let { requireNotNull(p.id) to it }
            }.toMap()
        }
        val names = assignees.resolveOnNote(noteId, people.values)
        return { segment ->
            val participantId = segment.assignedParticipantId ?: segment.speakerLabel?.let { byLabel[it] }
            val assignedName = participantId?.let { people[it] }?.let { names[it]?.displayName() }
            if (assignedName != null) {
                Speaker(assignedName, true)
            } else {
                Speaker(segment.speakerLabel?.let { "화자 $it" }, false)
            }
        }
    }

    private fun KnowledgeTaskStatus.label() = when (this) {
        KnowledgeTaskStatus.OPEN -> "진행 중"
        KnowledgeTaskStatus.COMPLETED -> "완료"
        KnowledgeTaskStatus.CANCELLED -> "취소"
    }

    private fun AnalysisResultView.renderMarkdown(kind: MeetingItemKind): String = sections
        .firstOrNull { it.kind == kind }
        ?.items
        .orEmpty()
        .joinToString("\n") { "- ${it.content}" }
}
