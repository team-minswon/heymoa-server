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

    private fun settledSection(agendaId: String?, ref: String?) = MeetingAgendaSummaryResultRequest.Section(
        title = "배포",
        description = emptyList(),
        conclusions = emptyList(),
        openItems = emptyList(),
        agendaId = agendaId,
        ref = ref,
        proposalIds = emptyList(),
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

    @Test
    fun `새 모양 섹션은 agendaId 와 ref 를 하나 이상 싣는다`() {
        assertThat(settledSection(agendaId = "01KA000000001", ref = null).isShapeConsistent()).isTrue()
        assertThat(settledSection(agendaId = null, ref = "a1").isShapeConsistent()).isTrue()
        assertThat(settledSection(agendaId = null, ref = null).isShapeConsistent()).isFalse()
    }

    @Test
    fun `이어 쓰는 안건이 agendaId 와 ref 를 함께 실어도 받는다`() {
        assertThat(settledSection(agendaId = "01KA000000001", ref = "a1").isShapeConsistent()).isTrue()
    }
}
