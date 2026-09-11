package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteAgendaFrozenException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

/** 사전 안건 쓰기는 노트 멤버가 회의 종료 전까지만 합니다. 만들기·고치기·지우기가 같은 규칙이라 함께 둡니다. */
class UpdateNoteAgendaServiceIT(
    private val create: CreateNoteAgendaService,
    private val update: UpdateNoteAgendaService,
    private val delete: DeleteNoteAgendaService,
    private val list: GetNoteAgendasService,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `회의 전·중에는 멤버가 만들고 고치고 지우며 목록은 만든 순서입니다`() {
        val f = fixtures.memberWithNote()
        val first = create(f.userId, f.noteId, "배포 일정")
        f.note.startMeetingBy(f.userId)
        notes.save(f.note)
        val second = create(f.userId, f.noteId, "리스크")

        update(f.userId, f.noteId, first.agendaId, "배포 일정 확정")

        assertThat(list(f.userId, f.noteId).map { it.content }).containsExactly("배포 일정 확정", "리스크")
        delete(f.userId, f.noteId, second.agendaId)
        assertThat(list(f.userId, f.noteId).map { it.agendaId }).containsExactly(first.agendaId)
    }

    @Test
    fun `회의가 끝나면 쓰기를 거절하고 워크스페이스 밖 사람은 읽지도 못합니다`() {
        val f = fixtures.memberWithNote()
        val agenda = create(f.userId, f.noteId, "배포 일정")
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)

        assertThatThrownBy { create(f.userId, f.noteId, "늦은 안건") }.isInstanceOf(NoteAgendaFrozenException::class.java)
        assertThatThrownBy { update(f.userId, f.noteId, agenda.agendaId, "바꿈") }
            .isInstanceOf(NoteAgendaFrozenException::class.java)
        assertThatThrownBy {
            delete(f.userId, f.noteId, agenda.agendaId)
        }.isInstanceOf(NoteAgendaFrozenException::class.java)

        assertThat(list(f.userId, f.noteId).single().content).isEqualTo("배포 일정")
        val outsider = fixtures.memberWithNote()
        assertThatThrownBy { list(outsider.userId, f.noteId) }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }
}
