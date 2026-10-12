package com.heymoa.analysis.application.dto

import com.heymoa.note.domain.Agenda
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import java.time.Instant

/** 회의 간 연결(APP-827)이 비교할 앞선 노트 하나. 분석 요청 본문의 `inputs.priorNotes` 원소입니다. */
data class PriorNote(
    val noteId: String,
    val startedAt: Instant,
    val agendas: List<Agenda>,
    val proposals: List<Proposal>,
) {
    data class Proposal(
        val proposalId: String,
        val revision: Long,
        val kind: ProposalKind,
        val content: String,
        val status: ProposalStatus,
        val evidence: List<Evidence>,
    )

    /** 명제가 인용한 발화. 화자는 앞선 노트의 화자 지정을 풀지 않으므로 싣지 않습니다. */
    data class Evidence(val sequence: Long, val text: String)
}
