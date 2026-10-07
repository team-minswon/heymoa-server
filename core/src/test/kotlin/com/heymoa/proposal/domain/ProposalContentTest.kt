package com.heymoa.proposal.domain

import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.shared.domain.ProposalKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ProposalContentTest {
    private fun proposal(content: String) = Proposal.first(
        "0RJATGCAYH87H",
        1,
        ProposalKind.DECISION,
        content,
        1,
        "{}",
    )

    private fun validator(content: String): String = proposal(content).content

    @Test
    fun `코드포인트 500까지 받고 그 위와 빈 문자열은 거절한다`() {
        assertThatCode { validator("😀".repeat(500)) }.doesNotThrowAnyException()
        assertThatThrownBy { validator("😀".repeat(501)) }
            .isInstanceOf(TranscriptAnalysisApplyInvalidException::class.java)
            .hasMessage(TranscriptAnalysisRejectReason.CONTENT_LENGTH_EXCEEDED.name)
        assertThatThrownBy { validator("") }
            .isInstanceOf(TranscriptAnalysisApplyInvalidException::class.java)
            .hasMessage(TranscriptAnalysisRejectReason.CONTENT_EMPTY.name)
    }

    @Test
    fun `명제 수정도 같은 내용 불변식을 지킵니다`() {
        val original = proposal("원래 내용")
        assertThatThrownBy { original.revise(2, "", "{}") }
            .isInstanceOf(TranscriptAnalysisApplyInvalidException::class.java)
            .hasMessage(TranscriptAnalysisRejectReason.CONTENT_EMPTY.name)
        assertThatThrownBy { original.revise(2, "가".repeat(501), "{}") }
            .hasMessage(TranscriptAnalysisRejectReason.CONTENT_LENGTH_EXCEEDED.name)
        assertThat(original.content).isEqualTo("원래 내용")
    }

    @Test
    fun `저장할 content를 NFC로 정규화한다`() {
        assertThat(validator("é 결정")).isEqualTo("é 결정")
    }

    @Test
    fun `NFC 외의 앞뒤 공백과 줄바꿈은 content로 보존한다`() {
        assertThat(validator(" 결정\n")).isEqualTo(" 결정\n")
    }
}
