package com.heymoa.note.infra.persistence

import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.querydsl.jpa.impl.JPAQueryFactory
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

/** DB 를 안 만지는 조립부(`assemblePage`). SQL 이 준 정렬 키와 조립된 값이 **다른** 입력을 직접 넣는다. */
class NoteQueryDaoAssemblyTest {
    private val dao = NoteQueryDaoImpl(mockk<JPAQueryFactory>())

    private fun at(time: String) = Instant.parse("2026-07-15T${time}Z")

    private fun row(id: String, createdAt: Instant, sortedAt: Instant, meetingStartedAt: Instant? = null) = NoteRow(
        id, "P1", "출시", id, createdAt, createdAt, MeetingStatus.NOT_STARTED, meetingStartedAt, null, null, null, null,
        sortedAt,
    )

    private fun session(noteId: String, startedAt: Instant) = NoteRecordingMetricRow(
        noteId,
        startedAt,
        startedAt.plusSeconds(10),
        TranscriptionSessionStatus.COMPLETED,
        null,
        null,
        null,
        null,
        0,
    )

    @Test
    fun `쪽 크기가 없으면 두 쿼리 사이에 보정 값이 달라져도 조립된 시작 시각 순서로 돌려준다`() {
        // SQL 시점: B(10:00 시작) 가 A(09:00 생성, 시작 없음) 보다 앞이다. 그 뒤 A 의 11:00 세션이 커밋됐다.
        val rows = listOf(
            row("B", at("09:30:00"), sortedAt = at("10:00:00"), meetingStartedAt = at("10:00:00")),
            row("A", at("09:00:00"), sortedAt = at("09:00:00")),
        )

        val page = dao.assemblePage(rows, false, null, mapOf("A" to listOf(session("A", at("11:00:00")))), emptyMap())

        assertThat(page.notes.map { it.noteId }).containsExactly("A", "B")
    }

    @Test
    fun `쪽 크기가 있으면 SQL 순서를 그대로 두고 커서는 SQL 정렬 키로 만든다`() {
        val rows = listOf(
            row("B", at("09:30:00"), sortedAt = at("10:00:00"), meetingStartedAt = at("10:00:00")),
            row("A", at("09:00:00"), sortedAt = at("09:00:00")),
        )

        val page = dao.assemblePage(rows, true, 2, mapOf("A" to listOf(session("A", at("11:00:00")))), emptyMap())

        assertThat(page.notes.map { it.noteId }).containsExactly("B", "A")
        // 조립된 A 의 시작 시각은 11:00 이지만 커서는 쪽을 자른 SQL 의 09:00 이다.
        assertThat(page.notes.last().meetingStartedAt).isEqualTo(at("11:00:00"))
        assertThat(page.nextCursor).isEqualTo(NoteListCursor(at("09:00:00"), "A"))
    }

    @Test
    fun `더 없으면 커서가 없다`() {
        val page = dao.assemblePage(listOf(row("A", at("09:00:00"), at("09:00:00"))), false, 1, emptyMap(), emptyMap())

        assertThat(page.nextCursor).isNull()
    }
}
