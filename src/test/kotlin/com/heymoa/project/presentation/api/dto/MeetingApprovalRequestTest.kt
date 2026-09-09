package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.application.dto.ReviewTextChange
import com.heymoa.project.application.dto.KnowledgeReferenceType
import jakarta.validation.Validation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class MeetingApprovalRequestTest {
    private val mapper = jacksonObjectMapper()
    private val validator = Validation.buildDefaultValidatorFactory().validator

    @Test
    fun `담당과 기한의 생략과 null 은 다시 직렬화해도 그대로 남습니다`() {
        val id = "0HZXEQ5Q4V8K1"
        val update = mapper.readValue<MeetingApprovalRequest.Update>(
            """
            {"target":{"type":"APPROVED","itemId":"$id","revision":1},
             "support":[{"item":{"type":"REVIEW","itemId":"$id","revision":1},"citations":["$id"]}],
             "dueText":null}
            """,
        )
        assertThat(update.toUpdate().assignee).isNull()
        assertThat(update.toUpdate().due).isEqualTo(ReviewTextChange(null))

        val again = mapper.readTree(mapper.writeValueAsString(update))
        assertThat(again.has("assigneeText")).isFalse()
        assertThat(again["dueText"].isNull).isTrue()
    }

    @Test
    fun `내용의 명시 null 은 생략과 달리 거절합니다`() {
        val id = "0HZXEQ5Q4V8K1"
        assertThatThrownBy {
            mapper.readValue<MeetingApprovalRequest.Update>(
                """{"target":{"type":"APPROVED","itemId":"$id","revision":1},"support":[],"content":null}""",
            )
        }.isInstanceOf(JsonProcessingException::class.java)
    }

    @Test
    fun `효과의 검토 참조는 REVIEW 대상은 APPROVED 이고 같은 항목을 두 번 갱신할 수 없습니다`() {
        val id = "0HZXEQ5Q4V8K1"
        val review = MeetingApprovalRequest.Reference(KnowledgeReferenceType.REVIEW, id, 1)
        val approved = MeetingApprovalRequest.Reference(KnowledgeReferenceType.APPROVED, id, 1)
        val support = MeetingApprovalRequest.Support(review, listOf(id))

        assertThat(validator.validate(MeetingApprovalRequest.Support(approved, listOf(id))))
            .extracting<String> { it.message }.containsExactly("검토 항목 참조는 REVIEW 여야 합니다.")
        assertThat(validator.validate(MeetingApprovalRequest.Update(review, listOf(support))))
            .extracting<String> { it.message }.containsExactly("효과 대상은 APPROVED 여야 합니다.")

        val request = MeetingApprovalRequest(
            id, id, id, 0, 0, id, 1,
            MeetingApprovalRequest.Comparison(id, id, id),
            emptyList(),
            listOf(
                MeetingApprovalRequest.Update(approved, listOf(support)),
                MeetingApprovalRequest.Update(approved.copy(revision = 2), listOf(support)),
            ),
            emptyList(),
        )
        assertThat(validator.validate(request))
            .extracting<String> { it.message }.containsExactly("같은 승인 항목에 효과를 두 번 줄 수 없습니다.")
    }
}
