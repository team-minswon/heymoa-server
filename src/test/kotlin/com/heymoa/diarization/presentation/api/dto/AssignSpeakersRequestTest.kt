package com.heymoa.diarization.presentation.api.dto

import jakarta.validation.Validation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AssignSpeakersRequestTest {
    private val validator = Validation.buildDefaultValidatorFactory().validator

    @Test
    fun `참여 기록 계정 임시 참여자와 대상 없음은 모두 유효하다`() {
        val request = AssignSpeakersRequest(
            listOf(
                AssignSpeakersRequest.Item("A", participantId = "0HZX2K7M9Q4AB"),
                AssignSpeakersRequest.Item("B", userId = "0HZX2K7M9Q4AC"),
                AssignSpeakersRequest.Item("C", guestId = "0HZX2K7M9Q4AD"),
                AssignSpeakersRequest.Item("D"),
            ),
        )

        assertThat(validator.validate(request)).isEmpty()
    }

    @Test
    fun `비어 있음 상한 초과 중복 라벨 잘못된 라벨 다중 대상은 각각 거절한다`() {
        val invalid = listOf(
            AssignSpeakersRequest(),
            AssignSpeakersRequest((1..51).map { AssignSpeakersRequest.Item("A$it") }),
            AssignSpeakersRequest(listOf(AssignSpeakersRequest.Item("A"), AssignSpeakersRequest.Item("A"))),
            AssignSpeakersRequest(listOf(AssignSpeakersRequest.Item("a"))),
            AssignSpeakersRequest(
                listOf(AssignSpeakersRequest.Item("A", participantId = "0HZX2K7M9Q4AB", userId = "0HZX2K7M9Q4AC")),
            ),
        )

        invalid.forEachIndexed { index, request ->
            assertThat(validator.validate(request)).describedAs("잘못된 요청 ${index + 1}").isNotEmpty()
        }
    }
}
