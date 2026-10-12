package com.heymoa.analysis.presentation.api.dto

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class MeetingAgendaSummaryResultRequestTest {
    private fun section(settled: Boolean) = MeetingAgendaSummaryResultRequest.Section(
        ordinal = if (settled) null else 1,
        title = "배포",
        description = emptyList(),
        conclusions = emptyList(),
        openItems = emptyList(),
        ref = if (settled) "a1" else null,
        proposalIds = if (settled) emptyList() else null,
    )

    private fun request(asOfSequence: Long?, vararg sections: MeetingAgendaSummaryResultRequest.Section) =
        MeetingAgendaSummaryResultRequest(null, emptyList(), sections.toList(), asOfSequence)

    @Test
    fun `안건 없이 끝난 회의는 빈 섹션으로 새 모양을 받는다`() {
        assertThat(request(3).isOneShape()).isTrue()
    }

    @Test
    fun `asOfSequence 가 있으면 섹션은 모두 새 모양이어야 한다`() {
        assertThat(request(3, section(settled = true)).isOneShape()).isTrue()
        assertThat(request(3, section(settled = true), section(settled = false)).isOneShape()).isFalse()
    }

    @Test
    fun `asOfSequence 가 없으면 섹션은 모두 옛 모양이어야 한다`() {
        assertThat(request(null, section(settled = false)).isOneShape()).isTrue()
        assertThat(request(null, section(settled = true)).isOneShape()).isFalse()
    }
}
