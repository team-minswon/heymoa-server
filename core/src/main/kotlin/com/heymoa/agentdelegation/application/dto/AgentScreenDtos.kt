package com.heymoa.agentdelegation.application.dto

import com.heymoa.note.domain.MeetingStatus

enum class AgentScreen {
    NEW_MEETING,

    LIVE_MEETING,

    EVIDENCE,

    REVIEW,
}

data class AgentScreenRequest(
    val screen: AgentScreen,
    val projectId: String? = null,
    val meetingId: String? = null,
    val evidenceId: String? = null,
)

sealed interface AgentScreenResult {
    data class Ready(val projectId: String, val meetingId: String?, val evidenceId: String?) : AgentScreenResult

    data class Unavailable(val meetingStatus: MeetingStatus) : AgentScreenResult
}
