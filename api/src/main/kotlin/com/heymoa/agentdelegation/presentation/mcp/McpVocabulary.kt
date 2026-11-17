package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.shared.domain.ProposalKind

internal object McpVocabulary {
    const val REVIEWED = "REVIEWED"

    const val AI_PROPOSAL = "AI_PROPOSAL"

    const val MEETING_APPROVAL = "MEETING_APPROVAL"

    val KIND = mapOf(
        "type" to "string",
        "enum" to ProposalKind.entries.filter { it != ProposalKind.AGENDA }.map { it.name },
        "description" to "이 종류만 냅니다. DECISION 결정, ACTION_ITEM 할 일, QUESTION 질문, ISSUE 쟁점 등. " +
            "안건은 list_meeting_agendas 로 읽습니다.",
    )

    fun assignee(assignee: ResolvedAssignee?): Map<String, String>? = when (assignee) {
        null -> null
        is ResolvedAssignee.Person -> mapOf("name" to assignee.name, "type" to assignee.type.name)
        is ResolvedAssignee.SpeakerLabel -> mapOf("speakerLabel" to assignee.label, "meetingId" to assignee.noteId)
    }
}
