package com.heymoa.diarization.presentation.api.dto

import com.heymoa.diarization.application.dto.SpeakerAssignmentCommand
import com.heymoa.diarization.domain.SpeakerLabel
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * 화자 여럿을 한 번에 연결한다.
 *
 * **본문에 실린 라벨만 바꾼다.** 여기 없는 라벨의 지정은 그대로 남는다 — 전체 교체로 읽으면
 * 「참석자 중에 없다」 확정을 지우게 되는데, 그것을 되돌릴 API 가 없다.
 */
data class AssignSpeakersRequest(
    @field:NotEmpty
    @field:Size(max = MAX_ASSIGNMENTS)
    val assignments: List<@Valid Item> = emptyList(),
) {
    data class Item(
        // 단건 경로의 path 제약과 같은 모양이다. 이유는 `SpeakerController.assign` 에 있다.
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

    /**
     * 같은 라벨을 두 번 실으면 거절한다. 뒤엣것이 이기는 것은 사람이 의도한 적 없는 규칙이고,
     * 조용히 이기면 화면이 보낸 것과 저장된 것이 달라진다.
     */
    @AssertTrue(message = "{heymoa.speaker.duplicateLabel}")
    fun isLabelUnique(): Boolean = assignments.map { it.label }.toSet().size == assignments.size

    companion object {
        /** 화자 수의 현실적인 상한. 넘으면 그것은 화자 지정이 아니라 다른 사고다. */
        const val MAX_ASSIGNMENTS = 50
    }
}
