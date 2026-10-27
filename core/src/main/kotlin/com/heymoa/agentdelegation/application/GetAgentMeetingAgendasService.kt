package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentAgendaSection
import com.heymoa.agentdelegation.application.dto.AgentMeetingAgendas
import com.heymoa.agentdelegation.application.dto.AgentSentence
import com.heymoa.note.application.NoteAgendasHandler
import com.heymoa.note.domain.Agenda
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 에이전트가 읽는 노트 안건(APP-1460). 화면 안건과 같은 정본(APP-925)이고 회의 중부터 낸다. 안건은 AI 가 정리한 것이라
 * 도구가 `AI_PROPOSAL` 로 낸다.
 *
 * **문장의 근거는 명제 ID 가 아니라 검토 항목 ID 로 낸다.** 명제를 읽는 도구가 없어 명제 ID 는 받아도 쓸 곳이 없다. 승인된
 * 검토본에서 그 명제로부터 온 회의록 항목으로 바꾸고, 승인 전에는 비운다.
 */
@Service
class GetAgentMeetingAgendasService(
    private val scope: AgentMeetingScopeHandler,
    private val agendas: NoteAgendasHandler,
    private val reviews: AgentMeetingReviewReader,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, meetingId: String): AgentMeetingAgendas {
        scope.requireNote(userId, workspaceId, meetingId)
        val review = reviews.read(meetingId)
        fun sentences(sentences: List<Agenda.Sentence>) =
            sentences.map { AgentSentence(it.text, review.readableItemIdsOfProposals(it.proposalIds)) }

        val sections = agendas.read(meetingId).agendas.map {
            AgentAgendaSection(
                agendaId = it.id,
                title = it.title,
                completed = it.completed,
                summary = it.summary,
                description = sentences(it.description),
                conclusions = sentences(it.conclusions),
                openItems = sentences(it.openItems),
            )
        }
        return AgentMeetingAgendas(review.state, sections)
    }
}
