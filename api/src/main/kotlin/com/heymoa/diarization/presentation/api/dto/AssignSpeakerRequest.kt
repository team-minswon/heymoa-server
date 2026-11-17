package com.heymoa.diarization.presentation.api.dto

import jakarta.validation.constraints.AssertTrue

/** 셋 다 null 이면 「참석자 중에 없다」로 확정합니다. 둘 이상 보내면 거절합니다. */
data class AssignSpeakerRequest(
    val participantId: String? = null,
    val userId: String? = null,
    val guestId: String? = null,
) {
    @AssertTrue(message = "{heymoa.speaker.oneTarget}")
    fun isTargetExclusive(): Boolean = listOfNotNull(participantId, userId, guestId).size <= 1

    fun toAssignment() = labelAssignmentOf(speakerTargetOf(participantId, userId, guestId))
}
