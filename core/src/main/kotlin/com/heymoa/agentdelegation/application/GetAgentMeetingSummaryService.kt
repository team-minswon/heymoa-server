package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentAgendaSection
import com.heymoa.agentdelegation.application.dto.AgentMeetingSummary
import com.heymoa.agentdelegation.application.dto.AgentSentence
import com.heymoa.analysis.application.MeetingReviewSummaryHandler
import com.heymoa.analysis.application.dto.MeetingReviewSummary
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 에이전트가 읽는 회의 요약(APP-1460). 화면 회의 요약과 같은 조립이고, 화면에 보이는 때(생성 성공 뒤)부터 낸다.
 * 요약은 AI 가 쓴 글이라 승인 대상이 아니다 — 도구가 `AI_PROPOSAL` 로 낸다.
 *
 * **문장의 근거 항목 ID 는 `get_meeting_record` 가 내는 것만 남긴다.** 요약은 검토 중에도 검토 항목 ID 로 풀려 있는데, 그 항목은
 * 승인 전에는 읽을 수 없고 회의록에서 뺀 항목은 승인 뒤에도 읽을 수 없다. 따라갈 수 없는 ID 를 건네지 않는다.
 */
@Service
class GetAgentMeetingSummaryService(
    private val scope: AgentMeetingScopeHandler,
    private val summaries: MeetingReviewSummaryHandler,
    private val reviews: AgentMeetingReviewReader,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, meetingId: String): AgentMeetingSummary {
        scope.requireNote(userId, workspaceId, meetingId)
        val summary = summaries.read(meetingId)
        val review = reviews.read(meetingId)
        fun sentences(sentences: List<MeetingReviewSummary.Sentence>) =
            sentences.map { AgentSentence(it.text, review.readableItemIds(it.itemIds)) }

        return AgentMeetingSummary(
            status = summary.status,
            review = review.state,
            headline = summary.headline?.text,
            lead = summary.lead.map { it.text },
            // 세 모양(안건 확정·옛 안건·옛 클러스터) 모두 문장을 설명·결론·남은 일에 둔다. 옛 클러스터는 설명에 전문이 있다
            topics = summary.topics.map {
                AgentAgendaSection(
                    agendaId = it.agendaId,
                    title = it.title,
                    completed = it.completed,
                    summary = it.summary,
                    description = sentences(it.description),
                    conclusions = sentences(it.conclusions),
                    openItems = sentences(it.openItems),
                )
            },
        )
    }
}
