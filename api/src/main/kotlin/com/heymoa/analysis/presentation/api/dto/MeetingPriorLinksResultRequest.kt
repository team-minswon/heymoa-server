package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import jakarta.validation.Valid

/**
 * 판 2 RELATIONS 결과입니다. 프로젝트 대비와 회의 간 연결(APP-827)을 싣습니다. 회의 안 관계는 관계 원장으로, 담당은
 * ITEM_ENRICHMENT 로 갑니다. 회의 간 연결 둘은 옛 callback 에 없어도 됩니다.
 */
data class MeetingPriorLinksResultRequest(
    val projectRelations: List<@Valid MeetingRelationsResultRequest.ProjectRelation>,
    val taskChanges: List<@Valid MeetingRelationsResultRequest.TaskChange>,
    val meetingLinks: List<@Valid MeetingLink> = emptyList(),
    val agendaLinks: List<@Valid AgendaLink> = emptyList(),
) {
    fun toResult() = MeetingRelationsResult(
        contexts = emptyList(),
        relations = emptyList(),
        projectRelations = projectRelations.map { it.toProjectRelation() },
        taskChanges = taskChanges.map { it.toTaskChange() },
        meetingLinks = meetingLinks.map { it.toLink() },
        agendaLinks = agendaLinks.map { it.toLink() },
    )

    data class MeetingLink(
        @field:Valid val source: MeetingAnalysisReferenceRequest,
        @field:Valid val target: Target,
        val kind: String,
        val evidenceSequences: List<Long>,
        val reason: String,
    ) {
        data class Target(val noteId: String, val proposalId: String, val revision: Long)

        fun toLink() = MeetingRelationsResult.MeetingLink(
            source.toReference(),
            target.noteId,
            MeetingAnalysisReference(target.proposalId, target.revision),
            kind,
            evidenceSequences,
            reason,
        )
    }

    /** 출발은 이번 노트 안건 id 나 같은 요청 sections 의 ref 중 하나입니다. 둘 다 있거나 없으면 조회가 그 연결만 뺍니다. */
    data class AgendaLink(val source: Source, val target: Target) {
        data class Source(val agendaId: String? = null, val ref: String? = null)

        data class Target(val noteId: String, val agendaId: String)

        fun toLink() = MeetingRelationsResult.AgendaLink(source.agendaId, source.ref, target.noteId, target.agendaId)
    }
}
