package com.heymoa.diarization.presentation.api.dto

import jakarta.validation.constraints.AssertTrue

/** 셋 다 null 이면 개별 지정을 해제하고 라벨의 지정을 따릅니다. 둘 이상 보내면 거절합니다. */
data class AssignSegmentSpeakerRequest(
    val participantId: String? = null,
    val userId: String? = null,
    val guestId: String? = null,
) {
    @AssertTrue(message = "{heymoa.speaker.oneTarget}")
    fun isTargetExclusive(): Boolean = listOfNotNull(participantId, userId, guestId).size <= 1

    fun toTarget() = speakerTargetOf(participantId, userId, guestId)
}
