package com.heymoa.note.application

import com.heymoa.note.application.dto.AgendaHeaderProjection
import com.heymoa.note.domain.Agenda

interface AgendaQueryDao {
    /** 선택한 연결의 안건 ID 또는 분석 요청 안의 ref만 읽습니다. */
    fun references(noteId: String, agendaIds: Set<String>, origins: Set<Agenda.Origin>): List<AgendaHeaderProjection>

    /** 소속 명제와 문장을 함께 로드하지 않는 안건 목록입니다. */
    fun headers(
        noteId: String,
        afterId: String?,
        limit: Int,
        agendaIds: Collection<String>? = null,
        proposalId: String? = null,
    ): List<AgendaHeaderProjection>
}
