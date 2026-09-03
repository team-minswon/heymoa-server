package com.heymoa.proposal.application

import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ProposalContentValidatorTest {
    private val validator = ProposalContentValidator()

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
    fun `저장할 content를 NFC로 정규화한다`() {
        assertThat(validator("é 결정")).isEqualTo("é 결정")
    }

    @Test
    fun `NFC 외의 앞뒤 공백과 줄바꿈은 content로 보존한다`() {
        assertThat(validator(" 결정\n")).isEqualTo(" 결정\n")
    }
}
