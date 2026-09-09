package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.application.dto.ReviewTextChange
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class MeetingApprovalRequestTest {
    private val mapper = jacksonObjectMapper()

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
}
