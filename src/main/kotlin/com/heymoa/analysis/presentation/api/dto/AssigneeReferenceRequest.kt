package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.application.dto.MeetingAssigneeReference
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.common.presentation.api.validation.Tsid
import jakarta.validation.constraints.AssertTrue

/** AI 결과의 담당 참조. 말한 사람은 `{type: SPEAKER, speakerId}`, 말하지 않은 참여자는 `{type: PARTICIPANT, participantType, id}` 다. */
data class AssigneeReferenceRequest(
    val type: String,
    val speakerId: String? = null,
    val participantType: AssigneeType? = null,
    @field:Tsid(message = "REFERENCE_ID_INVALID") val id: String? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "ASSIGNEE_SHAPE_INVALID")
    fun isShapeValid() = when (type) {
        SPEAKER -> !speakerId.isNullOrBlank() && participantType == null && id == null

        PARTICIPANT ->
            speakerId == null && participantType != null &&
                participantType != AssigneeType.SPEAKER_LABEL && id != null

        else -> false
    }

    fun toReference(): MeetingAssigneeReference = when (type) {
        SPEAKER -> MeetingAssigneeReference.Speaker(requireNotNull(speakerId))
        else -> MeetingAssigneeReference.Participant(Assignee(requireNotNull(participantType), requireNotNull(id)))
    }

    companion object {
        private const val SPEAKER = "SPEAKER"
        private const val PARTICIPANT = "PARTICIPANT"
    }
}
