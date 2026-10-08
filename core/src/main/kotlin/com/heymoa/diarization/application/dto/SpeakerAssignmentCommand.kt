package com.heymoa.diarization.application.dto

/** 라벨 하나의 지정. 열쇠 셋의 뜻은 `AssignSpeakerLabelHandler` 가 정한다. */
data class SpeakerAssignmentCommand(
    val label: String,
    val participantId: String? = null,
    val userId: String? = null,
    val guestId: String? = null,
)
