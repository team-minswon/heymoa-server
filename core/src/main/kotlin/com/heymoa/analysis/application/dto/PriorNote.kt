package com.heymoa.analysis.application.dto

import com.heymoa.note.domain.Agenda
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import java.time.Instant

/** 회의 간 연결(APP-827)이 비교할 앞선 노트 하나. 분석 요청 본문의 `inputs.priorNotes` 원소입니다. */
data class PriorNote(
    val noteId: String,
    val startedAt: Instant,
    val agendas: List<Agenda>,
    val proposals: List<Proposal>,
    val speakers: List<Speaker>,
    val previousAgendas: Map<String, AgendaReference> = emptyMap(),
) {
    data class Proposal(
        val proposalId: String,
        val revision: Long,
        val kind: ProposalKind,
        val content: String,
        val status: ProposalStatus,
        val evidence: List<Evidence>,
        val taskStatus: KnowledgeTaskStatus? = null,
    )

    /** 명제가 인용한 발화. [speakerId] 는 이번 노트 발화와 같은 꼴(`label:` + 화자 라벨)이고 라벨은 그 노트 안에서만 뜻이 있습니다. */
    data class Evidence(val sequence: Long, val speakerId: String?, val text: String)

    /** 근거에 나온 화자. [name] 은 사람이 화자를 지정했을 때만 있습니다. */
    data class Speaker(val id: String, val name: String?)

    data class AgendaReference(val noteId: String, val agendaId: String)
}
