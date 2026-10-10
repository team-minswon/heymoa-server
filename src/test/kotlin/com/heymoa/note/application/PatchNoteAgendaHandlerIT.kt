package com.heymoa.note.application

import com.heymoa.note.application.dto.PatchNoteAgendaCommand
import com.heymoa.shared.application.FieldPatch
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 에이전트의 안건 수정이 **저장되는지**와 무엇을 덮었다고 알리는지 봅니다. 모델은 변경 감지로 저장되지 않으므로 다시 읽어
 * 확인합니다.
 */
class PatchNoteAgendaHandlerIT(
    private val patchAgenda: PatchNoteAgendaHandler,
    private val createAgenda: CreateNoteAgendaService,
    private val agendas: GetNoteAgendasService,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `에이전트의 안건 수정은 저장되고 그사이 바뀐 내용을 덮으면 content 를 알린다`() {
        val f = fixtures.memberWithNote()
        val agenda = createAgenda(f.userId, f.noteId, "배포 일정")

        val patched = patchAgenda(
            PatchNoteAgendaCommand(f.userId, f.noteId, agenda.agendaId, FieldPatch("content", "배포 일정 확정", "카드에 보인 안건")),
        )

        assertThat(patched.overwritten).containsExactly("content")
        assertThat(agendas(f.userId, f.noteId).single().content).isEqualTo("배포 일정 확정")
    }
}
