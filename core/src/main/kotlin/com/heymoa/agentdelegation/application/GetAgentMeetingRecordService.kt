package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordItem
import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordPage
import com.heymoa.agentdelegation.application.dto.AgentMeetingReviewState
import com.heymoa.agentdelegation.application.dto.AgentRecordEvidence
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 에이전트가 읽는 회의 하나의 회의록 항목(APP-1460). 회의록에만 남기고 프로젝트에 반영하지 않은 결정·할 일도 나온다 —
 * 화면 회의 노트와 인앱 챗봇이 이미 보는 사실이다. 프로젝트 반영 여부는 [AgentMeetingRecordItem.inProject] 로 가른다.
 *
 * **승인된 검토본만 낸다.** 항목은 사람이 확인한 사실(`REVIEWED`)로 나가므로 검토 중이면 상태만 주고 항목은 비운다. 회의록에서
 * 뺀 항목(`included=false`)은 내지 않는다. 승인된 검토본은 바뀌지 않아 검토판이 다른 커서는 노트가 지워진 경우뿐이다.
 */
@Service
class GetAgentMeetingRecordService(
    private val scope: AgentMeetingScopeHandler,
    private val reviews: AgentMeetingReviewReader,
    private val assignees: AssigneeHandler,
    private val segments: TranscriptSegmentRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, meetingId: String, query: Query): AgentMeetingRecordPage {
        val note = scope.requireNote(userId, workspaceId, meetingId)
        val review = reviews.read(meetingId)
        fun page(items: List<AgentMeetingRecordItem>, hasMore: Boolean) = AgentMeetingRecordPage(
            meetingId,
            note.title,
            note.meetingStatus,
            review.state,
            review.revision,
            items,
            hasMore,
        )

        if (review.state != AgentMeetingReviewState.APPROVED) {
            if (query.afterItemId != null) throw ProjectKnowledgePageInvalidException()
            return page(emptyList(), false)
        }
        val matching = review.recordItems.filter { item ->
            (query.kind == null || item.kind == query.kind) &&
                (query.inProject == null || item.isProjectIncluded() == query.inProject)
        }
        val start = query.afterItemId?.let { after ->
            if (query.afterRevision != review.revision) throw ProjectKnowledgePageInvalidException()
            matching.indexOfFirst { it.itemId == after }.takeIf { it >= 0 }?.plus(1)
                ?: throw ProjectKnowledgePageInvalidException()
        } ?: 0
        val slice = matching.drop(start).take(query.limit)

        val names = assignees.resolveOnNote(meetingId, slice.mapNotNull { it.assignee })
        val atMs = segments.findAllByNoteIdAndIdIn(
            meetingId,
            slice.flatMap { item ->
                item.citations.map { it.segmentId }
            },
        )
            .associate { requireNotNull(it.id) to it.startedAtMs }
        val items = slice.map { item ->
            val inProject = item.isProjectIncluded()
            AgentMeetingRecordItem(
                item = item,
                inProject = inProject,
                projectItemId = when {
                    !inProject -> null
                    item.kind == ProposalKind.ACTION_ITEM -> review.taskIdOf(item.itemId)
                    else -> item.itemId
                },
                assignee = item.assignee?.let { names[it] },
                // 노트에 없는 발화(지워진 것)는 뺀다 — 근거로 따라갈 수 없는 ID 를 건네지 않는다
                evidence = item.citations.mapNotNull { citation ->
                    atMs[citation.segmentId]?.let { AgentRecordEvidence(citation.segmentId, it, citation.role) }
                },
            )
        }
        return page(items, matching.size > start + slice.size)
    }

    /** [afterRevision]·[afterItemId] 는 앞 쪽 마지막 항목의 커서다. 둘 다 있거나 둘 다 없다. */
    data class Query(
        val kind: ProposalKind?,
        val inProject: Boolean?,
        val limit: Int,
        val afterRevision: Long? = null,
        val afterItemId: String? = null,
    )
}
