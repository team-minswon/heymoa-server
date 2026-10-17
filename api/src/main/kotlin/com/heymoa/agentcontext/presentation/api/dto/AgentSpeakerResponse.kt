package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentSpeaker

data class AgentSpeakerResponse(
    val label: String?,
    val participantId: String?,
    val userId: String?,
    val guestId: String?,
    val name: String?,
) {
    companion object {
        fun from(speaker: AgentSpeaker) =
            AgentSpeakerResponse(speaker.label, speaker.participantId, speaker.userId, speaker.guestId, speaker.name)
    }
}
