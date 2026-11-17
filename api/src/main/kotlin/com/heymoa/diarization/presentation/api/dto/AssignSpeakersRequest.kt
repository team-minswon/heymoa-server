package com.heymoa.diarization.presentation.api.dto

import com.heymoa.diarization.application.dto.SpeakerAssignmentCommand
import com.heymoa.diarization.domain.SpeakerLabel
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** 실린 라벨만 바꾸고 없는 라벨의 지정은 그대로 둡니다. 항목의 셋 다 null 은 「참석자 중에 없다」입니다. */
data class AssignSpeakersRequest(
    @field:NotEmpty
    @field:Size(max = MAX_ASSIGNMENTS)
    val assignments: List<@Valid Item> = emptyList(),
) {
    data class Item(
        @field:Pattern(regexp = SpeakerLabel.PATTERN)
        val label: String,
        val participantId: String? = null,
        val userId: String? = null,
        val guestId: String? = null,
    ) {
        @AssertTrue(message = "{heymoa.speaker.oneTarget}")
        fun isTargetExclusive(): Boolean = listOfNotNull(participantId, userId, guestId).size <= 1

        fun toCommand() =
            SpeakerAssignmentCommand(label, labelAssignmentOf(speakerTargetOf(participantId, userId, guestId)))
    }

    @AssertTrue(message = "{heymoa.speaker.duplicateLabel}")
    fun isLabelUnique(): Boolean = assignments.map { it.label }.toSet().size == assignments.size

    companion object {
        const val MAX_ASSIGNMENTS = 50
    }
}
