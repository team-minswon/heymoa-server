package com.heymoa.project.application.dto

import com.heymoa.shared.domain.ProposalKind
import java.time.Instant

/** 프로젝트의 최근 끝난 노트들과 그 사이의 회의 간 연결(APP-827)입니다. */
data class ProjectMeetingLinks(
    val notes: List<Note>,
    val meetingLinks: List<MeetingLink>,
    val agendaLinks: List<AgendaLink>,
    val conflicts: List<MeetingLink> = emptyList(),
) {
    data class Note(val noteId: String, val title: String, val startedAt: Instant, val agendas: List<Agenda>)

    data class Agenda(val agendaId: String, val title: String, val completed: Boolean, val proposalIds: List<String>)

    data class MeetingLink(
        val kind: String,
        val reason: String,
        val evidenceSequences: List<Long>,
        val source: Endpoint,
        val target: Endpoint,
    )

    /** 관계가 선택한 명제 또는 승격 항목의 정확한 판입니다. */
    data class Endpoint(
        val noteId: String?,
        val proposalId: String?,
        val revision: Long,
        val proposalKind: ProposalKind,
        val content: String,
        val type: String? = null,
        val itemId: String? = null,
    )

    data class AgendaLink(val source: AgendaEnd, val target: AgendaEnd)

    data class AgendaEnd(val noteId: String, val agendaId: String)
}
