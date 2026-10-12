package com.heymoa.note.presentation.api.dto

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SettleNoteAgendasRequestTest {
    private fun agenda(agendaId: String?, ref: String?) =
        SettleNoteAgendasRequest.Agenda(agendaId, ref, "배포", false, emptyList())

    @Test
    fun `이어 쓰는 안건에 ref 까지 실으면 거절한다`() {
        assertThat(agenda("0K9GVJT2C4A01", "a1").isIdOrRef()).isFalse()
    }

    @Test
    fun `agendaId 나 ref 하나만 싣거나 둘 다 비운 새 안건은 받는다`() {
        assertThat(agenda("0K9GVJT2C4A01", null).isIdOrRef()).isTrue()
        assertThat(agenda(null, "a1").isIdOrRef()).isTrue()
        assertThat(agenda(null, null).isIdOrRef()).isTrue()
    }
}
