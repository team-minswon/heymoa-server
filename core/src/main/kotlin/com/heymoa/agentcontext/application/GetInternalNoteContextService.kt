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

/** scope=note 챗봇 컨텍스트 주입용 전사+요약 통째 조회 (내부 API — heymoa-ai가 당겨간다). */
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
        // 구형 분석이 성공한 노트는 그 결과를, 새 흐름 노트는 검토본을 싣는다. 검토본은 분석이 성공해야 생긴다.
        val analysis = analysisJobQueryDao.findLatestSucceededResultByNoteId(noteId)?.let { legacy(it) }
            ?: current(note.projectId, noteId)
        val candidateLedger = runCatching {
            candidateLedgerSnapshotFactory(noteId, candidateLedgerQueryDao.findCurrentByNoteId(noteId))
        }.onFailure { e ->
            // 원장 없이 반환한다. 폴백이 있는 실패라 스택은 남기지 않는다.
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

    private fun legacy(view: AnalysisResultView) = InternalNoteContextResult.AnalysisSummary(
        overview = view.renderMarkdown(MeetingItemKind.OVERVIEW),
        actionItems = view.renderMarkdown(MeetingItemKind.ACTION_ITEM),
        decisions = view.renderMarkdown(MeetingItemKind.DECISION),
    )

    /**
     * 확정 전에는 검토본의 현재 포함 항목을 승인 전으로, 확정 뒤에는 동결 항목을 싣고 할 일은 승격된 할 일의 현재 상태로 씁니다.
     * 개요는 최신 분석 요청의 SUMMARY 서술이고, 없으면 빈 문자열입니다.
     */
    private fun current(projectId: String, noteId: String): InternalNoteContextResult.AnalysisSummary? {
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
        val resolved = assignees.resolveOnNote(noteId, lines.mapNotNull { it.assignee })
        val actionItems = lines.joinToString("\n") { line ->
            val details = listOfNotNull(
                line.assignee?.let { resolved[it] }?.let { "담당 ${it.displayName()}" },
                line.due?.let { "기한 $it" },
                line.status,
            )
            if (details.isEmpty()) "- ${line.content}" else "- ${line.content} (${details.joinToString(", ")})"
        }
        return InternalNoteContextResult.AnalysisSummary(
            overview = requests.findLatestByNoteIdRequesting(
                noteId,
                MeetingAnalysisRegion.SUMMARY,
            )?.callbackBody?.let(summaries::overview).orEmpty(),
            actionItems = actionItems,
            decisions = included.filter { it.kind == ProposalKind.DECISION }.joinToString("\n") { "- ${it.content}" },
            pendingApproval = approvalId == null,
        )
    }

    private data class TaskLine(val content: String, val assignee: Assignee?, val due: String?, val status: String?)

    private fun ResolvedAssignee.displayName() = when (this) {
        is ResolvedAssignee.Person -> name
        is ResolvedAssignee.SpeakerLabel -> "화자 $label"
    }

    /** 발화의 화자 이름과, 그 이름이 참여자 지정으로 풀린 것인지([assigned])입니다. 라벨만 있는 줄은 지정이 아닙니다. */
    private data class Speaker(val name: String?, val assigned: Boolean)

    /**
     * 발화별 지정 → 라벨 지정 순으로 참여자를 찾아 이름으로 풉니다. 풀리면 지정된 화자이고,
     * 지정이 없는 라벨은 「화자 X」, 라벨이 없는 줄은 null 입니다.
     */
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

    /**
     * 항목 목록을 챗봇 프롬프트가 쓰는 markdown 문자열로 렌더한다.
     *
     * 구조화 레코드가 원본이고 markdown은 필요하면 렌더링해서 만든다(06-project-memory.md).
     * 근거(segmentId)는 넣지 않는다 — 챗봇에게는 전사 전문이 이미 같이 가고, id는 프롬프트에서
     * 토큰만 먹는다. 항목이 하나도 없으면 빈 문자열이다(예외가 아니다).
     */
    private fun AnalysisResultView.renderMarkdown(kind: MeetingItemKind): String = sections
        .firstOrNull { it.kind == kind }
        ?.items
        .orEmpty()
        .joinToString("\n") { "- ${it.content}" }
}
