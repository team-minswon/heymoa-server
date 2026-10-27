package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgendaSearchHit
import com.heymoa.agentdelegation.application.dto.AgentSearchHits
import com.heymoa.agentdelegation.application.dto.KnowledgeSearchHit
import com.heymoa.agentdelegation.application.dto.MeetingRecordSearchHit
import com.heymoa.agentdelegation.application.dto.ProposalSearchHit
import com.heymoa.agentdelegation.application.dto.TranscriptSearchHit

/**
 * heymoa-ai 의 대상별 검색(APP-1367·1462). 받은 범위를 ai 가 넓히지 않지만, 범위를 정하고 결과를 다시 읽어 거르는 것은 부르는
 * 쪽이다. 범위는 비어 있지 않아야 한다 — ai 가 빈 범위를 400 으로 거절한다.
 */
interface AgentSearchPort {
    fun transcripts(query: String, noteIds: Collection<String>, limit: Int): AgentSearchHits<TranscriptSearchHit>

    fun proposals(query: String, noteIds: Collection<String>, limit: Int): AgentSearchHits<ProposalSearchHit>

    fun agendas(query: String, noteIds: Collection<String>, limit: Int): AgentSearchHits<AgendaSearchHit>

    fun knowledge(query: String, projectIds: Collection<String>, limit: Int): AgentSearchHits<KnowledgeSearchHit>

    fun meetingRecords(query: String, noteIds: Collection<String>, limit: Int): AgentSearchHits<MeetingRecordSearchHit>
}
