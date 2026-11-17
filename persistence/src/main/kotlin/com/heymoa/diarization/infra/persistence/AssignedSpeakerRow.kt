package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.querydsl.core.annotations.QueryProjection

data class AssignedSpeakerRow @QueryProjection constructor(
    val speakerLabel: String,
    val participantId: String?,
    val name: String?,
) {
    fun toProjection() = AssignedSpeakerProjection(speakerLabel, participantId, name)
}
